"use client"

import { useEffect, useRef, useState, type PointerEvent } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { Picker } from "./picker"
import type { Props, Source } from "./types"

type Point = { x: number; y: number }
type Stroke = { erase: boolean; diameter: number; path: Point[] }
type Ready = { original: ImageBitmap; selection: ImageBitmap }

function surface(width: number, height: number) {
  const canvas = document.createElement("canvas")
  canvas.width = width
  canvas.height = height
  return canvas
}

// 灰度表示选中程度，不能直接把不透明的灰度 PNG 当作透明图层。
async function selectionFrom(url: string, signal: AbortSignal, original: ImageBitmap) {
  const response = await fetch(url, { signal })
  const mask = await createImageBitmap(await response.blob())
  const { width, height } = original
  try {
    if (mask.width !== width || mask.height !== height) {
      throw new Error("选区尺寸与原图不一致，请重新处理")
    }
    const ctx = surface(width, height).getContext("2d")!
    ctx.drawImage(mask, 0, 0)
    const pixels = ctx.getImageData(0, 0, width, height)
    for (let i = 0; i < pixels.data.length; i += 4) {
      pixels.data[i + 3] = pixels.data[i]
      pixels.data[i] = 232
      pixels.data[i + 1] = 38
      pixels.data[i + 2] = 119
    }
    return await createImageBitmap(pixels)
  } finally {
    mask.close()
  }
}

function draw(ctx: CanvasRenderingContext2D, stroke: Stroke, from: number) {
  ctx.globalCompositeOperation = stroke.erase ? "destination-out" : "source-over"
  ctx.strokeStyle = ctx.fillStyle = "rgb(232,38,119)"
  ctx.lineWidth = stroke.diameter
  ctx.lineCap = ctx.lineJoin = "round"
  const start = stroke.path[from]
  ctx.beginPath()
  if (stroke.path.length === 1) {
    ctx.arc(start.x, start.y, stroke.diameter / 2, 0, Math.PI * 2)
    ctx.fill()
  } else {
    ctx.moveTo(start.x, start.y)
    for (let i = from + 1; i < stroke.path.length; i++) {
      ctx.lineTo(stroke.path[i].x, stroke.path[i].y)
    }
    ctx.stroke()
  }
}

function point(event: PointerEvent<HTMLCanvasElement>) {
  const canvas = event.currentTarget
  const rect = canvas.getBoundingClientRect()
  return {
    x: (event.clientX - rect.left) * canvas.width / rect.width,
    y: (event.clientY - rect.top) * canvas.height / rect.height,
  }
}

function download(canvas: HTMLCanvasElement, name: string, error: (message: string) => void) {
  canvas.toBlob(blob => {
    if (!blob) {
      error("导出失败，请关闭其他图片后重试")
      return
    }
    const link = document.createElement("a")
    link.download = name
    link.href = URL.createObjectURL(blob)
    link.click()
    setTimeout(() => URL.revokeObjectURL(link.href), 30000)
  }, "image/png")
}

function Brush({ ready, sequence }: { ready: Ready; sequence: number }) {
  const { original, selection } = ready
  const { width, height } = original
  const [mode, choose] = useState("paint")
  const [size, resize] = useState("24")
  const [zoom, scale] = useState("1")
  const [error, fail] = useState("")
  const [history, commit] = useState<Stroke[]>([])
  const [future, replace] = useState<Stroke[]>([])
  const base = useRef<HTMLCanvasElement>(null)
  const mask = useRef<HTMLCanvasElement>(null)
  const current = useRef<{ pointer: number; stroke: Stroke } | null>(null)

  useEffect(() => {
    base.current!.getContext("2d")!.drawImage(original, 0, 0)
  }, [original])
  useEffect(() => {
    const ctx = mask.current!.getContext("2d")!
    ctx.globalCompositeOperation = "copy"
    ctx.drawImage(selection, 0, 0)
    for (const stroke of history) {
      draw(ctx, stroke, 0)
    }
  }, [selection, history])

  function exportImage(layer: boolean) {
    fail("")
    const output = surface(width, height)
    const ctx = output.getContext("2d")!
    ctx.drawImage(mask.current!, 0, 0)
    ctx.globalCompositeOperation = "source-in"
    if (layer) {
      ctx.drawImage(original, 0, 0)
    } else {
      ctx.fillStyle = "white"
      ctx.fillRect(0, 0, width, height)
      ctx.globalCompositeOperation = "destination-over"
      ctx.fillStyle = "black"
      ctx.fillRect(0, 0, width, height)
    }
    download(output, (layer ? "人物图层-" : "人物选区-") + sequence + ".png", fail)
  }

  return (
    <div className="flex min-w-0 flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2">
        <Picker label="校正方式" options={[
          { value: "paint", label: "补选" }, { value: "erase", label: "擦除" },
        ]} value={mode} change={choose} />
        <Picker label="笔刷直径" options={[2, 6, 12, 24, 48, 96, 192].map(n => ({
          value: String(n), label: n + " 像素",
        }))} value={size} change={resize} />
        <Picker label="画面缩放" options={[1, 2, 4, 8].map(n => ({
          value: String(n), label: n * 100 + "%",
        }))} value={zoom} change={scale} />
        <Button variant="outline" disabled={!history.length} onClick={() => {
          replace([...future, history.at(-1)!])
          commit(history.slice(0, -1))
        }}>撤销</Button>
        <Button variant="outline" disabled={!future.length} onClick={() => {
          commit([...history, future.at(-1)!])
          replace(future.slice(0, -1))
        }}>重做</Button>
        <Button variant="ghost" disabled={!history.length} onClick={() => {
          replace([...future, ...history.slice().reverse()])
          commit([])
        }}>还原选区</Button>
      </div>
      <div className="max-h-96 overflow-auto rounded-lg border border-border/20 bg-muted">
        <div className="relative" style={{ width: Number(zoom) * 100 + "%" }}>
          <canvas ref={base} width={width} height={height} className="block w-full" aria-label="原图" />
          <canvas ref={mask} width={width} height={height} aria-label="在原图上校正选区"
            className="absolute inset-0 w-full cursor-crosshair touch-none opacity-50"
            onPointerDown={event => {
              if (event.button !== 0 || current.current) {
                return
              }
              event.currentTarget.setPointerCapture(event.pointerId)
              const stroke = { erase: mode === "erase", diameter: Number(size), path: [point(event)] }
              current.current = { pointer: event.pointerId, stroke }
              draw(event.currentTarget.getContext("2d")!, stroke, 0)
            }}
            onPointerMove={event => {
              if (current.current?.pointer !== event.pointerId) {
                return
              }
              const { stroke } = current.current
              stroke.path.push(point(event))
              draw(event.currentTarget.getContext("2d")!, stroke, stroke.path.length - 2)
            }}
            onLostPointerCapture={event => {
              if (current.current?.pointer === event.pointerId) {
                commit([...history, current.current.stroke])
                replace([])
                current.current = null
              }
            }} />
        </div>
      </div>
      <div className="flex flex-wrap gap-2">
        <Button onClick={() => exportImage(true)}>导出透明图层</Button>
        <Button variant="outline" onClick={() => exportImage(false)}>导出灰度蒙版</Button>
      </div>
      <p className="text-xs text-muted-foreground">粉色为选中区域。校正仅保留在此预览，收起前请导出 PNG。</p>
      {error && <p role="alert">{error}</p>}
    </div>
  )
}

export function MaskCorrection({ api, url, source, sequence }: {
  api: Props["api"]; url: string; source: Source; sequence: number
}) {
  const [ready, show] = useState<Ready>()
  const [error, fail] = useState("")
  const { mediaId, sha256 } = source
  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    let decoded: Ready | undefined
    async function load() {
      const bytes = await api.mediaFile({ mediaId, sha256 }, signal)
      const original = await createImageBitmap(new Blob([bytes]))
      try {
        const selection = await selectionFrom(url, signal, original)
        if (signal.aborted) {
          original.close()
          selection.close()
          return
        }
        decoded = { original, selection }
        show(decoded)
      } catch (cause) {
        original.close()
        throw cause
      }
    }
    void load().catch(cause => {
      if (!signal.aborted) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      controller.abort()
      decoded?.original.close()
      decoded?.selection.close()
    }
  }, [api, url, mediaId, sha256])
  if (error) {
    return <p role="alert">{error}</p>
  }
  return ready ? <Brush ready={ready} sequence={sequence} /> : <p role="status">正在读取原图…</p>
}
