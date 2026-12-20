"use client"

import { useEffect, useMemo, useRef, useState } from "react"
import { ManagedVideo } from "@/components/media/managed-video"
import { Button } from "@/components/ui/button"
import { frameTimes, FrameStrip } from "@/features/cuts/frame-strip"
import type { Index } from "@/features/cuts/analysis"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { FrameOrigin } from "./previs-reference"
import { sourceName, type FrameAnchor, type Props, type Region, type Source } from "./types"

type Playback = { region: Region; media: { source: Source; index: Index } }
type PartProps = Pick<Props, "api"> & {
  selection: string
  order: number
  issue?: number
  mark?: (anchor: FrameAnchor) => void
}

export function ReviewPart(props: PartProps) {
  const { selection, order, issue } = props
  const [opened, toggle] = useState(false)
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <div>
        <Button variant="outline" aria-expanded={opened} onClick={() => toggle(!opened)}>
          {opened ? "收起片段" : issue === undefined ? "查看片段" : "定位问题帧"} {issue ?? order}
        </Button>
      </div>
      {opened && <SourcePlayer key={selection + "/" + order} {...props} />}
    </div>
  )
}

function SourcePlayer({ api, selection, order, issue, mark }: PartProps) {
  const video = useRef<HTMLVideoElement>(null)
  const [playback, load] = useState<Playback>()
  const [error, fail] = useState("")
  const [duration, measure] = useState(0)
  const [time, move] = useState(0)
  const [trace, inspect] = useState(issue)
  const index = playback?.media.index
  const times = useMemo(() => index && frameTimes(index), [index])
  useEffect(() => {
    let live = true
    api.get<Playback>(`/selections/${selection}/parts/${order}`).then(result => {
      if (live) {
        load(result)
      }
    }).catch(cause => {
      if (live) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      live = false
    }
  }, [api, order, selection])
  if (error) {
    return <p role="alert">{error}，请重新打开片段</p>
  }
  if (!playback || !index || !times) {
    return <p role="status">正在读取片段</p>
  }
  const { inFrame, outFrame } = playback.region
  const frame = times.findLastIndex(value => Math.round(value) <= time)
  const inside = frame >= inFrame && frame < outFrame
  function locate(found: (value: number) => void) {
    // 播放中的 timeupdate 有延迟，按点击时的媒体时钟和原片 PTS 定位。
    const player = video.current!
    player.pause()
    const micros = Math.round(player.currentTime * 1_000_000)
    const actual = times!.findLastIndex(ms => Math.floor(ms * 1000) <= micros)
    if (actual < inFrame || actual >= outFrame) {
      move(Math.round(micros / 1000))
      return
    }
    seek(times![actual])
    found(actual)
  }
  function seek(ms: number) {
    video.current!.pause()
    video.current!.currentTime = ms / 1000
    move(Math.round(ms))
  }
  return (
    <div className="flex min-w-0 max-w-xl flex-col gap-3 text-sm">
      <span>片段 {order} · 原片帧 {inFrame} – {outFrame}（不含）</span>
      <ManagedVideo ref={video} controls className="aspect-video w-full rounded-xl bg-muted"
        src={sourceName(playback.media.source)} onLoadedMetadata={event => {
          measure(event.currentTarget.duration * 1000)
          if (!duration) {
            seek(times[issue ?? inFrame])
          }
        }} onTimeUpdate={event => {
          const player = event.currentTarget
          const ms = player.currentTime * 1000
          if (!player.paused && outFrame < times.length && ms >= times[outFrame]) {
            seek(times[outFrame - 1])
          } else {
            move(Math.round(ms))
          }
        }} />
      {duration > 0 && (
        <>
          <FrameStrip index={index} times={times} timeMs={time} durationMs={duration} seek={seek} />
          <div className="flex flex-wrap items-center gap-2">
            <Button variant="ghost" onClick={() => seek(times[inFrame])}>回到入帧</Button>
            {issue !== undefined && (
              <Button variant="outline" onClick={() => {
                seek(times[issue])
                inspect(issue)
              }}>回到问题帧 {issue}</Button>
            )}
            <Button variant="outline" disabled={!inside} onClick={() => locate(inspect)}>核对本帧预演</Button>
            {mark && (
              <Button variant="secondary" disabled={!inside} onClick={() => {
                locate(actual => mark({ partOrder: order, frame: actual }))
              }}>标为问题帧</Button>
            )}
            {!inside && <span>已超出选片区间</span>}
          </div>
        </>
      )}
      {trace !== undefined && <FrameOrigin key={trace} api={api} selection={selection} order={order} frame={trace} />}
    </div>
  )
}
