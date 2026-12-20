"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import type { Clearance } from "@/lib/editor/frame"
import type { Scene, World } from "@/lib/editor/truman"
import { ScenePicker } from "./scene-picker"

type Props = {
  scene: Scene; world: World; inspect: (index: number, end?: number) => Promise<Clearance>
  selected: number; pick: (index: number) => void; timeline?: { end: number }
}

export function SceneSpace({ scene, world, inspect, selected, pick, timeline }: Props) {
  const [busy, wait] = useState(false)
  const [issue, fail] = useState("")
  const [sample, show] = useState<{ world: World; index: number; result: Clearance }>()
  const item = scene.objects[selected]
  const result = sample?.world === world && sample.index === selected ? sample.result : undefined
  async function measure(end?: number) {
    wait(true)
    fail("")
    show(undefined)
    try {
      show({ world, index: selected, result: await inspect(selected, end) })
    } catch (error) {
      fail(error instanceof Error ? error.message : "请暂停播放并等待场景就绪后重试")
    } finally {
      wait(false)
    }
  }
  return (
    <div className="flex min-w-0 flex-col gap-2 text-sm">
      {timeline && <ScenePicker label="检查物体" value={selected} select={pick}
        items={scene.objects.map((obj, value) => ({ value, label: obj.name }))} />}
      <div className="flex flex-wrap gap-2">
        <Button variant="outline" disabled={busy || !item.visible}
          onClick={() => measure()}>检查穿插与落地</Button>
        {timeline && <Button variant="outline" disabled={busy || !item.visible}
          onClick={() => measure(timeline.end)}>检查后续 10 秒</Button>}
      </div>
      {busy && <p role="status">正在检查…</p>}
      {issue && <p role="alert">{issue}</p>}
      {result && <div className="flex min-w-0 flex-col gap-2 wrap-anywhere" role="status">
        <strong>{item.name} · {result.time === null ? "静态站位" : result.time.toFixed(3) + " 秒采样"}</strong>
        {result.empty ? <p>没有可检查的几何体</p> : <>
          <p>{result.overlaps.length ? "包围盒重叠 · " + result.overlaps.map(i => scene.objects[i].name).join("、")
            : "未发现包围盒重叠"}</p>
          <p>{result.support ? "中心下方 · " + scene.objects[result.support.index].name + " · " +
            (Math.abs(result.support.gap) <= 0.001 ? "接触" :
              (result.support.gap > 0 ? "间距 " : "穿入 ") + Math.abs(result.support.gap).toFixed(3) + " 场景单位")
            : "中心下方未检测到支撑面"}</p>
          {result.sweep && <>
            <p>每秒采样 24 次 · 检查至 {result.sweep.until.toFixed(3)} 秒</p>
            {!result.sweep.hits.length && <p>未发现重叠采样点</p>}
            {result.sweep.hits.map(hit => (
              <p key={hit.index}>{scene.objects[hit.index].name} · 首次重叠 {hit.time.toFixed(3)} 秒</p>
            ))}
          </>}
          <p className="text-muted-foreground">请结合画面核对。移动播放位置后可重新检查。</p>
        </>}
      </div>}
    </div>
  )
}
