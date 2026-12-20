import { Button } from "@/components/ui/button"
import type { Staging } from "@/lib/editor/types"

const motions = [["WALK", "迈步"], ["TURN", "转身"], ["WAVE", "挥手"]] as const
const lighting = [["WARM", "暖光"], ["COOL", "冷光"]] as const

export function PerformanceControls({ staging, editable, update }: {
  staging: Staging
  editable: boolean
  update: (value: Staging) => void
}) {
  function toggle(field: "motion" | "light", value: Staging["motion" | "light"]) {
    const next = { ...staging }
    if (next[field] === value) {
      delete next[field]
      update(next)
    } else {
      update({ ...next, [field]: value })
    }
  }
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2" role="group" aria-label="白模动作">
        <span className="text-sm">动作</span>
        {motions.map(([value, name]) => (
          <Button key={value} variant={staging.motion === value ? "secondary" : "outline"} disabled={!editable}
            aria-pressed={staging.motion === value} onClick={() => toggle("motion", value)}>{name}</Button>
        ))}
      </div>
      <div className="flex flex-wrap items-center gap-2" role="group" aria-label="白模灯光">
        <span className="text-sm">灯光</span>
        {lighting.map(([value, name]) => (
          <Button key={value} variant={staging.light === value ? "secondary" : "outline"} disabled={!editable}
            aria-pressed={staging.light === value} onClick={() => toggle("light", value)}>{name}</Button>
        ))}
      </div>
    </div>
  )
}
