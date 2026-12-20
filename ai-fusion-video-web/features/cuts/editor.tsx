"use client"

import { useCallback, useMemo, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { ManagedVideo } from "@/components/media/managed-video"
import { hasLink } from "@/lib/editor/draft-memory"
import type { CutDraft } from "@/lib/editor/types"
import { Textarea } from "@/components/ui/textarea"
import { SegmentPreview } from "./segment-preview"
import { frameTimes, FrameStrip } from "./frame-strip"
import { Analysis, type AnalysisPort, type Index } from "./analysis"

interface Props {
  source: string
  port: AnalysisPort
  draft: CutDraft
  editable: boolean
  timeMs: number
  remember: (time: number) => void
  change: (draft: CutDraft) => void
}

export default function CutEditor({ source, port, draft, editable, timeMs, remember, change }: Props) {
  const video = useRef<HTMLVideoElement>(null)
  const [duration, setDuration] = useState(0)
  const ready = duration > 0
  const [result, setResult] = useState<{ index: Index; port: AnalysisPort }>()
  const index = result?.port === port ? result.index : undefined
  const select = useCallback((index: Index) => setResult({ index, port }), [port])
  const [error, setError] = useState("")
  const times = useMemo(() => index && frameTimes(index), [index])

  const add = (ms: number) => {
    if (draft.marks.length >= 500) {
      setError("最多可添加 500 条标记，请先移除不需要的标记")
      return
    }
    if (draft.marks.some(mark => mark.timeMs === ms) || ms >= video.current!.duration * 1000) {
      setError("请选择片内未标记的位置")
      return
    }
    setError("")
    const marks = [...draft.marks, { timeMs: ms, note: "" }].sort((a, b) => a.timeMs - b.timeMs)
    change({ ...draft, marks })
  }

  const seekTo = (ms: number) => {
    video.current!.currentTime = ms / 1000
    remember(ms)
  }

  const seek = (ms: number) => {
    video.current!.pause()
    seekTo(ms)
  }

  return (
    <div className="grid min-w-0 gap-4 lg:grid-cols-[2fr_1fr]">
      <div className="flex min-w-0 flex-col gap-3">
        <ManagedVideo ref={video} src={source} controls
          className="aspect-video w-full rounded-xl bg-muted object-contain"
          onLoadedMetadata={event => {
            event.currentTarget.currentTime = timeMs / 1000
            setDuration(event.currentTarget.duration * 1000)
          }}
          onTimeUpdate={event => {
            // 播放位置保留亚毫秒精度，取整可能跨过帧边界。
            remember(event.currentTarget.currentTime * 1000)
          }} />
        <div className="flex flex-wrap items-center gap-2">
          {editable && <Button variant="outline" disabled={!ready}
            onClick={() => add(Math.round(video.current!.currentTime * 1000))}>标记此处</Button>}
          <Analysis port={port} editable={editable} select={select} />
        </div>
        {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
        {ready && draft.marks.length > 0 && (
          <SegmentPreview video={video} marks={draft.marks} duration={duration} seekTo={seekTo} />
        )}
        {index && times && ready && (
          <div className="flex flex-col gap-2">
            <FrameStrip index={index} times={times} timeMs={timeMs} durationMs={duration} seek={seek} />
            <h4 className="text-sm font-medium">建议切点 · {index.cutFrames.length}</h4>
            <span className="text-xs text-muted-foreground">
              {index.pts.length} 帧 · 时基 {index.timeBase} ·
              {index.audioSampleRates.length ? index.audioSampleRates.join(" / ") + " Hz" : " 无音轨"}
            </span>
            {index.cutFrames.map(frame => (
              <div className="flex items-center gap-2" key={frame}>
                <Button variant="ghost" disabled={!ready} onClick={() => seek(times[frame])}>帧 {frame} · {(times[frame] / 1000).toFixed(3)} 秒</Button>
                {editable && <Button variant="outline" onClick={() => add(Math.round(times[frame]))}
                  disabled={!ready || draft.marks.some(m => m.timeMs === Math.round(times[frame]))}>加入标记</Button>}
              </div>
            ))}
          </div>
        )}
      </div>
      <div className="flex min-w-0 flex-col gap-2 p-1">
        <h4 className="text-sm font-medium">人工标记 · {draft.marks.length}</h4>
        {!draft.marks.length && <p className="text-sm text-muted-foreground">暂无标记</p>}
        {draft.marks.map(({ timeMs, note }, index) => (
          <div key={timeMs} className="flex flex-col gap-2 border-b border-border/20 py-2">
            <div className="flex gap-2">
              <Button variant="ghost" disabled={!ready} onClick={() => seek(timeMs)}>
                {(timeMs / 1000).toFixed(3)} 秒
              </Button>
              {editable && <Button variant="destructive-ghost" className="ml-auto" onClick={() =>
                change({ ...draft, marks: draft.marks.filter(m => m.timeMs !== timeMs) })}>移除</Button>}
            </div>
            <Textarea aria-label={`标记 ${index + 1} 备注`} aria-invalid={hasLink(note)} readOnly={!editable} maxLength={500}
              value={note} placeholder="添加返修意见" onChange={event =>
                change({ ...draft, marks: draft.marks.map(m => m.timeMs === timeMs ? { ...m, note: event.target.value } : m) })} />
          </div>
        ))}
      </div>
    </div>
  )
}
