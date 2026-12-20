"use client"

import { useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { Props, Source, SyncPoint } from "./types"

type Cue = { startMs: number; endMs: number; text: string }
export type Anchor = { sourceMs: string; targetMs: string }

export function timing(points: Anchor[]) {
  const sync = points.map(row => ({ sourceMs: Number(row.sourceMs), targetMs: Number(row.targetMs) }))
  const invalid = points.map((row, index) => Object.values(row).some(v => !/^\d+$/.test(v) || Number(v) >= 360000000) ||
    index > 0 && (sync[index].sourceMs <= sync[index - 1].sourceMs || sync[index].targetMs <= sync[index - 1].targetMs))
  return { invalid, valid: !invalid.some(Boolean), sync: sync.length ? sync : undefined }
}

export function clock(time: number) {
  return [Math.floor(time / 3600000), Math.floor(time / 60000) % 60, Math.floor(time / 1000) % 60]
    .map(v => String(v).padStart(2, "0")).join(":") + "." + String(time % 1000).padStart(3, "0")
}

export function SubtitleTrack({ api, busy, source, points, update }: Pick<Props, "api" | "busy"> & {
  source: Source; points: Anchor[]; update: (points: Anchor[]) => void
}) {
  const [items, list] = useState<Cue[]>([])
  const [limit, expand] = useState(20)
  const [error, fail] = useState("")
  const [pending, wait] = useState(false)
  const request = useRef(0)
  const { valid, invalid, sync } = timing(points)
  function change(value: Anchor[]) {
    request.current++
    wait(false)
    fail("")
    list([])
    update(value)
  }
  async function preview(sync?: SyncPoint[]) {
    const id = ++request.current
    wait(true)
    fail("")
    try {
      const result = await api.post<{ items: Cue[] }>("/production/subtitle-preview", { source, sync })
      if (id === request.current) {
        list(result.items)
        expand(20)
      }
    } catch (cause) {
      if (id === request.current) {
        list([])
        fail(getApiErrorMessage(cause))
      }
    } finally {
      if (id === request.current) {
        wait(false)
      }
    }
  }
  return (
    <div className="flex min-w-0 flex-col gap-3 p-1 text-sm">
      <p className="text-muted-foreground">一个锚点平移整轨，两个锚点按比例校正时间。单位为毫秒。</p>
      {points.map((row, i) => (
        <div className="grid min-w-0 grid-cols-2 gap-3" key={i}>
          {(["sourceMs", "targetMs"] as const).map(field => (
            <label key={field} className="flex min-w-0 flex-col gap-2">
              锚点 {i + 1} · {field === "sourceMs" ? "原字幕" : "对应画面"}
              <Input type="number" min={0} step={1} value={row[field]} aria-invalid={invalid[i]} disabled={busy}
                onChange={event => change(points.map((point, j) =>
                  i === j ? { ...point, [field]: event.target.value } : point))} />
            </label>
          ))}
        </div>
      ))}
      {!valid && <p role="alert">请输入递增的非负整数时码</p>}
      <div className="flex flex-wrap gap-2">
        <Button variant="outline" disabled={busy || !valid || pending} onClick={() => preview(sync)}>
          {pending ? "正在读取" : "核对字幕"}
        </Button>
        <Button variant="outline" disabled={busy || points.length === 2}
          onClick={() => change([...points, { sourceMs: "", targetMs: "" }])}>添加锚点</Button>
        {!!points.length && <Button variant="ghost" disabled={busy} onClick={() => change(points.slice(0, -1))}>
          移除末点
        </Button>}
      </div>
      {error && <p role="alert" className="text-destructive">{error}</p>}
      {!!items.length && <p role="status">{items.length} 句 · 结束于 {clock(items.at(-1)!.endMs)}</p>}
      {items.slice(0, limit).map(row => (
        <div key={row.startMs} className="grid min-w-0 gap-2 sm:grid-cols-[auto_1fr]">
          <span className="tabular-nums text-muted-foreground">{clock(row.startMs)} – {clock(row.endMs)}</span>
          <p className="whitespace-pre-wrap wrap-anywhere">{row.text}</p>
        </div>
      ))}
      {limit < items.length && <Button variant="ghost" onClick={() => expand(limit + 20)}>更多字幕</Button>}
    </div>
  )
}
