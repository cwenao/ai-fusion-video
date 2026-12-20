"use client"

import { useState } from "react"
import { SafeImage } from "@/components/media/managed-image"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Picker } from "./picker"
import { directions, cameraStyle, motionTitle } from "./video-model"
import { sourceName, type Props, type Scene, type Still } from "./types"

export function StillPreview({ still }: { still: Still }) {
  const [frame, seek] = useState(0)
  const current = Math.min(frame, still.frames - 1)
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <div className="relative aspect-video w-full max-w-xl overflow-hidden rounded-xl bg-black">
        <div className="relative size-full" style={cameraStyle(still, current)}>
          <SafeImage alt="静帧背景" className="size-full object-contain" src={sourceName(still.background)} />
          {still.overlay && (
            <SafeImage alt="静帧前景" className="absolute inset-0 size-full object-contain"
              style={{ opacity: still.opacity / 100 }} src={sourceName(still.overlay)} />
          )}
        </div>
      </div>
      {still.move && (
        <label className="flex min-w-0 max-w-xl flex-col gap-2 text-sm">
          {motionTitle(still)} · 第 {current + 1} 帧
          <Input type="range" min={0} max={still.frames - 1} value={current} aria-label="预览运镜"
            onChange={event => seek(Number(event.target.value))} />
        </label>
      )}
      <p className="text-sm text-muted-foreground">
        {still.frames} 帧 · {(still.frames / 24).toFixed(3)} 秒 · 24 帧/秒
        {still.overlay && ` · 前景不透明度 ${still.opacity}%`}
      </p>
    </div>
  )
}

export function StillSelection({ shot, base, media, send, busy }: Pick<Props, "media" | "send" | "busy"> & {
  shot: Scene["shots"][number]
  base: number
}) {
  const [back, background] = useState("")
  const [front, overlay] = useState("none")
  const [direction, direct] = useState("none")
  const [zoom, scale] = useState("120")
  const [alpha, opacity] = useState("100")
  const [frames, duration] = useState(String(Math.round((shot.endMs - shot.startMs) * 24 / 1000)))
  const images = media.filter(row => row.kind === "IMAGE")
  const options = images.map(row => ({ value: row.source.mediaId, label: row.name }))
  const image = images.find(m => m.source.mediaId === back)
  const top = images.find(m => m.source.mediaId === front)
  const validLength = /^\d+$/.test(frames) && Number(frames) >= (direction === "none" ? 1 : 2) && Number(frames) <= 1440
  const validAlpha = front === "none" || /^\d+$/.test(alpha) && Number(alpha) >= 1 && Number(alpha) <= 100
  const validZoom = direction === "none" || /^\d+$/.test(zoom) && Number(zoom) >= 101 && Number(zoom) <= 200
  const still = image && validZoom && (front === "none" || top) && validAlpha && validLength ? {
    move: direction === "none" ? undefined : { direction, zoomPercent: Number(zoom) },
    background: image.source, overlay: top?.source, opacity: top ? Number(alpha) : 100, frames: Number(frames),
  } : undefined

  return (
    <details className="min-w-0">
      <summary className="cursor-pointer text-sm font-medium">用静帧选片</summary>
      <div className="flex min-w-0 flex-col gap-3 p-1 pt-3">
        <div className="grid min-w-0 gap-3 sm:grid-cols-2">
          <label className="flex min-w-0 flex-col gap-2 text-sm">背景
            <Picker label="选择背景图" value={back} change={background} options={options} />
          </label>
          <label className="flex min-w-0 flex-col gap-2 text-sm">前景
            <Picker label="选择前景图" value={front} change={overlay}
              options={[{ value: "none", label: "无" }, ...options]} />
          </label>
          <label className="flex min-w-0 flex-col gap-2 text-sm">显示帧数（{direction === "none" ? 1 : 2}–1440）
            <Input type="number" min={direction === "none" ? 1 : 2} max={1440} value={frames} aria-invalid={!validLength}
              onChange={e => duration(e.target.value)} />
          </label>
          <label className="flex min-w-0 flex-col gap-2 text-sm">前景不透明度（1–100%）
            <Input type="number" min={1} max={100} value={alpha} disabled={!top}
              aria-invalid={!validAlpha} onChange={e => opacity(e.target.value)} />
          </label>
          <label className="flex min-w-0 flex-col gap-2 text-sm">运镜
            <Picker label="选择运镜" options={directions} value={direction} change={direct} disabled={busy} />
          </label>
          <label className="flex min-w-0 flex-col gap-2 text-sm">最大放大比例（101–200%）
            <Input type="number" min={101} max={200} value={zoom} disabled={busy || direction === "none"}
              aria-invalid={!validZoom} onChange={e => scale(e.target.value)} />
          </label>
        </div>
        {still && <StillPreview still={still} />}
        <div>
          <Button variant="outline" disabled={busy || !still} onClick={() => send("/still-selections", {
            shot: shot.shot, baseSelectionVersion: base, still,
          })}>保存静帧选片</Button>
        </div>
      </div>
    </details>
  )
}
