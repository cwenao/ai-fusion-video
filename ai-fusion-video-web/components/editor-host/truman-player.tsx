"use client"

import { useEffect, useEffectEvent, useRef, useState } from "react"
import { ChevronLeft, ChevronRight, SkipBack, SkipForward } from "lucide-react"
import { Button } from "@/components/ui/button"
import { currentCue, type Timeline } from "@/lib/editor/program"

interface Props {
  timeline: Timeline
  seek: (time: number, running: boolean) => void
  capturing: boolean
}

export function ShotPlayer({ timeline, seek, capturing }: Props) {
  const { start, end, cues } = timeline
  const [playing, play] = useState(false)
  const [time, display] = useState(start)
  const current = useRef(start)

  function jump(value: number, running = false) {
    current.current = value
    display(value)
    play(running)
    seek(value, running)
  }

  const advance = useEffectEvent(jump)
  useEffect(() => {
    if (!playing || capturing) {
      return
    }
    const origin = performance.now() - current.current * 1000
    let last = -Infinity
    let timer: number
    function tick(now: number) {
      const value = (now - origin) / 1000
      if (value >= end) {
        advance(end)
        return
      }
      if (value >= current.current && now - last >= 1000 / 30) {
        last = now
        advance(value, true)
      }
      timer = requestAnimationFrame(tick)
    }
    timer = requestAnimationFrame(tick)
    return () => cancelAnimationFrame(timer)
  }, [playing, end, capturing])

  const cue = currentCue(timeline, time)
  const index = cues.indexOf(cue)
  const previous = cues[index - 1]
  const next = cues[index + 1]
  return (
    <fieldset aria-label="镜头播放" disabled={capturing} className="flex min-w-0 flex-col gap-2 p-1">
      <div className="flex min-w-0 items-center gap-2">
        <input type="range" min={0} max={1} step="any" value={(time - start) / (end - start)}
          aria-label="镜头段进度" aria-valuetext={time.toFixed(2) + " 秒"}
          className="h-9 min-w-16 flex-1 accent-primary focus-visible:ring-3 focus-visible:ring-ring/50"
          onChange={event => jump(start + (end - start) * event.target.valueAsNumber)} />
        <span className="text-xs text-muted-foreground tabular-nums">{time.toFixed(2)} / {end.toFixed(2)} 秒</span>
      </div>
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <Button variant="secondary" onClick={() => jump(time === end ? start : time, !playing)}>
          {playing ? "暂停" : time === end ? "重播" : "播放"}
        </Button>
        {cues.length > 1 && (
          <Button variant="ghost" size="icon" aria-label="上一段" title="上一段"
            disabled={!previous} onClick={() => jump(previous.start)}><SkipBack /></Button>
        )}
        <Button variant="ghost" size="icon" aria-label="上一帧" title="后退 1/24 秒"
          disabled={time === start} onClick={() => jump(Math.max(start, time - 1 / 24))}><ChevronLeft /></Button>
        <Button variant="ghost" size="icon" aria-label="下一帧" title="前进 1/24 秒"
          disabled={time === end} onClick={() => jump(Math.min(end, time + 1 / 24))}><ChevronRight /></Button>
        {cues.length > 1 && (
          <Button variant="ghost" size="icon" aria-label="下一段" title="下一段"
            disabled={!next} onClick={() => jump(next.start)}><SkipForward /></Button>
        )}
        <span className="min-w-0 wrap-anywhere text-sm text-muted-foreground">
          {cues.length > 1 && `${index + 1}/${cues.length} · `}{cue.label}
        </span>
      </div>
      {cue.note && <p className="wrap-anywhere text-sm">{cue.note}</p>}
    </fieldset>
  )
}
