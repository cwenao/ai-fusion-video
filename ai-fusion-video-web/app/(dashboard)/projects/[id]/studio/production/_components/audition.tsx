"use client"

import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { mixPreview, type Prepared } from "./mix-preview"
import type { Props } from "./types"

export function Audition({ tracks, api, busy }: Pick<Props, "api" | "busy"> & { tracks: Prepared[] }) {
  const request = useRef<AbortController | null>(null)
  const player = useRef<AudioContext | null>(null)
  const [mix, show] = useState<{ duration: number; peaks: number[] }>()
  const [loading, wait] = useState(false)
  const [playing, play] = useState(false)
  const [error, fail] = useState("")
  useEffect(() => () => {
    request.current?.abort()
    void player.current?.close()
    player.current = null
  }, [])

  function stop() {
    void player.current?.close()
    player.current = null
    play(false)
  }
  async function start() {
    const controller = new AbortController()
    request.current = controller
    fail("")
    wait(true)
    try {
      const ctx = new AudioContext()
      player.current = ctx
      await ctx.resume()
      const next = await mixPreview(api, tracks, controller.signal)
      controller.signal.throwIfAborted()
      show({ duration: next.audio.duration, peaks: next.peaks })
      const source = ctx.createBufferSource()
      source.buffer = next.audio
      source.connect(ctx.destination)
      source.onended = () => {
        if (player.current === ctx) {
          stop()
        }
      }
      source.start()
      play(true)
    } catch (cause) {
      if (!controller.signal.aborted) {
        stop()
        fail(cause instanceof DOMException ? "音频解码失败，请检查素材格式和浏览器播放权限" : getApiErrorMessage(cause))
      }
    } finally {
      wait(false)
    }
  }

  return (
    <div className="flex min-w-0 flex-col gap-2 text-sm">
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" disabled={loading || busy && !playing} onClick={playing ? stop : start}>
          {loading ? "正在混音" : playing ? "停止试听" : "试听独立音轨"}
        </Button>
        <span className="text-muted-foreground">按采样位置混音，不含视频原声</span>
        {loading && <Button variant="ghost" onClick={() => {
          request.current?.abort()
          stop()
        }}>取消</Button>}
      </div>
      {mix && (
        <>
          <svg className="h-20 w-full text-primary" viewBox="0 0 600 80" preserveAspectRatio="none"
            role="img" aria-label="独立音轨混音波形">
            <path stroke="currentColor" d={mix.peaks.map((peak, index) => {
              const h = Math.min(peak, 1) * 39
              return "M" + index + " " + (40 - h) + "V" + (40 + h)
            }).join("")} />
          </svg>
          <p>混音时长 {mix.duration.toFixed(3)} 秒
            {mix.peaks.some(peak => peak > 1) && <span className="text-destructive"> · 部分音量过高，请降低增益</span>}
          </p>
        </>
      )}
      {error && <p role="alert" className="text-destructive">{error}</p>}
    </div>
  )
}
