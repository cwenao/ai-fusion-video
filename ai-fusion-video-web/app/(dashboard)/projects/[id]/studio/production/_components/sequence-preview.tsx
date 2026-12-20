"use client"

import { useEffect, useEffectEvent, useLayoutEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { useMediaUrl } from "@/hooks/use-media-url"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { mixPreview, type Prepared } from "./mix-preview"
import { frameAt, playback, type Preview } from "./preview-model"
import { clock } from "./subtitle-track"
import { sourceName, type Props } from "./types"
import { cameraStyle } from "./video-model"

type Screening = { plan: ReturnType<typeof playback>; mix?: AudioBuffer }
type Request = Pick<Props, "api"> & { input: object; tracks: Prepared[] }

export function SequencePreview(props: Request) {
  // 父级以整份待冻结输入作为 key。切换素材、顺序、工序版本或声音参数都会卸载播放器。
  const [request] = useState(props)
  const [screen, show] = useState<Screening>()
  const [error, fail] = useState("")
  useEffect(() => {
    const controller = new AbortController()
    const { api, input, tracks } = request
    const { signal } = controller
    async function prepare() {
      const result = await api.post<Preview>("/production/timeline-preview", input)
      signal.throwIfAborted()
      const mix = tracks.length ? await mixPreview(api, tracks, signal) : undefined
      signal.throwIfAborted()
      show({ plan: playback(result), mix: mix?.audio })
    }
    void prepare().catch(cause => {
      if (!signal.aborted) {
        fail(cause instanceof DOMException ? "音轨解码失败，请核对音频格式" : getApiErrorMessage(cause))
      }
    })
    return () => controller.abort()
  }, [request])

  if (error) {
    return <p role="alert" className="text-sm text-destructive">{error}</p>
  }
  return screen ? <Player {...screen} /> : <p role="status">正在核对选片与音轨…</p>
}

function Player({ plan, mix }: Screening) {
  const [sample, position] = useState(0)
  const [playing, play] = useState(false)
  const [error, fail] = useState("")
  const [seek, jump] = useState(0)
  const { part, local, frame, opacity, text } = frameAt(plan, sample)
  const { span, speed } = part
  const { still } = span
  const primary = useMediaUrl(sourceName(span.source), "playback")
  const overlay = useMediaUrl(still?.overlay && sourceName(still.overlay), "playback")
  const video = useRef<HTMLVideoElement>(null)
  const background = useRef<HTMLImageElement>(null)
  const foreground = useRef<HTMLImageElement>(null)
  const audio = useRef<AudioContext | null>(null)
  const ready = !primary.error && !overlay.error && !!primary.url && (!still?.overlay || !!overlay.url)
  const cursor = useEffectEvent(() => sample)
  const advance = useEffectEvent((at: number) => {
    if (at >= plan.length) {
      position(plan.length - 1)
      play(false)
    } else {
      position(at)
    }
  })
  const stop = useEffectEvent((message: string) => {
    fail(message)
    play(false)
  })

  useEffect(() => {
    function visibility() {
      if (document.hidden) {
        play(false)
      }
    }
    document.addEventListener("visibilitychange", visibility)
    return () => {
      document.removeEventListener("visibilitychange", visibility)
      void audio.current?.close()
      audio.current = null
    }
  }, [])

  useLayoutEffect(() => {
    if (!ready) {
      return
    }
    const element = video.current
    const context = audio.current
    const start = cursor()
    let disposed = false
    let animation = 0
    let source: AudioBufferSourceNode | undefined
    let origin = 0
    function silence() {
      source?.stop()
      source?.disconnect()
      source = undefined
    }
    function sound(at: number) {
      silence()
      if (!context || !mix || at >= mix.length) {
        return
      }
      source = context.createBufferSource()
      source.buffer = mix
      source.connect(context.destination)
      source.start(0, at / 48000, Math.min(part.end, mix.length) / 48000 - at / 48000)
    }
    function time() {
      const elapsed = element ? (element.currentTime * 48000 - span.audioIn) / speed :
        start - part.start + (performance.now() - origin) * 48
      return Math.min(part.end, Math.max(start, part.start + Math.round(elapsed)))
    }
    function finish() {
      cancelAnimationFrame(animation)
      silence()
      element?.pause()
      advance(part.end)
    }
    function tick() {
      const next = time()
      if (next >= part.end) {
        finish()
        return
      }
      advance(next)
      animation = requestAnimationFrame(tick)
    }
    function run() {
      if (!playing || disposed) {
        return
      }
      cancelAnimationFrame(animation)
      origin = performance.now()
      const next = time()
      if (next < part.end) {
        sound(next)
      }
      tick()
    }
    function begin() {
      if (!element) {
        return
      }
      element.playbackRate = speed
      const offset = (start - part.start) * speed
      element.currentTime = (span.audioIn + Math.min(offset, span.audioOut - span.audioIn - 1)) / 48000
      if (playing) {
        void element.play().catch(() => {
          if (!disposed) {
            stop("视频无法播放，请检查播放权限后重试")
          }
        })
      }
    }
    function ended() {
      if (time() < part.end - 48000 / part.fps) {
        stop("视频提前结束，请核对选段和原片时长")
      } else {
        finish()
      }
    }
    if (element) {
      element.addEventListener("playing", run)
      element.addEventListener("waiting", silence)
      element.addEventListener("ended", ended)
      if (element.readyState > 0) {
        begin()
      } else {
        element.addEventListener("loadedmetadata", begin, { once: true })
      }
    } else {
      void Promise.all([background.current!.decode(), foreground.current?.decode()]).then(run, () => {
        if (!disposed) {
          stop("静帧读取失败，请核对图层素材")
        }
      })
    }
    return () => {
      disposed = true
      cancelAnimationFrame(animation)
      silence()
      element?.removeEventListener("loadedmetadata", begin)
      element?.removeEventListener("playing", run)
      element?.removeEventListener("waiting", silence)
      element?.removeEventListener("ended", ended)
      element?.pause()
    }
  }, [playing, ready, part, seek, primary.url, overlay.url, mix, speed, span])

  function move(value: number) {
    play(false)
    fail("")
    position(value)
    jump(n => n + 1)
  }
  function toggle() {
    if (!playing && mix) {
      const context = audio.current ?? new AudioContext()
      audio.current = context
      void context.resume().catch(() => {
        fail("请允许浏览器播放音频")
        play(false)
      })
    }
    if (!playing && sample === plan.length - 1) {
      move(0)
    }
    fail("")
    play(!playing)
  }

  const problem = primary.error || overlay.error || error
  return (
    <div className="flex min-w-0 flex-col gap-2 p-1 text-sm">
      <div className="relative aspect-video w-full max-w-2xl overflow-hidden rounded-xl bg-black">
        {ready && <div className="absolute inset-0" style={{ opacity }}>
          {still ? (
            <div className="absolute inset-0" style={cameraStyle(still, local)}>
              {/* eslint-disable-next-line @next/next/no-img-element */}
              <img ref={background} src={primary.url!} alt="静帧背景" className="absolute size-full object-contain" />
              {/* eslint-disable-next-line @next/next/no-img-element */}
              {overlay.url && <img ref={foreground} src={overlay.url} alt="前景" className="absolute size-full object-contain"
                style={{ opacity: still.opacity / 100 }} />}
            </div>
          ) : (
            <video ref={video} muted={!span.keepAudio} playsInline preload="auto" src={primary.url!}
              className="size-full object-contain" onError={() => {
                play(false)
                fail("原片播放失败，请核对格式或重新打开试播")
              }} />
          )}
        </div>}
        {text && <div className="absolute inset-x-3 bottom-3 text-center">
          <span className="whitespace-pre-wrap bg-black/70 px-2 text-white">{text}</span>
        </div>}
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" disabled={!ready && !playing} onClick={toggle}>{playing ? "暂停" : "播放"}</Button>
        <Button variant="ghost" onClick={() => move(part.start)}>回到段首</Button>
        <Button variant="ghost" disabled={!part.start}
          onClick={() => move(plan.parts[plan.parts.indexOf(part) - 1].start)}>上一段</Button>
        <Button variant="ghost" disabled={part.end === plan.length} onClick={() => move(part.end)}>下一段</Button>
        <span className="tabular-nums">{clock(Math.floor(sample / 48))} / {clock(Math.round(plan.length / 48))}</span>
      </div>
      <Input type="range" aria-label="时间线试播位置" min={0} max={plan.length - 1} step={1}
        value={sample} onChange={event => move(event.target.valueAsNumber)} />
      <p className="text-muted-foreground">第 {frame + 1} / {plan.frames} 帧 · {span.keepAudio ? "保留原声" : "无原声"}
        {mix && " · 已混入独立音轨"} · 试播摘要 {plan.digest.slice(0, 12)}</p>
      {problem && <p role="alert" className="text-destructive">{problem}</p>}
      {!problem && !ready && <p role="status">正在读取画面…</p>}
    </div>
  )
}
