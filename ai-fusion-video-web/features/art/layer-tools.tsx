"use client"

import { useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { hasLink } from "@/lib/editor/draft-memory"
import { alignLayer, anchors, bitmap, fitLayer, imageDigest, raster, type Caption } from "@/lib/editor/art-layers"
import type { Layer, LayerChange, Rect } from "@/lib/editor/types"

type Insert = "image" | "background" | "text"
const titles = { text: "添加文字", image: "添加图片", background: "添加背景" }

// 字形在确认时按本机字体生成一次。保存、重开及服务端导出共用同一份透明 PNG。
async function captionPixels({ text, color, size }: Caption) {
  const canvas = document.createElement("canvas")
  const ctx = canvas.getContext("2d")!
  const font = "600 " + size + "px sans-serif"
  const lines = text.split("\n")
  const height = Math.ceil(size * 1.4)
  ctx.font = font
  const metrics = lines.map(line => ctx.measureText(line))
  const left = Math.ceil(Math.max(0, ...metrics.map(line => line.actualBoundingBoxLeft)))
  const width = left + Math.ceil(Math.max(...metrics.map(line => Math.max(line.width, line.actualBoundingBoxRight))))
  if (width > 4096) {
    throw new Error("文字过宽，请换行或减小字号")
  }
  canvas.width = Math.max(1, width)
  canvas.height = height * lines.length
  ctx.font = font
  ctx.fillStyle = color
  ctx.textBaseline = "middle"
  for (const [i, line] of lines.entries()) {
    ctx.fillText(line, left, (i + 0.5) * height)
  }
  const png = await new Promise<Blob>((resolve, reject) => {
    canvas.toBlob(blob => {
      if (blob) {
        resolve(blob)
      } else {
        reject(new Error("文字图片生成失败，请缩小字号"))
      }
    }, "image/png")
  })
  return new Uint8Array(await png.arrayBuffer())
}

function LayerDialog({ kind, original, crop, apply, close }: {
  kind: Insert
  original?: Layer
  crop: Rect
  apply: (layer: Layer) => boolean
  close: () => void
}) {
  const [caption, set] = useState<Caption>(original?.kind === "text" ? original.caption :
    { text: "", size: 36, color: "#ffffff" })
  const [file, choose] = useState<File>()
  const [error, fail] = useState("")
  const [pending, wait] = useState(false)
  const busy = useRef(false)
  const writing = kind === "text"
  const issue = caption.text.split("\n").length > 8 ? "文字最多 8 行" : hasLink(caption.text) ? "请移除文字中的链接" : ""
  const valid = writing ? !!caption.text.trim() && !issue : !!file
  function change(fields: Partial<Caption>) {
    fail("")
    set({ ...caption, ...fields })
  }

  async function commit() {
    if (busy.current) {
      return
    }
    busy.current = true
    wait(true)
    fail("")
    try {
      const data = writing ? await captionPixels(caption) : new Uint8Array(await file!.arrayBuffer())
      const image = bitmap(data)
      const decoded = await createImageBitmap(image.blob)
      decoded.close()
      const sha256 = await imageDigest(data)
      const frame = original ? { x: original.x, y: original.y, w: crop.x + crop.w - original.x, h: crop.y + crop.h - original.y } : crop
      const bounds = fitLayer(frame, image.width, image.height, !writing)
      const common = { ...bounds, visible: true, opacity: 100, sha256, [raster]: image }
      const next: Layer = kind === "text" ?
        { ...common, kind, caption } : { ...common, kind }
      if (original) {
        next.x = original.x
        next.y = original.y
        next.mask = original.mask
        next.visible = original.visible
        next.opacity = original.opacity
      }
      if (apply(next)) {
        close()
      }
    } catch (cause) {
      fail(cause instanceof DOMException ? "无法读取图片，请检查 PNG 文件" : (cause as Error).message)
    } finally {
      busy.current = false
      wait(false)
    }
  }

  return (
    <Dialog open onOpenChange={open => {
      if (!open && !pending) {
        close()
      }
    }}>
      <DialogContent showCloseButton={false} className="flex max-h-[calc(100vh-2rem)] flex-col overflow-hidden">
        <DialogHeader className="shrink-0">
          <DialogTitle>{original ? "编辑文字" : titles[kind]}</DialogTitle>
        </DialogHeader>
        <div className="min-h-0 overflow-y-auto scroll-py-2">
          <div className="flex min-w-0 flex-col gap-4 p-2">
            {writing ? (
              <>
                <label className="flex min-w-0 flex-col gap-2">文字内容
                  <Textarea value={caption.text} maxLength={256} aria-invalid={!!issue || !!error} disabled={pending}
                    placeholder="最多 8 行，共 256 字" onChange={event => change({ text: event.target.value })} />
                </label>
                <label className="flex min-w-0 flex-col gap-2">字号 · {caption.size} px
                  <Input type="range" min={8} max={256} value={caption.size} disabled={pending}
                    onChange={event => change({ size: event.target.valueAsNumber })} />
                </label>
                <label className="flex min-w-0 flex-col gap-2">文字颜色
                  <Input type="color" value={caption.color} disabled={pending}
                    onChange={event => change({ color: event.target.value })} />
                </label>
                <p className="text-muted-foreground">
                  {original ? "按本机字体更新，保留左上角位置并重新计算文字尺寸。" : "按本机字体绘制，过长时等比缩小至裁区内。"}
                </p>
              </>
            ) : (
              <>
                <label className="flex min-w-0 flex-col gap-2">PNG 图层
                  <Input type="file" accept="image/png" disabled={pending} aria-invalid={!!error} onChange={event => {
                    const selected = event.target.files?.[0]
                    const invalid = selected && selected.size > 8 * 1024 * 1024
                    fail(invalid ? "请选择 8 MiB 以内的 PNG 图层" : "")
                    choose(invalid ? undefined : selected)
                  }} />
                </label>
                <p className="text-muted-foreground">
                  静态 PNG，边长最多 4096 像素，文件不超过 8 MiB。
                  {kind === "background" ? "背景仅在原图透明处可见。" : "图片将等比放入裁区，叠在原图上方。"}
                </p>
              </>
            )}
            {(issue || error) && <p role="alert" className="text-destructive">{issue || error}</p>}
          </div>
        </div>
        <DialogFooter className="shrink-0">
          <Button variant="outline" disabled={pending} onClick={close}>取消</Button>
          <Button disabled={pending || !valid} onClick={commit}>{pending ? "处理中…" : original ? "更新文字" : "加入图层"}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

export function LayerTools({ crop, frame, layer, disabled, insert, update }: {
  crop: Rect
  frame: Rect
  layer?: Layer
  disabled: boolean
  insert: (value: Layer, replace: boolean) => boolean
  update: (value: LayerChange) => void
}) {
  const [mode, select] = useState<Insert | "edit">()
  const fits = layer && layer.w <= crop.w && layer.h <= crop.h
  return (
    <>
      <div className="flex flex-wrap gap-2">
        {(["text", "image", "background"] as const).map(kind => (
          <Button key={kind} variant="outline" disabled={disabled} onClick={() => select(kind)}>{titles[kind]}</Button>
        ))}
        {layer?.kind === "text" && <Button variant="outline" onClick={() => select("edit")}>编辑文字</Button>}
      </div>
      {mode && <LayerDialog kind={mode === "edit" ? "text" : mode} original={mode === "edit" ? layer : undefined}
        crop={mode === "edit" ? frame : crop} apply={next => insert(next, mode === "edit")} close={() => select(undefined)} />}
      {layer && (
        <details className="min-w-0 text-sm">
          <summary className="cursor-pointer font-medium">对齐裁区</summary>
          <div className="flex flex-col gap-2 p-1 pt-3">
            <div className="grid min-w-0 grid-cols-3 gap-2">
              {anchors.map((name, index) => (
                <Button key={name} variant="secondary" disabled={!fits}
                  onClick={() => update(alignLayer(crop, layer, index))}>{name}</Button>
              ))}
            </div>
            {!fits && <p className="text-muted-foreground">图层大于裁区，请先缩小。</p>}
            {"sha256" in layer && <Button variant="outline" onClick={() =>
              update(fitLayer(crop, layer[raster].width, layer[raster].height, true))}>等比适应裁区</Button>}
          </div>
        </details>
      )}
    </>
  )
}
