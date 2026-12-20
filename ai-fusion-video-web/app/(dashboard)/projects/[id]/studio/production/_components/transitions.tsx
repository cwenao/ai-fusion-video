import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Picker } from "./picker"
import type { Clips, DipRow } from "./video-model"

export function Transitions({ clips, rows, errors, busy, update }: {
  clips: Clips
  rows: DipRow[]
  errors: { position: boolean; frames: boolean }[]
  busy: boolean
  update: (rows: DipRow[]) => void
}) {
  const options = clips.slice(0, -1).map((clip, index) => ({
    value: clip.regionId, label: `片段 ${index + 1} → ${index + 2}`, next: clips[index + 1].regionId,
  }))
  const free = options.find(option => !rows.some(row => row.fromRegion === option.value))
  function replace(row: DipRow, change: Partial<DipRow>) {
    update(rows.map(item => item.id === row.id ? { ...item, ...change } : item))
  }
  return (
    <section className="flex min-w-0 flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2">
        <h4 className="font-medium">淡黑转场</h4>
        <Button variant="outline" className="ml-auto" disabled={busy || !free || rows.length >= 64}
          onClick={() => free && update([...rows, {
            id: crypto.randomUUID(), fromRegion: free.value, toRegion: free.next, frames: "6",
          }])}>添加转场</Button>
      </div>
      {rows.map((row, index) => {
        const error = errors[index]
        return (
          <div key={row.id} className="flex min-w-0 flex-col gap-2">
            <div className="grid min-w-0 items-end gap-2 sm:grid-cols-[2fr_1fr_auto]">
              <label className="flex min-w-0 flex-col gap-2 text-sm">相邻片段
                <Picker label="选择转场位置" options={options} value={error.position ? "" : row.fromRegion}
                  disabled={busy} change={fromRegion => replace(row, {
                    fromRegion, toRegion: options.find(item => item.value === fromRegion)!.next,
                  })} />
              </label>
              <label className="flex min-w-0 flex-col gap-2 text-sm">切点前后各（帧）
                <Input type="number" min={1} max={120} value={row.frames} aria-invalid={error.frames}
                  disabled={busy} onChange={event => replace(row, { frames: event.target.value })} />
              </label>
              <Button variant="destructive-ghost" disabled={busy} aria-label={`移除转场 ${index + 1}`}
                onClick={() => update(rows.filter(item => item.id !== row.id))}>移除</Button>
            </div>
            {error.position && <p className="text-sm text-destructive" role="alert">请选择当前时间线上未使用的切点</p>}
            {error.frames && <p className="text-sm text-destructive" role="alert">输入 1–120 之间的整数</p>}
          </div>
        )
      })}
    </section>
  )
}
