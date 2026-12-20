"use client"

import { useState, type ReactNode } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { TrackSummary } from "./audio-tracks"
import { motionTitle } from "./video-model"
import { stateName, type Decision, type Desk, type Props, type Ref } from "./types"

type Timeline = Desk["timelines"][number]
type Author = { name: (id: string) => string }
type SummaryProps = Author & Pick<Props, "media"> & { row: Timeline }

export function EarlierRecords<T extends { sequence: number }>({ api, episode, kind, rows, render }: {
  api: Props["api"]
  episode: Ref
  kind: "TIMELINE" | "EXPORT"
  rows: T[]
  render: (row: T) => ReactNode
}) {
  const [earlier, set] = useState<T[]>([])
  const [more, next] = useState(true)
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const list = rows.concat(earlier)
  const last = list.at(-1)
  async function load(before: number) {
    wait(true)
    fail("")
    try {
      const params = new URLSearchParams({ version: String(episode.version), kind, before: String(before) })
      const page = await api.get<{ items: T[]; hasMore: boolean }>(`/production/episodes/${episode.id}/history?${params}`)
      set([...earlier, ...page.items])
      next(page.hasMore)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  return (
    <>
      {list.map(render)}
      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
      {more && last && last.sequence > 1 && (
        <Button className="self-start" variant="ghost" disabled={busy} onClick={() => load(last.sequence)}>
          {busy ? "正在读取" : kind === "TIMELINE" ? "更早清单" : "更早导出"}
        </Button>
      )}
    </>
  )
}

export function DecisionNote({ decision, name }: Author & { decision?: Decision }) {
  if (!decision) {
    return null
  }
  const action = { APPROVE: "签署", RETURN: "退回", ACCEPT: "签收" }[decision.decision]
  return (
    <div className="flex min-w-0 flex-col gap-1 text-sm wrap-anywhere">
      <p className="text-muted-foreground">{name(decision.actorId)} · {action} · {new Date(decision.at).toLocaleString()}</p>
      <p className="whitespace-pre-wrap">{decision.reason}</p>
    </div>
  )
}

export function ManifestSummary({ row, media, name }: SummaryProps) {
  return (
    <>
      <details className="min-w-0 text-sm">
        <summary className="cursor-pointer">播放顺序 · {row.body.input.videoSequence.length} 个片段</summary>
        {row.body.input.videoSequence.map(clip => (
          <p className="wrap-anywhere" key={clip.regionId}>
            {clip.order} · 选片 {clip.selection.id} · 第 {clip.partOrder} 段 · 区间 {clip.regionId}
            {clip.speed && (clip.speed === "HALF" ? " · 半速" : " · 二倍速")}
          </p>
        ))}
      </details>
      <div className="flex flex-wrap gap-2">
        {row.body.spans.map((span, i) => (
          <span key={i} className="rounded-lg bg-muted px-3 py-2 text-sm" title={span.source.sha256}>
            {span.speed && (span.speed === "HALF" ? "半速 · " : "二倍速 · ")}
            {i + 1} · {span.still ? `静帧 · ${span.still.frames} 帧 · ${motionTitle(span.still)}` :
              `帧 ${span.start} – ${span.end} · ${span.keepAudio ? "原声" : "静音"}`}
          </span>
        ))}
      </div>
      {row.body.fades?.map(fade => (
        <p className="text-sm" key={fade.cutFrame}>第 {fade.cutFrame} 帧后淡黑转场 · 前后各 {fade.frames} 帧</p>
      ))}
      {row.body.captions && (
        <p className="text-sm">字幕 {row.body.captions.count} 句 · 结束于 {row.body.captions.lastMs} 毫秒
          {row.body.input.subtitleSync?.map(point => (
            <span key={point.sourceMs}> · {point.sourceMs} → {point.targetMs} 毫秒</span>
          ))}
        </p>
      )}
      <TrackSummary input={row.body.input} media={media} />
      <p className="break-all font-mono text-xs text-muted-foreground">清单摘要 {row.digest}</p>
      <DecisionNote decision={row.decision} name={name} />
    </>
  )
}

export function CompareTimeline({ row, latest, media, name }: SummaryProps & { latest: Timeline }) {
  const old = row.body.approvals
  const current = latest.body.approvals
  const differences = Array.from({ length: Math.max(old.length, current.length) }, (_, i) => i)
    .filter(i => old[i]?.id !== current[i]?.id || old[i]?.version !== current[i]?.version)
  const order = row.body.input.videoSequence
  const currentOrder = latest.body.input.videoSequence
  const speeds = new Map(currentOrder.map(item => [item.regionId, item.speed]))
  const changedSpeed = order.some(clip => speeds.has(clip.regionId) && speeds.get(clip.regionId) !== clip.speed)
  const moved = order.length !== currentOrder.length || order.some((clip, i) => clip.regionId !== currentOrder[i].regionId)
  return (
    <details className="min-w-0 text-sm">
      <summary className="cursor-pointer rounded-lg py-2 focus-visible:ring-2 focus-visible:ring-ring">
        第 {row.sequence} 版 · {stateName(row.state)} · 与最新版相比，{differences.length} 处选片不同{moved && " · 片段或顺序有变化"}
        {changedSpeed && " · 播放速度有变化"}
      </summary>
      <div className="flex min-w-0 flex-col gap-3 py-2">
        {!!differences.length && <p className="wrap-anywhere">镜头序号 {differences.map(i => i + 1).join("、")}</p>}
        <ManifestSummary row={row} media={media} name={name} />
      </div>
    </details>
  )
}
