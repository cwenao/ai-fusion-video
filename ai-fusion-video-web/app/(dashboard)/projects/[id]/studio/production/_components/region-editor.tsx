"use client"

import { useEffect, useRef, useState } from "react"
import { ManagedVideo } from "@/components/media/managed-video"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { frameTimes } from "@/features/cuts/frame-strip"
import { Tracking } from "./tracking"
import { sourceName, type Props as DeskProps, type Ref, type Region, type Take, type PositionKey, type PixelRepair } from "./types"

type Props = Pick<DeskProps, "api" | "manager" | "send"> & {
  cutMap: Ref; regionId: string
  region: Region; take: Take; start: number; end: number; disabled: boolean
  append: (patch: PixelRepair) => void
}

function interpolate(keys: PositionKey[], frame: number) {
  const left = keys.findLast(key => key.frame <= frame)!
  const right = keys.find(key => key.frame > frame)
  if (!right) {
    return { x: left.x, y: left.y }
  }
  const at = (a: number, b: number) =>
    2 * Math.round((a + (b - a) * (frame - left.frame) / (right.frame - left.frame)) / 2)
  return { x: at(left.x, right.x), y: at(left.y, right.y) }
}

function Positions({ start, end, region, disabled, append, w, h, seek, times, take, cutMap, api, manager, send, regionId }: Props & {
  w: number; h: number; times: number[]; seek: (n: number) => void
}) {
  const [mode, choose] = useState<PixelRepair["mode"]>("MOSAIC")
  const [reference, setReference] = useState("")
  const [keys, update] = useState<PositionKey[]>([{ frame: start, x: 0, y: 0 }])
  const [frame, move] = useState(start)
  const [width, scaleX] = useState(Math.min(w, 64))
  const [height, scaleY] = useState(Math.min(h, 64))
  const maxW = w - Math.max(...keys.map(row => row.x))
  const maxH = h - Math.max(...keys.map(row => row.y))
  const here = keys.some(key => key.frame === frame)
  const current = interpolate(keys, frame)
  const patch = mode === "PATCH"
  const ref = Number(reference)
  const valid = /^\d{1,8}$/.test(reference) && ref >= region.inFrame && ref < region.outFrame && (ref < start || ref >= end)
  const full = !here && keys.length === 32
  function setFrame(n: number) {
    move(n)
    seek(n)
  }
  function place(x: number, y: number) {
    setFrame(frame)
    const next = [...keys.filter(key => key.frame !== frame), { frame, x, y }]
    update(next.sort((a, b) => a.frame - b.frame))
  }
  const fields = [
    { name: "宽度", value: width, min: 4, max: maxW, change: scaleX },
    { name: "高度", value: height, min: 4, max: maxH, change: scaleY },
    { name: "左边距", value: current.x, min: 0, max: w - width, change: (n: number) => place(n, current.y) },
    { name: "上边距", value: current.y, min: 0, max: h - height, change: (n: number) => place(current.x, n) },
  ]
  return (
    <>
      <div className="absolute inset-x-0 top-0" style={{ aspectRatio: w + "/" + h }}
        aria-hidden="true" onPointerDown={event => {
        if (disabled || full || !event.isPrimary || event.button !== 0) {
          return
        }
        const bounds = event.currentTarget.getBoundingClientRect()
        const x = (event.clientX - bounds.left) * w / bounds.width - width / 2
        const y = (event.clientY - bounds.top) * h / bounds.height - height / 2
        place(Math.max(0, Math.min(w - width, 2 * Math.round(x / 2))),
          Math.max(0, Math.min(h - height, 2 * Math.round(y / 2))))
      }}>
        <span className="absolute border-2 border-dashed border-white bg-black/30" style={{
          left: 100 * current.x / w + "%", top: 100 * current.y / h + "%",
          width: 100 * width / w + "%", height: 100 * height / h + "%",
        }} />
      </div>
      <div className="flex min-w-0 flex-col gap-3">
        <div className="flex flex-wrap gap-2">
          <Button variant={patch ? "ghost" : "secondary"} aria-pressed={!patch} onClick={() => choose("MOSAIC")}>打码</Button>
          <Button variant={patch ? "secondary" : "ghost"} aria-pressed={patch} onClick={() => choose("PATCH")}>干净帧修补</Button>
        </div>
        <label className="flex min-w-0 flex-col gap-2">当前帧 · {frame}
          <Input type="range" min={start} max={end - 1} step={1} disabled={end - start < 2}
            value={frame} onChange={e => setFrame(e.target.valueAsNumber)} />
        </label>
        <p className="text-muted-foreground">点击画面设定当前位置。关键帧之间按直线移动，末点后位置不变。</p>
        <div className="grid min-w-0 grid-cols-2 gap-3">
          {fields.map(({ name, value, min, max, change }) => (
            <label key={name} className="flex min-w-0 flex-col gap-2">{name} · {value} px
              <Input type="range" min={min} max={max} step={2} disabled={disabled || full || max === min}
                value={value} onChange={e => change(e.target.valueAsNumber)} />
            </label>
          ))}
        </div>
        <div className="flex flex-wrap gap-2">
          {keys.map(row => (
            <Button key={row.frame} variant={frame === row.frame ? "secondary" : "ghost"}
              aria-pressed={frame === row.frame} onClick={() => setFrame(row.frame)}>帧 {row.frame}</Button>
          ))}
          <Button variant="outline" disabled={disabled || full || here}
            onClick={() => place(current.x, current.y)}>定点</Button>
          <Button variant="destructive-ghost" disabled={!here || frame === start || disabled}
            onClick={() => update(keys.filter(key => key.frame !== frame))}>移除定点</Button>
        </div>
        {full && <p role="status">最多 32 个关键帧</p>}
        <Tracking times={times} api={api} send={send} manager={manager} takeId={take.takeId} disabled={disabled}
          input={{ cutMap, regionId, start, end, width, height, keys }} seek={setFrame} adopt={update} />
        {patch && (
          <>
            <label className="flex min-w-0 flex-col gap-2">参考帧 · 须在同一片段、修补区间以外
              <Input type="number" min={region.inFrame} max={region.outFrame - 1} step={1} value={reference}
                aria-invalid={!valid} disabled={disabled} onChange={e => setReference(e.target.value)} />
            </label>
            <p>使用参考帧相同位置的画面覆盖选区。请核对背景和人物位置。</p>
            <div className="flex flex-wrap gap-2">
              <Button variant="outline" disabled={!valid} onClick={() => seek(ref)}>查看参考帧</Button>
              <Button variant="ghost" onClick={() => seek(frame)}>返回修补帧</Button>
            </div>
          </>
        )}
        <Button variant="outline" disabled={disabled || patch && !valid}
          onClick={() => append({ mode, width, height, keys, reference: patch ? ref : undefined })}>加入局部处理</Button>
      </div>
    </>
  )
}

function RegionView(props: Props) {
  const { take, start, end } = props
  const player = useRef<HTMLVideoElement>(null)
  const [frame, move] = useState(start)
  const [size, show] = useState<{ w: number; h: number }>()
  const [error, fail] = useState(false)
  const [times] = useState(() => frameTimes(take.index))
  const ms = times[frame] + 500 * take.fpsDen / take.fpsNum
  useEffect(() => {
    if (player.current && size) {
      player.current.currentTime = ms / 1000
    }
  }, [ms, size])
  const usable = size && size.w % 2 === 0 && size.h % 2 === 0 && size.w >= 4 && size.h >= 4 &&
    size.w * size.h * (end - start) <= 170000000 && end - start <= 240
  return (
    <div className="flex min-w-0 flex-col gap-2 p-1 pt-3">
      <p role="status">{frame < start || frame >= end ? "参考帧" : "修补帧"} {frame}</p>
      <div className="relative flex min-w-0 flex-col gap-3">
        <ManagedVideo ref={player} className="w-full rounded-lg bg-muted" muted playsInline preload="auto"
          src={sourceName(take.source)} onError={() => fail(true)} onLoadedMetadata={event => {
            const video = event.currentTarget
            show({ w: video.videoWidth, h: video.videoHeight })
          }} />
        {error ? <p role="alert">原片读取失败，请重新打开</p> : size && (usable ?
          <Positions {...props} {...size} times={times} seek={move} /> : <p>请使用偶数尺寸的原片并缩短处理区间，最多 240 帧和 1.7 亿像素。</p>)}
      </div>
    </div>
  )
}

export function RegionEditor(props: Props) {
  const [open, toggle] = useState(false)
  return (
    <details onToggle={event => toggle(event.currentTarget.open)}>
      <summary className="cursor-pointer font-medium">局部处理与字幕识别</summary>
      {open && <RegionView {...props} />}
    </details>
  )
}
