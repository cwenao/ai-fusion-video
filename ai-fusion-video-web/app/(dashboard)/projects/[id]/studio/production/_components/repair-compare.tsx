import { useEffect, useRef, useState } from "react"
import { ManagedVideo } from "@/components/media/managed-video"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { editName } from "./deflicker"
import { sourceName, type Replacement, type Source, type Take } from "./types"

// 两路独立读取原件，在同一个展示帧的中点停住。切帧时不把上一帧显示为已经对齐。
function Still({ label, source, ms }: { label: string; source: Source; ms: number }) {
  const player = useRef<HTMLVideoElement>(null)
  const [shown, ready] = useState<number>()
  const [error, fail] = useState(false)
  useEffect(() => {
    const video = player.current
    if (video && video.readyState > 0) {
      video.currentTime = ms / 1000
    }
  }, [ms])
  return (
    <figure className="flex min-w-0 flex-col gap-2">
      <figcaption>{label}</figcaption>
      <ManagedVideo aria-label={label} ref={player} muted playsInline preload="auto" src={sourceName(source)}
        className="aspect-video w-full rounded-lg bg-muted object-contain"
        onLoadedMetadata={event => {
          fail(false)
          ready(undefined)
          event.currentTarget.currentTime = ms / 1000
        }}
        onSeeked={event => {
          if (Math.abs(event.currentTarget.currentTime * 1000 - ms) < 1) {
            ready(ms)
          }
        }} onError={() => fail(true)} />
      {error ? <p role="alert">画面读取失败，请重新打开对照</p> :
        shown !== ms && <p role="status">正在定位…</p>}
    </figure>
  )
}

function Compare({ item, original, take, times }: {
  item: Replacement; original: Source; take: Take; times: number[]
}) {
  const [frame, move] = useState(item.start)
  const { start, end } = item
  const ms = times[frame] + 500 * take.fpsDen / take.fpsNum
  return (
    <div className="flex min-w-0 flex-col gap-3 p-1">
      <div className="grid min-w-0 gap-2 sm:grid-cols-2">
        <Still label="修订前" source={original} ms={ms} />
        <Still label="试剪结果" source={take.source} ms={ms} />
      </div>
      <label className="flex min-w-0 flex-col gap-2">
        对照帧 · {frame}
        <Input type="range" min={start} max={end - 1} step={1} value={frame} disabled={end === start + 1}
          onChange={e => move(e.target.valueAsNumber)} />
      </label>
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" disabled={frame === start} onClick={() => move(frame - 1)}>前一帧</Button>
        <Button variant="outline" disabled={frame === end - 1} onClick={() => move(frame + 1)}>后一帧</Button>
        <p className="text-muted-foreground">请核对亮度、颜色和字幕边缘。</p>
      </div>
    </div>
  )
}

export function RepairCompare({ take, times, seek, ready }: {
  take: Take; times: number[]; seek: (ms: number) => void; ready: boolean
}) {
  const { edits, original } = take.repair!
  const [item, select] = useState(edits[0])
  const [comparing, toggle] = useState(false)
  return (
    <div className="flex min-w-0 flex-col gap-2 text-sm">
      <div className="flex flex-wrap items-center gap-2">
        <span>试剪范围</span>
        {edits.map(edit => (
          <Button key={edit.start} disabled={!ready} aria-pressed={edit.start === item.start}
            variant={edit.start === item.start ? "secondary" : "outline"} onClick={() => {
              select(edit)
              seek(times[edit.start])
            }}>{editName(edit)} · {edit.start} – {edit.end}</Button>
        ))}
        <Button variant="ghost" aria-expanded={comparing} onClick={() => toggle(!comparing)}>
          {comparing ? "收起对照" : "逐帧对照"}
        </Button>
      </div>
      {comparing && <Compare key={item.start} item={item} original={original} take={take} times={times} />}
    </div>
  )
}
