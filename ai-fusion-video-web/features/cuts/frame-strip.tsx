import { peakIndex } from "./peak-index"
import { useMemo, useState } from "react"
import { Button } from "@/components/ui/button"
import type { Index } from "./analysis"

export function frameTimes(index: Index) {
  const [num, den] = index.timeBase.split("/").map(Number)
  const first = BigInt(index.pts[0])
  return index.pts.map(stamp => index.videoStartMs + Number(BigInt(stamp) - first) * num * 1000 / den)
}

function currentFrame(times: number[], timeMs: number) {
  let start = 0
  let end = times.length
  while (start < end) {
    const middle = Math.floor((start + end) / 2)
    if (times[middle] <= timeMs) {
      start = middle + 1
    } else {
      end = middle
    }
  }
  return start - 1
}

function waveform(peaks: number[]) {
  return peaks.map((peak, x) => {
    const height = 30 * Math.sqrt(peak / 32768)
    return "M" + x + " " + (32 - height) + "v" + (height * 2)
  }).join("")
}

interface Props {
  index: Index
  times: number[]
  timeMs: number
  durationMs: number
  seek: (ms: number) => void
}

export function FrameStrip({ index, times, timeMs, durationMs, seek }: Props) {
  const frame = currentFrame(times, timeMs)
  const [windowMs, zoom] = useState(0)
  const read = useMemo(() => peakIndex(index.peaks20ms), [index.peaks20ms])
  const length = windowMs ? Math.min(durationMs, windowMs) : durationMs
  const step = length / 2
  const start = Math.max(0, Math.min(durationMs - length, Math.floor(timeMs / step) * step - step / 2))
  const path = useMemo(() => waveform(read(start, length, 640)), [read, start, length])
  const x = (ms: number) => (ms - start) * 640 / length
  return (
    <div className="flex min-w-0 flex-col gap-2">
      {index.peaks20ms.length > 0 && (
        <>
          <div className="flex flex-wrap items-center gap-2">
            {[0, 60000, 10000, 2000].filter(ms => ms < durationMs).map(ms => (
              <Button key={ms} variant={ms === windowMs ? "secondary" : "ghost"}
                aria-pressed={ms === windowMs} onClick={() => zoom(ms)}>{ms ? ms / 1000 + " 秒" : "全轨"}</Button>
            ))}
            <span className="text-xs tabular-nums">{(start / 1000).toFixed(2)} – {((start + length) / 1000).toFixed(2)} 秒</span>
          </div>
          <svg role="img" aria-label="第一音轨波形与建议切点" className="h-16 w-full cursor-crosshair rounded-lg bg-muted"
            onPointerDown={event => {
              const box = event.currentTarget.getBoundingClientRect()
              const ms = start + (event.clientX - box.left) / box.width * length
              seek(times[Math.max(0, currentFrame(times, ms))])
            }}
            viewBox="0 0 640 64" preserveAspectRatio="none">
            <path d="M0 32H640" className="stroke-border" />
            <path d={path} className="stroke-muted-foreground" />
            {index.cutFrames.filter(i => times[i] >= start && times[i] < start + length).map(i => (
              <path key={i} d={`M${x(times[i])} 0v64`} strokeDasharray="3 3" className="stroke-foreground" />
            ))}
            <path d={`M${x(timeMs)} 0v64`} strokeWidth="2" className="stroke-primary" />
          </svg>
        </>
      )}
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" disabled={frame <= 0} onClick={() => seek(times[frame - 1])}>上一帧</Button>
        <Button variant="outline" disabled={frame === times.length - 1} onClick={() => seek(times[frame + 1])}>下一帧</Button>
        <span className="text-xs tabular-nums">{frame < 0 ? "画面尚未开始" : `帧 ${frame} · PTS ${index.pts[frame]}`}</span>
      </div>
    </div>
  )
}
