"use client"

import { useReducer, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { RegionEditor } from "./region-editor"
import { Deflicker, editName } from "./deflicker"
import { Picker } from "./picker"
import { PlanEditor, type SegmentPlan } from "./plan-editor"
import { SegmentInbox } from "./segment-inbox"
import { changeRepairs, unavailable } from "./repair-list"
import { choiceRef, type Mapping, type Props, type Replacement, type Take } from "./types"

type RepairProps = Props & {
  mapping: Mapping
  take: Take
  view: (id: string) => void
  openMap: (mapping: Mapping) => void
  seekFrame: (frame: number) => void
}

export function Repair(props: RepairProps) {
  const { data, edit, busy, media, mapping, take, send, view, openMap, seekFrame } = props
  const { cuts, regionIds } = mapping.body
  const [regionId, select] = useState(regionIds[0])
  const region = cuts.regions[regionIds.indexOf(regionId)]
  const [start, enter] = useState(String(region.inFrame))
  const [end, exit] = useState(String(region.outFrame))
  const [sourceStart, from] = useState("0")
  const [sourceId, choose] = useState("")
  const [target, plan] = useState<SegmentPlan>()
  const [opened, expand] = useState(false)
  const [{ previous, edits, next }, update] = useReducer(changeRepairs, { previous: [], edits: [], next: [] })
  const source = media.find(m => m.source.mediaId === sourceId)?.source
  const locked = data.selections.some(row => row.state === "LOCKED" && region.shotIds.includes(row.body.shot.id))
  const valid = [start, end].every(f => /^\d{1,8}$/.test(f)) &&
    Number(start) >= region.inFrame && Number(end) <= region.outFrame && Number(start) < Number(end)
  const validSource = /^\d{1,8}$/.test(sourceStart)
  const range = { regionId, start: Number(start), end: Number(end) }
  const affected = data.scene.shots.flatMap(({ shot }, i) => region.shotIds.includes(shot.id) ? [data.scene.actions[i]] : [])
  const overlap = unavailable(edits, range.start, range.end)
  const { takeId } = take
  const segment = { ...range, cutMap: choiceRef(mapping), takeId }
  const append = (item: Replacement) => update({ type: "append", item })
  const name = (item: Replacement) => item.candidate ? "补拍回片" :
    media.find(m => m.source.mediaId === item.source.mediaId)?.name
  return (
    <details className="min-w-0" onToggle={e => expand(e.currentTarget.open)}>
      <summary className="cursor-pointer text-sm font-medium">局部补拍与试剪</summary>
      <div className="grid min-w-0 items-start gap-6 p-1 pt-4 text-sm lg:grid-cols-2">
        {edit && (
          <section className="flex min-w-0 flex-col gap-3">
            <Picker label="修订范围" value={regionId} change={id => {
              const span = cuts.regions[regionIds.indexOf(id)]
              select(id)
              enter(String(span.inFrame))
              exit(String(span.outFrame))
            }} options={cuts.regions.map((r, i) => ({
              label: `片段 ${r.order} · 帧 ${r.inFrame} – ${r.outFrame}`, value: regionIds[i],
            }))} />
            <div className="grid min-w-0 gap-3 sm:grid-cols-2">
              <label className="flex min-w-0 flex-col gap-2">原片入帧
                <Input type="number" disabled={locked} min={region.inFrame} max={region.outFrame - 1}
                  aria-invalid={!valid} value={start} onChange={e => enter(e.target.value)} />
              </label>
              <label className="flex min-w-0 flex-col gap-2">原片出帧（不含）
                <Input type="number" disabled={locked} min={region.inFrame + 1} max={region.outFrame}
                  aria-invalid={!valid} value={end} onChange={e => exit(e.target.value)} />
              </label>
            </div>
            {locked ? <p>请先解锁此镜头</p> : !valid ? <p role="alert">请在当前片段内填写有效帧号</p> :
              <p>等长替换 {Number(end) - Number(start)} 帧，保留原声。试剪结果将作为新候选。</p>}
            <div className="flex flex-wrap items-center gap-2">
              <Button variant="outline" disabled={!!target || busy || locked || !valid}
                onClick={() => plan({ segment, prompt: affected.join("\n"),
                  minSeconds: Math.ceil((segment.end - segment.start) * take.fpsDen / take.fpsNum) })}>规划补拍</Button>
              <Button variant="ghost" disabled={!valid} onClick={() => seekFrame(range.start)}>定位入帧</Button>
              {target && <Button variant="ghost" disabled={busy} onClick={() => plan(undefined)}>关闭补拍计划</Button>}
            </div>
            {target && (
              <PlanEditor key={target.retry?.plan.id ?? "new"} {...props} target={target} submitted={() => plan(undefined)} />
            )}
            {overlap && valid && <p role="status">{overlap}</p>}
            {opened && <Deflicker api={props.api} disabled={!valid || locked || busy || !!overlap}
              length={range.end - range.start}
              append={deflickerFrames => append({ ...range, source: take.source, sourceStart: range.start, deflickerFrames })} />}
            {opened && valid && <RegionEditor key={[takeId, mapping.id, mapping.revision, regionId, start, end].join("/")}
              api={props.api} send={send} manager={props.manager} take={take} cutMap={choiceRef(mapping)} regionId={regionId}
              region={region} start={range.start} end={range.end} disabled={locked || busy || !!overlap}
              append={pixel => append({ ...range, source: take.source, sourceStart: range.start, pixel })} />}
            <h4 className="pt-1 font-medium">使用已有素材</h4>
            <Picker label="替换素材" value={sourceId} change={choose} disabled={locked}
              options={media.filter(m => m.kind === "VIDEO").map(m => ({ label: m.name, value: m.source.mediaId }))} />
            <label className="flex min-w-0 flex-col gap-2">素材入帧
              <Input type="number" min={0} disabled={locked} value={sourceStart} aria-invalid={!validSource}
                onChange={e => from(e.target.value)} />
            </label>
            {!validSource && <p role="alert">请输入从 0 开始的素材帧号</p>}
            <div>
              <Button variant="outline" disabled={!source || !valid || !validSource || busy || locked || !!overlap}
                onClick={() => append({ ...range, source: source!, sourceStart: Number(sourceStart) })}>加入试剪</Button>
            </div>
          </section>
        )}
        <div className="flex min-w-0 flex-col gap-4">
          {edit && (
            <section className="flex min-w-0 flex-col gap-3">
              <div className="flex flex-wrap items-center gap-2">
                <h4 className="mr-auto font-medium">已选片段 · {edits.length} / 8</h4>
                <Button variant="ghost" disabled={busy || !previous.length} onClick={() => update({ type: "undo" })}>撤回</Button>
                <Button variant="ghost" disabled={busy || !next.length} onClick={() => update({ type: "redo" })}>还原</Button>
              </div>
              {edits.map(item => (
                <div key={item.start} className="flex flex-wrap items-center gap-2">
                  <Button variant="outline" onClick={() => seekFrame(item.start)}>帧 {item.start} – {item.end}</Button>
                  <span className="min-w-0 grow basis-36">
                    {item.deflickerFrames || item.pixel ? editName(item) : `${name(item)} · 从帧 ${item.sourceStart} 开始`}
                  </span>
                  <Button variant="destructive-ghost" disabled={busy}
                    onClick={() => update({ type: "remove", start: item.start })}>移除</Button>
                </div>
              ))}
              <Button disabled={busy || !edits.length} onClick={() =>
                send<{ takeId: string }>(`/h3/takes/${takeId}/repairs`,
                  { cutMap: choiceRef(mapping), edits }, result => view(result.takeId))}>生成试剪</Button>
            </section>
          )}
          {opened && (
            <SegmentInbox {...props} takeId={takeId} edits={edits} append={append} openMap={openMap}
              retry={retry => plan({ segment: retry.request.segment!, retry, minSeconds: retry.request.durationSeconds,
                prompt: retry.compiledPrompt })} />
          )}
        </div>
      </div>
    </details>
  )
}
