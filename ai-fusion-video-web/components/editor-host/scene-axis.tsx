"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import type { Scene, World } from "@/lib/editor/truman"
import type { Cue } from "@/lib/editor/program"
import { checkCrossings, shiftTake, type AxisSample, type Crossing } from "@/lib/editor/scene-axis"
import { ScenePicker } from "./scene-picker"

interface AxisProps {
  scene: Scene
  source: Scene
  world: World
  change: (world: World) => void
  open: (cue: Cue) => void
}

export function SceneAxis({ scene, source, world, change, open, cues, sample, editable, playing }: AxisProps & {
  cues: Cue[]; editable: boolean; playing: boolean
  sample: (a: number, b: number, cues: Cue[]) => Promise<AxisSample[]>
}) {
  const actors = scene.objects.flatMap((item, i) => item.visible && /person/i.test(item.asset.shape ?? "") ?
    [{ label: item.name, value: i }] : [])
  const [first, chooseFirst] = useState(actors[0]?.value)
  const [second, chooseSecond] = useState(actors[1]?.value)
  const [result, report] = useState<{ world: World; a: number; b: number; data: ReturnType<typeof checkCrossings> }>()
  const [issue, fail] = useState("")
  const [busy, wait] = useState(false)
  const cuts = cues.filter(cue => cue.camera >= 0)
  if (actors.length < 2 || cuts.length < 2) {
    return null
  }
  const data = result?.world === world && result.a === first && result.b === second ? result.data : undefined
  async function inspect() {
    wait(true)
    fail("")
    try {
      const samples = await sample(first, second, cuts)
      report({ world, a: first, b: second, data: checkCrossings(cuts, samples) })
    } catch (error) {
      fail((error as Error).message)
    } finally {
      wait(false)
    }
  }
  function shift(item: Crossing) {
    try {
      change(shiftTake(source, world, scene, item))
      fail("")
    } catch (error) {
      fail((error as Error).message)
    }
  }
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <h4 className="font-medium">双人轴线</h4>
      <ScenePicker label="人物甲" items={actors} value={first} select={chooseFirst} />
      <ScenePicker label="人物乙" items={actors} value={second} select={chooseSecond} />
      {first === second ? <p role="alert" className="text-sm text-destructive">请选择两位不同的人物</p> :
        playing && <p className="text-sm text-muted-foreground">暂停后可检查越轴</p>}
      <Button variant="outline" disabled={busy || playing || first === second} onClick={inspect}>
        {busy ? "检查中…" : "检查越轴"}
      </Button>
      {issue && <p className="text-sm text-destructive" role="alert">{issue}</p>}
      {data && (
        <div className="flex flex-col gap-3 text-sm">
          <p role="status">{data.measured < 2 ? "可判定的切入点不足两个" :
            `已核对 ${data.measured} 个切入点，${data.crossings.length} 处越轴`}</p>
          {data.measured < cuts.length && <p className="text-muted-foreground">人物过近或机位贴近轴线的切入点已略过。</p>}
          {data.crossings.length > 0 && editable &&
            <p className="text-muted-foreground">切回同侧将平移整个镜头段。调整后请复核构图和相邻切点。</p>}
          {data.crossings.map(item => (
            <div key={item.cue.start} className="flex flex-col gap-2 border-t border-border/20 pt-3">
              <p className="wrap-anywhere">{item.cue.start.toFixed(2)} 秒 · {item.cue.label} · 片段 {item.cue.shot + 1}</p>
              <div className="flex flex-wrap gap-2">
                <Button variant="ghost" onClick={() => open(item.cue)}>查看片段</Button>
                {editable && <Button variant="outline" disabled={playing || busy}
                  onClick={() => shift(item)}>切回同侧</Button>}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  )
}
