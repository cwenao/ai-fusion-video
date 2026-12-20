import { useEffect, useRef, useState, type RefObject } from "react"
import { Button } from "@/components/ui/button"
import type { Mark } from "@/lib/editor/types"

interface Props {
  video: RefObject<HTMLVideoElement | null>
  duration: number
  marks: Mark[]
  seekTo: (time: number) => void
}

export function SegmentPreview({ video, duration, marks, seekTo }: Props) {
  const [playing, select] = useState<number>()
  const [error, setError] = useState("")
  const animation = useRef(0)
  const boundaries = [0, ...marks.map(mark => mark.timeMs).filter(ms => ms > 0), duration]

  useEffect(() => {
    const element = video.current!
    function stopped() {
      cancelAnimationFrame(animation.current)
      animation.current = 0
      select(undefined)
    }
    element.addEventListener("pause", stopped)
    return () => {
      element.removeEventListener("pause", stopped)
      cancelAnimationFrame(animation.current)
      if (animation.current) {
        element.pause()
      }
    }
  }, [video])

  async function preview(start: number, end: number) {
    const element = video.current!
    if (playing === start) {
      element.pause()
      return
    }
    setError("")
    cancelAnimationFrame(animation.current)
    seekTo(start)
    select(start)
    function monitor() {
      const at = element.currentTime * 1000
      if (at >= end || at < start - 1) {
        element.pause()
        return
      }
      animation.current = requestAnimationFrame(monitor)
    }
    try {
      await element.play()
      if (video.current === element && !element.paused) {
        animation.current = requestAnimationFrame(monitor)
      }
    } catch (cause) {
      if (!(cause instanceof DOMException && cause.name === "AbortError")) {
        setError("片段无法播放，请检查原片")
      }
      select(undefined)
    }
  }

  return (
    <section className="flex min-w-0 flex-col gap-2">
      <h4 className="text-sm font-medium">候选区间 · {boundaries.length - 1}</h4>
      <div className="flex flex-wrap gap-2 p-1">
        {boundaries.slice(1).map((end, i) => {
          const start = boundaries[i]
          return (
            <Button key={start} variant={playing === start ? "secondary" : "outline"}
              aria-pressed={playing === start} onClick={() => preview(start, end)}>
              {playing === start ? "暂停" : "试播"} {(start / 1000).toFixed(3)} – {(end / 1000).toFixed(3)} 秒
            </Button>
          )
        })}
      </div>
      {error && <p className="text-sm text-destructive" role="alert">{error}</p>}
    </section>
  )
}
