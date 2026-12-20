"use client"

import { useEffect, useEffectEvent, useMemo, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { attachFrame } from "@/lib/editor/frame"
import { beatNames, cameraNames, compareDialogue, type Coverage, type DialogueCamera } from "@/lib/editor/dialogue"
import type { Previs } from "@/lib/editor/types"

function CastStage({ camera, bundle, count }: { camera: DialogueCamera; bundle: string; count: number }) {
  const root = useRef<HTMLDivElement>(null)
  const channel = useRef<ReturnType<typeof attachFrame> | null>(null)
  const [failed, fail] = useState(false)
  const [attempt, reload] = useState(0)
  const initial = useEffectEvent(() => camera)
  useEffect(() => {
    const error = () => fail(true)
    try {
      const frame = attachFrame(root.current!, bundle, "dialogue", { x: 0, z: 0, yaw: 0 },
        false, error, error, undefined, { camera: initial(), count })
      channel.current = frame
      return () => {
        channel.current = null
        frame.dispose()
      }
    } catch {
      const timer = window.setTimeout(error, 0)
      return () => clearTimeout(timer)
    }
  }, [attempt, bundle, count])
  useEffect(() => {
    channel.current?.updateDialogue(camera)
  }, [camera])
  return (
    <div className="relative aspect-video overflow-hidden rounded-xl bg-muted">
      <div ref={root} className="size-full" />
      {failed && <div className="absolute inset-0 flex flex-col items-center justify-center gap-2 p-4">
        <p role="alert">对白预览连接中断，请检查预演服务或浏览器的三维加速</p>
        <Button variant="outline" onClick={() => {
          fail(false)
          reload(value => value + 1)
        }}>重载视图</Button>
      </div>}
    </div>
  )
}

type Props = {
  draft: Previs
  plan: Coverage
  initialMs: number
  bundle: string
  update?: (value: Coverage) => void
  back: (id: string) => void
}

export function DialoguePlayer({ draft, plan, bundle, update, back, initialMs }: Props) {
  const { cuts, originals, sourceMs, durationMs, deltaMs } = useMemo(() => compareDialogue(draft, plan), [draft, plan])
  const names = cameraNames(plan.names)
  const [time, seek] = useState(initialMs)
  const [playing, play] = useState(false)
  const index = time === durationMs ? cuts.length - 1 : cuts.findIndex(cut => cut.endMs > time)
  const selected = cuts[index]
  const current = useEffectEvent(() => time)
  useEffect(() => {
    if (!playing) {
      return
    }
    const start = performance.now() - current()
    let previous = -Infinity
    let handle: number
    function step(now: number) {
      const next = Math.max(0, Math.round(now - start))
      if (next >= durationMs) {
        seek(durationMs)
        play(false)
      } else {
        // 时间显示按 10 Hz 更新。短镜头在切点立即切换，不等待下一次显示刷新。
        if (next - previous >= 100 || cuts.some(cut => cut.startMs > previous && cut.startMs <= next)) {
          seek(next)
          previous = next
        }
        handle = requestAnimationFrame(step)
      }
    }
    handle = requestAnimationFrame(step)
    return () => cancelAnimationFrame(handle)
  }, [playing, durationMs, cuts])
  function jump(ms: number) {
    play(false)
    seek(ms)
  }
  const unmatched = originals.filter(source => !source.candidates.length)
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <h3 className="font-medium">
        {plan.mode === "locked" ? "锁时方案" : "自由候选"} · {cuts.length} 镜 · {durationMs / 1000} 秒
      </h3>
      <p className="text-sm text-muted-foreground">
        原分镜 {originals.length} 镜 · {sourceMs / 1000} 秒 · {deltaMs ? (deltaMs > 0 ? "增加 " : "缩短 ") + Math.abs(deltaMs) / 1000 + " 秒" : "总时长不变"}
      </p>
      <CastStage camera={selected.camera} bundle={bundle} count={plan.names.length} />
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="secondary" onClick={() => {
          if (time === durationMs) {
            seek(0)
          }
          play(!playing)
        }}>{playing ? "暂停" : "连播"}</Button>
        <Button variant="outline" disabled={!index} onClick={() => jump(cuts[index - 1].startMs)}>上一段</Button>
        <Button variant="outline" disabled={index === cuts.length - 1} onClick={() => jump(cuts[index + 1].startMs)}>下一段</Button>
        <span className="text-sm tabular-nums">{(time / 1000).toFixed(2)} / {durationMs / 1000} 秒</span>
      </div>
      <p className="wrap-anywhere text-sm">第 {index + 1} 段 · {names[selected.camera]} · {beatNames[selected.kind]}</p>
      <p className="whitespace-pre-wrap wrap-anywhere text-sm">{selected.text || "—"}</p>
      {update && <div className="flex flex-wrap items-center gap-2">
        {names.map((name, i) => (
          <Button key={i} className="min-w-0 max-w-full" title={name}
            variant={selected.camera === i ? "secondary" : "outline"} disabled={playing}
            aria-pressed={selected.camera === i} onClick={() => {
              if (selected.camera !== i) {
                update({
                  ...plan, cuts: plan.cuts.map((cut, n) => n === index ? { ...cut, camera: i as DialogueCamera } : cut),
                })
              }
            }}><span className="truncate">{name}</span></Button>
        ))}
      </div>}
      <h4 className="font-medium">原镜对照</h4>
      {plan.mode === "free" && <p className="text-sm text-muted-foreground">
        按时间重叠标出拆分与合并。候选仅供对照，送审前请按原镜锁时或移除方案。
      </p>}
      {cuts.map((cut, i) => (
        <div key={cut.id} className="flex min-w-0 flex-col gap-2 border-t border-border/20 py-2">
          <div className="flex flex-wrap items-center gap-2">
            <Button variant={index === i ? "secondary" : "ghost"} onClick={() => jump(cut.startMs)}
              aria-pressed={index === i} title={cut.id}>第 {i + 1} 段</Button>
            <span className="text-sm tabular-nums">{cut.startMs / 1000} – {cut.endMs / 1000} 秒</span>
            <span className="wrap-anywhere text-sm">{names[cut.camera]} · {beatNames[cut.kind]}</span>
          </div>
          {cut.window !== undefined && <p className="wrap-anywhere text-sm">取自镜 {cut.window + 1} · {cut.text}</p>}
          <div className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
            {!cut.sources.length && <span>未匹配原镜</span>}
            {cut.sources.length > 1 && <span>合并</span>}
            {cut.sources.map(source => (
              <Button key={source.shot.id} variant="outline" title={"打开原镜 " + source.shot.id}
                onClick={() => back(source.shot.id)}>
                原镜 {source.index + 1}{source.candidates.length > 1 && " · 拆分"}
              </Button>
            ))}
            {cut.endMs > sourceMs && cut.startMs < sourceMs && <span>超出原场 {(cut.endMs - sourceMs) / 1000} 秒</span>}
          </div>
        </div>
      ))}
      {unmatched.length > 0 && <div className="flex flex-wrap items-center gap-2">
        <span className="text-sm">未覆盖原镜</span>
        {unmatched.map(source => (
          <Button key={source.shot.id} variant="outline" onClick={() => back(source.shot.id)}>原镜 {source.index + 1}</Button>
        ))}
      </div>}
    </div>
  )
}
