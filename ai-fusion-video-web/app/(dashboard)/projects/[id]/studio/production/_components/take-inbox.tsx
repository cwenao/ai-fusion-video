"use client"

import { useMemo, useRef, useState } from "react"
import { GenerationReviewBadge } from "@/components/generation-review/generation-review-badge"
import { CaptionHistory } from "./caption-history"
import { ReceiptAction } from "./receipt-action"
import { ManagedVideo } from "@/components/media/managed-video"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { frameTimes, FrameStrip } from "@/features/cuts/frame-strip"
import { SegmentPreview } from "@/features/cuts/segment-preview"
import { RepairCompare } from "./repair-compare"
import { Repair } from "./repair"
import { Picker } from "./picker"
import { PrevisPicker, PrevisReference } from "./previs-reference"
import { choiceRef, panel, sourceName, stateName, type Mapping, type Props, type PrevisLink, type Region, type Take } from "./types"

interface InboxProps extends Props {
  captions?: boolean
  page: number
  go: (n: number) => void
  review: () => void
}

export function TakeInbox(props: InboxProps) {
  const { media, data, edit, send, busy, page, go } = props
  const [selected, select] = useState("")
  const [previs, link] = useState<PrevisLink>()
  const [current, watch] = useState("")
  const videos = media.filter(m => m.kind === "VIDEO")
  const original = videos.find(m => m.source.mediaId === selected)
  // 登记或试剪回执先于列表刷新到达，期间不得短暂打开首条旧片。
  const take = current ? data.takes.find(t => t.takeId === current) : data.takes[0]
  function turn(n: number) {
    watch("")
    go(n)
  }
  return (
    <div className="flex min-w-0 flex-col gap-4">
      {edit && (
        <div className="flex min-w-0 flex-col gap-2 p-1">
          <div className="flex flex-wrap items-center gap-2">
            <div className="min-w-0 grow basis-64">
              <Picker value={selected} disabled={busy} change={value => {
                select(value)
                link(undefined)
              }} label="选择项目视频" options={videos.map(m => ({ label: m.name, value: m.source.mediaId }))} />
            </div>
            <Button disabled={!original || busy} variant="outline" onClick={() => send<{ takeId: string }>("/h3/takes/import",
              { scene: data.scene.scene, source: original!.source, previsRevisionId: previs?.revisionId }, result => {
                watch(result.takeId)
                select("")
                link(undefined)
                go(1)
              })}>登记原片</Button>
          </div>
          {original && <PrevisPicker key={selected} api={props.api} scene={data.scene.scene} busy={busy}
            value={previs} change={link} />}
        </div>
      )}
      <div className="flex flex-wrap items-center gap-2">
        {page > 1 && <Button variant="ghost" onClick={() => turn(page - 1)}>上一页</Button>}
        {data.takes.map((row, i) => (
          <Button key={row.takeId} variant={row.takeId === take?.takeId ? "secondary" : "outline"}
            aria-pressed={row.takeId === take?.takeId} onClick={() => watch(row.takeId)}>
            {row.repair ? "试剪" : row.publicTaskId ? "生成" : "登记"} {(page - 1) * 10 + i + 1} · {stateName(row.state)}
          </Button>
        ))}
        {data.hasMore && <Button variant="ghost" onClick={() => turn(page + 1)}>下一页</Button>}
      </div>
      {!take ? (
        <p className="text-sm text-muted-foreground" role="status">
          {current ? "本页暂无所选候选，请刷新或切换原片" : "暂无候选，请登记项目视频或提交整场生成。"}
        </p>
      ) :
        take.state === "READY" ? <CutMap key={take.takeId} {...props} take={take} view={id => {
          watch(id)
          go(1)
        }} /> : (
          <div className="flex flex-wrap items-center gap-2">
            <p>{take.reason || stateName(take.state)}</p>
            {take.publicTaskId && <ReceiptAction row={take} busy={busy} edit={edit} send={send} />}
            {edit && take.canRetryAnalysis && (
              <Button variant="outline" disabled={busy} onClick={() => send("/h3/takes/retry-analysis",
                { id: take.takeId, version: take.revision })}>重试分析</Button>
            )}
            {edit && ["RUNNING", "INGESTING", "QUEUED"].includes(take.state) && (
              <Button variant="outline" disabled={busy} onClick={() => send(`/h3/takes/${take.takeId}/cancel`,
                { expectedRevision: take.revision, reason: "取消候选处理" })}>取消处理</Button>
            )}
          </div>
        )}
    </div>
  )
}

type Slice = { end: number; shot: string; reason: string }
function CutMap({ take, view, ...props }: InboxProps & { take: Take; view: (id: string) => void }) {
  const { data, edit, busy, send } = props
  const video = useRef<HTMLVideoElement>(null)
  const times = useMemo(() => frameTimes(take.index), [take.index])
  const [position, move] = useState(0)
  const [duration, measure] = useState(0)
  const shots = data.scene.shots
  function intervals(cuts: number[]): Slice[] {
    return [...cuts, take.sourceFrames].map((end, i) => ({ end, shot: shots[i]?.shot.id ?? "", reason: "" }))
  }
  const [parts, update] = useState(() => intervals(take.index.cutFrames))
  const [selectedMap, choose] = useState<Mapping>()
  const saved = selectedMap ?? take.maps[0]
  const maps = saved && !take.maps.some(m => m.id === saved.id) ? [saved, ...take.maps] : take.maps
  const options = shots.map((item, i) => ({ label: `镜 ${i + 1} · ${data.scene.actions[i]}`, value: item.shot.id }))
  options.push({ label: "弃用", value: "exclude" })
  function change(i: number, fields: Partial<Slice>) {
    update(parts.map((item, j) => j === i ? { ...item, ...fields } : item))
  }
  const start = (i: number) => i ? parts[i - 1].end : 0
  const valid = (i: number) => Number.isInteger(parts[i].end) && start(i) < parts[i].end && parts[i].end <= take.sourceFrames
  const filled = parts.every((p, i) => valid(i) && p.shot && (p.shot !== "exclude" || p.reason.trim()))
  function seek(ms: number) {
    video.current!.pause()
    video.current!.currentTime = ms / 1000
    move(Math.round(ms))
  }
  function save() {
    const regions: Region[] = []
    const excluded: { inFrame: number; outFrame: number; reason: string }[] = []
    parts.forEach((row, i) => {
      const bounds = { inFrame: start(i), outFrame: row.end }
      if (row.shot === "exclude") {
        excluded.push({ ...bounds, reason: row.reason })
      } else {
        regions.push({ ...bounds, order: regions.length + 1, shotIds: [row.shot] })
      }
    })
    const { source, sourceFrames, fpsNum, fpsDen } = take
    void send<{ mapping: Mapping }>(`/h3/takes/${take.takeId}/cut-maps`, {
      takeRevision: take.revision, source, sourceFrames, fpsNum, fpsDen, regions, excluded,
    }, result => choose(result.mapping))
  }
  return (
    <>
      <section className="grid min-w-0 items-start gap-4 xl:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)]">
        <div className="flex min-w-0 flex-col gap-3">
          <ManagedVideo ref={video} src={sourceName(take.source)} controls className="aspect-video w-full rounded-xl bg-muted"
            onLoadedMetadata={e => measure(e.currentTarget.duration * 1000)}
            onTimeUpdate={e => move(Math.round(e.currentTarget.currentTime * 1000))} />
          <p className="text-sm">{take.sourceFrames} 帧 · {take.index.averageFrameRate} fps · {take.index.audioSampleRates.length ? take.index.audioSampleRates.join(" / ") + " Hz" : "无音轨"}</p>
          {props.captions && <CaptionHistory take={take} api={props.api} seek={seek} />}
          {take.previs && <PrevisReference link={take.previs} />}
          {take.reviewExpected && (
            <div className="flex items-center gap-2 text-sm">
              原片审查
              <GenerationReviewBadge expected source={sourceName(take.source)} />
            </div>
          )}
          {take.repair && <RepairCompare take={take} times={times} ready={duration > 0} seek={seek} />}
          {duration > 0 && (
            <>
              <FrameStrip index={take.index} times={times} timeMs={position} durationMs={duration} seek={seek} />
              {parts.every((_, i) => valid(i)) && (
                <SegmentPreview video={video} duration={duration} seekTo={seek}
                  marks={parts.slice(0, -1).map(p => ({ timeMs: times[p.end], note: "" }))} />
              )}
            </>
          )}
        </div>
        <section className={panel}>
          <h3 className="font-medium">核对分段 · 出帧不计入片段</h3>
          {take.stale && <p role="status">分镜内容已变化，请逐镜核对。</p>}
          {parts.map((p, i) => (
            <div key={i} className="flex min-w-0 flex-col gap-2">
              <div className="flex flex-wrap items-center gap-2 text-sm">
                <Button variant="ghost" disabled={!duration || !Number.isFinite(times[start(i)])}
                  onClick={() => seek(times[start(i)])}>帧 {start(i)}</Button>
                <span>至</span>
                <Input type="number" className="w-24" value={p.end || ""} aria-label={`片段 ${i + 1} 出帧`}
                  disabled={!edit || i === parts.length - 1} min={start(i) + 1} max={take.sourceFrames}
                  aria-invalid={!valid(i)} onChange={e => change(i, { end: Number(e.target.value) })} />
                {edit && (
                  <>
                    <Button variant="outline" disabled={!valid(i) || p.end - start(i) < 2 || parts.length >= 500}
                      onClick={() => {
                        const copy = parts.slice()
                        const frame = times.findLastIndex(ms => Math.round(ms) <= position)
                        const end = frame > start(i) && frame < p.end ? frame : Math.floor((p.end + start(i)) / 2)
                        copy.splice(i, 1, { ...p, end }, { ...p, shot: "" })
                        update(copy)
                      }}>拆分</Button>
                    {i < parts.length - 1 && <Button variant="ghost" onClick={() => update(parts.filter((_, j) => j !== i))}>并入下段</Button>}
                  </>
                )}
              </div>
              <Picker value={p.shot} change={shot => change(i, { shot })} options={options} label="选择镜头" disabled={!edit} />
              {p.shot === "exclude" && <Input aria-label="弃用原因" placeholder="弃用原因" value={p.reason}
                disabled={!edit} onChange={e => change(i, { reason: e.target.value })} />}
            </div>
          ))}
          {edit && <Button disabled={busy || !filled || parts.every(p => p.shot === "exclude")} onClick={save}>确认分段</Button>}
        </section>
      </section>
      {saved && (
        <section className="flex min-w-0 flex-col gap-3">
          <div className="flex flex-wrap gap-2">
            {maps.map(m => <Button key={m.id} variant={m.id === saved.id ? "secondary" : "ghost"}
              aria-pressed={m.id === saved.id} onClick={() => choose(m)}>分段第 {m.sequence} 版</Button>)}
          </div>
          <Repair key={saved.id} {...props} mapping={saved} take={take} view={view} openMap={choose} seekFrame={frame => seek(times[frame])} />
          <Mapped {...props} mapping={saved} seek={seek} times={times} />
        </section>
      )}
    </>
  )
}

function Mapped({ mapping, data, send, busy, edit, review, seek, times }: InboxProps & {
  mapping: Mapping; seek: (ms: number) => void; times: number[]
}) {
  const [policy, change] = useState("KEEP_CONTIGUOUS")
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <Picker value={policy} label="取声方式" change={change} options={[
        { label: "保留连续原声", value: "KEEP_CONTIGUOUS" }, { label: "使用补拍原声", value: "USE_RETAKE" },
        { label: "静音并独立配声", value: "SEPARATE_TRACK" },
      ]} />
      {data.scene.shots.map(({ shot }, i) => {
        const regions = mapping.body.cuts.regions.filter(r => r.shotIds.includes(shot.id))
        if (!regions.length) {
          return null
        }
        const parts = regions.map((region, j) => ({
          cutMap: choiceRef(mapping), regionId: mapping.body.regionIds[region.order - 1], partOrder: j + 1,
        }))
        const previous = data.selections.filter(s => s.body.shot.id === shot.id)
        const locked = previous.some(s => s.state === "LOCKED")
        const baseSelectionVersion = previous.length ? previous[0].sequence : 0
        return (
          <div key={shot.id} className="flex flex-wrap items-center gap-2 text-sm">
            <span>镜 {i + 1}</span>
            {regions.map(r => <Button key={r.order} variant="ghost" onClick={() => seek(times[r.inFrame])}>
              帧 {r.inFrame} – {r.outFrame}
            </Button>)}
            {edit && <Button variant="outline" disabled={busy || locked} onClick={() => send("/selections", {
              changes: [{ shot, baseSelectionVersion, parts, audioPolicy: policy }],
            }, review)}>{locked ? "已锁定" : "创建选片"}</Button>}
          </div>
        )
      })}
    </div>
  )
}
