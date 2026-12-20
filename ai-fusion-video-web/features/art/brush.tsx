"use client"

import type { Layer, LayerChange, ArtDraft } from "@/lib/editor/types"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"

export type Brush = { size: number; erase: boolean }

export function maskError({ layers, width, height, retouch }: ArtDraft) {
  let points = retouch?.mask.reduce((count, stroke) => count + stroke.points.length, 0) ?? 0
  let area = retouch ? width * height : 0
  for (const layer of layers) {
    if (layer.mask) {
      area += layer.w * layer.h
      points += layer.mask.reduce((count, stroke) => count + stroke.points.length, 0)
    }
  }
  return points > 16384 || area > 67108864 ? "蒙版过大，请缩小绘制范围或减少笔画" : ""
}

export function BrushControls({ layer, brush, set, update, retouch }: {
  retouch?: boolean
  layer: Layer
  brush: Brush
  set: (value: Brush) => void
  update: (value: LayerChange) => void
}) {
  const { mask } = layer
  if (!mask) {
    return (
      <Button variant="outline" disabled={!layer.visible}
        onClick={() => {
          set({ ...brush, erase: false })
          update({ mask: [] })
        }}>按画笔选区显示</Button>
    )
  }
  return (
    <section className="flex min-w-0 flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2">
        {[false, true].map(erase => (
          <Button key={String(erase)} variant={erase === brush.erase ? "secondary" : "ghost"}
            aria-pressed={erase === brush.erase} disabled={!layer.visible}
            onClick={() => set({ ...brush, erase })}>{erase ? "擦除选区" : "画笔"}</Button>
        ))}
        {retouch ? (
          <Button variant="outline" disabled={!mask.length} onClick={() => update({ mask: [] })}>清空选区</Button>
        ) : <Button variant="outline" onClick={() => update({ mask: undefined })}>显示整层</Button>}
      </div>
      <label className="flex min-w-0 flex-col gap-2 text-sm">
        笔宽 · 图层短边的 {brush.size}%
        <Input type="range" min={1} max={100} step={1} value={brush.size} disabled={!layer.visible}
          onChange={e => set({ ...brush, size: e.target.valueAsNumber })} />
      </label>
      <p className="text-sm text-muted-foreground" role="status">
        {mask.length} / 128 笔 · {!layer.visible ? "图层已隐藏" : mask.length === 128 ?
          "已达上限，可撤销笔画" : retouch ? "在原图上标出重绘区域" : "在图层内拖动画笔，只有选区内的效果可见"}
      </p>
    </section>
  )
}
