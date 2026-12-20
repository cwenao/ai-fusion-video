"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { applyGround, groundOptions } from "@/lib/editor/terrain"
import { groundErrors, type GroundProposal, type GroundRoute } from "@/lib/editor/terrain-protocol"
import type { Direction, Scene, World } from "@/lib/editor/truman"
import { ScenePicker } from "./scene-picker"

type Props = {
  scene: Scene; source: Scene; world: World; direction: Direction; selected: number
  ground: (index: number, floor: number, target: GroundRoute) => Promise<GroundProposal>
  change?: (world: World) => void
}

export function SceneGround({ scene, source, world, direction, selected, ground, change }: Props) {
  const { targets, floors } = groundOptions(scene, direction, world, selected)
  const [floor, selectFloor] = useState(-1)
  const [index, choose] = useState(0)
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const [preview, show] = useState<{ world: World; result: GroundProposal }>()
  if (!floors.length || !scene.objects[selected].visible) {
    return null
  }
  const target = targets[index]
  const result = preview?.world === world ? preview.result : undefined
  const edits = result && "points" in result ? result.points.flatMap((point, i) => {
    const original = target.points[i]
    if (point.every((n, j) => n === original[j])) {
      return []
    }
    const detour = result.detours.includes(i)
    return [{ i, detour, from: detour ? original.join(" / ") : original[1], to: detour ? point.join(" / ") : point[1] }]
  }) : []
  function reset() {
    fail("")
    show(undefined)
  }
  async function measure() {
    wait(true)
    reset()
    try {
      show({ world, result: await ground(selected, floor, target) })
    } catch {
      fail("场景已变化或尚未就绪，请重新检查")
    } finally {
      wait(false)
    }
  }
  function apply() {
    if (change && result && "points" in result) {
      try {
        change(applyGround(source, world, selected, target, result.points))
        reset()
      } catch (cause) {
        fail((cause as Error).message)
      }
    }
  }
  return (
    <details className="min-w-0 text-sm">
      <summary className="cursor-pointer">贴合地形与绕行</summary>
      <div className="flex min-w-0 flex-col gap-3 py-3">
        {busy ? <p role="status">正在检查路线…</p> : <>
          {targets.length > 1 && <ScenePicker label="调整范围" value={index}
            items={targets.map((t, value) => ({ value, label: t.name }))}
            select={value => {
              choose(value)
              reset()
            }} />}
          <ScenePicker label="支撑面" value={floor}
            items={[{ label: "选择支撑面", value: -1 }, ...floors]} select={value => {
              selectFloor(value)
              reset()
            }} />
          <p className="text-xs text-muted-foreground">
            按选定地表或静态物体调整高度，只检查静态障碍。{target.path && "绕行会移动中间锚点，请复核走位时长和触发动作。"}
          </p>
          <Button variant="outline" disabled={floor < 0} onClick={measure}>预览调整</Button>
        </>}
        {error && <p role="alert" className="text-destructive">{error}</p>}
        {result && ("issue" in result ? (
          <p role="status" className="wrap-anywhere">
            {target.path && "锚点 " + (result.segment + 1) + " · "}{groundErrors[result.issue]}
            {result.obstacle !== undefined && " · " + scene.objects[result.obstacle].name}
          </p>
        ) : edits.length ? <>
          <ol className="flex flex-col gap-1 wrap-anywhere text-xs">
            {edits.map(row => <li key={row.i}>
              {target.path && "锚点 " + (row.i + 1) + " · "}{row.detour ? "绕行 XYZ" : "高度 Y"} · {row.from} → {row.to}
            </li>)}
          </ol>
          {change && <Button onClick={apply}>应用到草稿</Button>}
        </> : <p role="status">当前位置已贴合支撑面</p>)}
      </div>
    </details>
  )
}
