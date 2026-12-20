"use client"

import { useEffect, useState } from "react"
import { useEditorHost } from "@/components/editor-host/editor-host"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { CaptionScan, CaptionReview, type Scan, type Caption } from "./caption-scan"
import type { PixelRepair, PositionKey, Props, Segment } from "./types"

type Track = { recognition?: Scan } & Omit<Segment, "takeId" | "retryOf"> & Pick<PixelRepair, "width" | "height" | "keys">
const states = { QUEUED: "排队中", RUNNING: "分析中", FAILED: "分析失败，请核对原片与工具", CANCELLED: "已取消", READY: "分析完成" }
type Job = {
  id: string; revision: number; state: keyof typeof states; mine: boolean; sequence: number; input: Track
  result?: { cues: Caption[] } | { status: "READY" | "UNCERTAIN" | "TOO_COMPLEX"; frame: number; keys: PositionKey[] }
}
type Page = { hasMore: boolean; items: Job[] }
type Controls = Pick<Props, "api" | "send" | "manager"> & {
  times: number[]; takeId: string; input: Track; disabled: boolean; seek: (frame: number) => void; adopt: (keys: PositionKey[]) => void
}

function samePosition(a: Track, b: Track) {
  return a.width === b.width && a.height === b.height && a.keys.length === b.keys.length &&
    a.keys.every(({ frame, x, y }, i) => frame === b.keys[i].frame && x === b.keys[i].x && y === b.keys[i].y)
}

function active(row: Job) {
  return row.state === "QUEUED" || row.state === "RUNNING"
}

export function Tracking({ api, send, manager, takeId, input, disabled, seek, adopt, times }: Controls) {
  const host = useEditorHost()
  const enabled = host?.catalog.some(row => row.editorId === "fusion.cuts")
  const [pages, move] = useState([2147483647])
  const [tick, reload] = useState(0)
  const [page, set] = useState<Page>()
  const [error, fail] = useState("")
  const [loaded, remember] = useState<{ input: Track; keys: PositionKey[] }>()
  const path = "/h3/takes/" + takeId + "/tracks"
  const before = pages.at(-1)!
  const { width, height, start, end, regionId, cutMap } = input
  const valid = width >= 12 && height >= 12 && width <= 512 && height <= 512 && end - start >= 2
  useEffect(() => {
    let current = true
    let timer: ReturnType<typeof setTimeout>
    async function read() {
      try {
        const next = await api.get<Page>(path + "?before=" + before)
        if (current) {
          set(next)
          fail("")
          if (next.items.some(active)) {
            timer = setTimeout(() => void read(), 3000)
          }
        }
      } catch (cause) {
        if (current) {
          set(undefined)
          fail(getApiErrorMessage(cause))
        }
      }
    }
    void read()
    return () => {
      current = false
      clearTimeout(timer)
    }
  }, [api, before, tick, path])
  function refresh(next: number[]) {
    set(undefined)
    move(next)
    reload(value => value + 1)
  }
  const jobs = page?.items.filter(({ input: old }) => old.cutMap.id === cutMap.id &&
    old.cutMap.version === cutMap.version && old.regionId === regionId && old.start === start && old.end === end)
  const pending = jobs?.some(job => active(job) && !job.input.recognition && samePosition(job.input, input))
  const canUndo = loaded && samePosition(input, { ...loaded.input, keys: loaded.keys })
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" disabled={!enabled || disabled || !valid || pending}
          onClick={() => send(path, input, () => refresh([2147483647]))}>跟踪选区</Button>
        {loaded && canUndo && <Button variant="ghost" disabled={disabled} onClick={() => {
          adopt(loaded.input.keys)
          remember(undefined)
          seek(start)
        }}>还原定点</Button>}
        <Button variant="ghost" onClick={() => refresh([2147483647])}>刷新记录</Button>
      </div>
      {!enabled && <p>跟踪和字幕识别需要项目负责人启用原片拉片。</p>}
      {!valid && <p>跟踪需要至少两帧，选区宽高各为 12 至 512 像素。</p>}
      <CaptionScan api={api} disabled={!enabled || disabled} width={width} height={height} length={end - start}
        submit={recognition => send(path, { ...input, recognition }, () => refresh([2147483647]))} />
      {error && <p role="alert">{error}</p>}
      {!page && !error && <p role="status">正在读取选区分析记录…</p>}
      {jobs?.length === 0 && <p className="text-muted-foreground">本页没有当前区间的选区分析记录</p>}
      {jobs?.map(job => {
        const result = job.result && "status" in job.result ? job.result : undefined
        const matches = samePosition(job.input, input)
        return (
          <div key={job.id} className="flex flex-wrap items-center gap-2 border-t border-border/20 pt-2">
            <span>{job.input.recognition ? "字幕 · 间隔 " + job.input.recognition.step + " 帧" : "选区跟踪"}
              · 第 {job.sequence} 次 · {job.input.width} × {job.input.height} · {states[job.state]}</span>
            {!matches && <span className="text-muted-foreground">选区或定点已变化</span>}
            {active(job) && (job.mine || manager) && (
              <Button variant="destructive-ghost" disabled={disabled}
                onClick={() => send("/offline-tools/jobs/cancel", { id: job.id, version: job.revision },
                  () => refresh(pages))}>取消任务</Button>
            )}
            {job.result && "cues" in job.result && <CaptionReview cues={job.result.cues} times={times} seek={seek} />}
            {result?.status === "UNCERTAIN" && <Button variant="outline"
              onClick={() => seek(result.frame)}>定位到第 {result.frame} 帧补充定点</Button>}
            {result?.status === "TOO_COMPLEX" && <p>轨迹超过 32 个定点，请缩短区间后重试。</p>}
            {result?.status === "READY" && matches && <Button variant="outline" disabled={disabled}
              onClick={() => {
                remember({ input: job.input, keys: result.keys })
                adopt(result.keys)
                seek(result.frame)
              }}>载入 {result.keys.length} 个定点</Button>}
          </div>
        )
      })}
      {canUndo && <p role="status">已载入跟踪建议，请逐帧核对后加入局部处理。</p>}
      {page && (page.hasMore || pages.length > 1) && <div className="flex gap-2">
        <Button variant="ghost" disabled={pages.length === 1}
          onClick={() => refresh(pages.slice(0, -1))}>上一页</Button>
        <Button variant="ghost" disabled={!page.hasMore}
          onClick={() => refresh([...pages, page.items.at(-1)!.sequence])}>下一页</Button>
      </div>}
    </div>
  )
}
