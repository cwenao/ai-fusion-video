import { Button } from "@/components/ui/button"
import type { Desk } from "./types"
import { Picker } from "./picker"
import { moveClip, type Clips } from "./video-model"

export function SequenceOrder({ sequence, order, set, busy, changed }: {
  sequence: Desk["sequence"]; order: Clips; set: (value: Clips) => void; busy: boolean; changed: boolean
}) {
  const sorted = !changed && order.every((clip, index) => !clip.speed && sequence.clips[index].regionId === clip.regionId)
  const speedOptions = [
    { value: "HALF", label: "半速" }, { value: "normal", label: "原速" }, { value: "DOUBLE", label: "二倍速" },
  ]
  return (
    <section className="flex min-w-0 flex-col gap-2 text-sm">
      <div className="flex flex-wrap items-center gap-2">
        <h4 className="mr-auto font-medium">播放顺序</h4>
        <Button variant="outline" disabled={busy || sorted} onClick={() => set(sequence.clips)}>
          {changed ? "使用最新选片" : "恢复分镜顺序和原速"}
        </Button>
      </div>
      {changed ? <p role="alert">本集选片已变化，请载入最新选片并重新核对顺序和转场。</p> : order.length > 0 && (
        <p className="text-muted-foreground">原声随片段移动。独立配音的视频可变速，独立音轨和字幕保留原时码，请重新核对。</p>
      )}
      {!changed && order.map((clip, index) => (
        <div className="flex min-w-0 flex-wrap items-center gap-2 border-b border-border/20 py-1" key={clip.regionId}>
          <span className="min-w-0 grow basis-44 wrap-anywhere">
            {index + 1} · 镜头 {sequence.shots[clip.regionId].join("、")} · 第 {clip.partOrder} 段
          </span>
          {sequence.adjustable.includes(clip.regionId) && (
            <div className="w-28">
              <Picker label={"片段 " + clip.order + " 播放速度"} options={speedOptions}
                value={clip.speed ?? "normal"} disabled={busy} change={value => set(order.map((row, i) => {
                  if (i !== index) {
                    return row
                  }
                  return { ...row, speed: value === "HALF" || value === "DOUBLE" ? value : undefined }
                }))} />
            </div>
          )}
          <Button variant="ghost" disabled={busy || !index} aria-label={"前移片段 " + clip.order}
            onClick={() => set(moveClip(order, index, index - 1))}>前移</Button>
          <Button variant="ghost" disabled={busy || index === order.length - 1} aria-label={"后移片段 " + clip.order}
            onClick={() => set(moveClip(order, index, index + 1))}>后移</Button>
        </div>
      ))}
    </section>
  )
}
