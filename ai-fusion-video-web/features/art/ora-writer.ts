import { strToU8, zipSync, type Zippable } from "fflate"
import { raster } from "@/lib/editor/art-layers"
import type { ArtDraft, Layer, Stroke } from "@/lib/editor/types"

function surface(width: number, height: number) {
  const canvas = document.createElement("canvas")
  canvas.width = width
  canvas.height = height
  const context = canvas.getContext("2d")
  if (!context) {
    throw new Error("画布不可用，请减少图层后重试")
  }
  return context
}

function mark(context: CanvasRenderingContext2D, stroke: Stroke, width: number, height: number) {
  context.globalCompositeOperation = stroke.erase ? "destination-out" : "source-over"
  context.lineJoin = "round"
  context.lineCap = "round"
  context.lineWidth = stroke.size * Math.min(width, height) / 100
  context.beginPath()
  if (stroke.points.length === 1) {
    const [x, y] = stroke.points[0]
    context.arc(x * width / 10000, y * height / 10000, context.lineWidth / 2, 0, Math.PI * 2)
    context.fill()
    return
  }
  for (const [x, y] of stroke.points) {
    context.lineTo(x * width / 10000, y * height / 10000)
  }
  context.stroke()
}

async function draw(layer: Layer) {
  const { w, h } = layer
  const ctx = surface(w, h)
  if ("sha256" in layer) {
    const image = await createImageBitmap(layer[raster].blob)
    try {
      ctx.drawImage(image, 0, 0, w, h)
    } finally {
      image.close()
    }
  } else {
    if (layer.kind === "light") {
      ctx.scale(w, h)
      const gradient = ctx.createRadialGradient(0.5, 0.5, 0, 0.5, 0.5, 0.5)
      gradient.addColorStop(0, layer.color)
      gradient.addColorStop(1, layer.color + "00")
      ctx.fillStyle = gradient
      ctx.fillRect(0, 0, 1, 1)
      ctx.resetTransform()
    } else {
      ctx.fillStyle = layer.color
      ctx.fillRect(0, 0, w, h)
    }
  }
  if (layer.mask) {
    const mask = surface(w, h)
    for (const stroke of layer.mask) {
      mark(mask, stroke, w, h)
    }
    ctx.globalCompositeOperation = "destination-in"
    ctx.drawImage(mask.canvas, 0, 0)
    mask.canvas.width = 0
  }
  return ctx.canvas
}

export async function textureInput(draft: ArtDraft, source: Blob, signal: AbortSignal) {
  const { x, y, w, h } = draft.crop
  const ctx = surface(w, h)
  const original = await createImageBitmap(source)
  try {
    signal.throwIfAborted()
    ctx.drawImage(original, -x, -y)
  } finally {
    original.close()
  }
  try {
    for (const layer of draft.layers) {
      if (!layer.visible || layer.x >= x + w || layer.y >= y + h || layer.x + layer.w <= x || layer.y + layer.h <= y) {
        continue
      }
      signal.throwIfAborted()
      const layerCanvas = await draw(layer)
      ctx.globalAlpha = layer.opacity / 100
      ctx.globalCompositeOperation = layer.kind === "background" ? "destination-over" : "source-over"
      ctx.drawImage(layerCanvas, layer.x - x, layer.y - y)
      layerCanvas.width = 0
    }
    signal.throwIfAborted()
    return ctx.getImageData(0, 0, w, h)
  } finally {
    ctx.canvas.width = 0
  }
}

async function encode(canvas: HTMLCanvasElement) {
  const png = await new Promise<Blob>((resolve, reject) => {
    canvas.toBlob(file => {
      if (file) {
        resolve(file)
      } else {
        reject(new Error("无法编码图层，请缩小图层后重试"))
      }
    }, "image/png")
  })
  return new Uint8Array(await png.arrayBuffer())
}

// 前景和背景分别交换。画布使用全幅原图坐标，不将造型底图或重绘标注复制进外部图层栈。
export async function writeOra(draft: ArtDraft, background: boolean, signal: AbortSignal) {
  const { width, height } = draft
  const layers = draft.layers.filter(layer => (layer.kind === "background") === background)
  if (!layers.length || layers.length > 8 || layers.reduce((n, item) => n + item.w * item.h, 0) > 33554432) {
    throw new Error("每次可交换 1 至 8 层，总计不超过 3355 万像素")
  }
  const files: Zippable = { mimetype: strToU8("image/openraster") }
  const merged = surface(width, height)
  const xml: string[] = []
  let total = 0
  for (const [index, layer] of layers.entries()) {
    signal.throwIfAborted()
    const path = "data/layer" + index + ".png"
    const canvas = await draw(layer)
    const bytes = await encode(canvas)
    total += bytes.length
    if (bytes.length > 8 * 1024 * 1024 || total > 32 * 1024 * 1024) {
      throw new Error("单层 PNG 不能超过 8 MiB，合计不能超过 32 MiB")
    }
    files[path] = bytes
    if (layer.visible) {
      merged.globalAlpha = layer.opacity / 100
      merged.drawImage(canvas, layer.x, layer.y)
    }
    canvas.width = 0
    const attributes = {
      src: path, name: layer.kind + "-" + (index + 1), x: layer.x, y: layer.y,
      opacity: layer.opacity / 100, visibility: layer.visible ? "visible" : "hidden", "composite-op": "svg:src-over",
    }
    xml.unshift("<layer " + Object.entries(attributes).map(([key, value]) => key + '="' + value + '"').join(" ") + "/>")
  }
  files["stack.xml"] = strToU8('<image version="0.0.3" w="' + width + '" h="' + height + '"><stack>' +
    xml.join("") + "</stack></image>")
  files["mergedimage.png"] = await encode(merged.canvas)
  const scale = Math.min(1, 256 / Math.max(width, height))
  const thumb = surface(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)))
  thumb.drawImage(merged.canvas, 0, 0, thumb.canvas.width, thumb.canvas.height)
  files["Thumbnails/thumbnail.png"] = await encode(thumb.canvas)
  signal.throwIfAborted()
  return new Blob([zipSync(files, { level: 0 }).slice()], { type: "image/openraster" })
}
