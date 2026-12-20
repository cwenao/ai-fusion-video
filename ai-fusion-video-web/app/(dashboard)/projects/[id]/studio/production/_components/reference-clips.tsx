"use client"

import { useEffect, useRef, useState } from "react"
import { ManagedVideo } from "@/components/media/managed-video"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { useEditorHost } from "@/components/editor-host/editor-host"
import { activeStates, sourceName, stateName, type Capability, type Props, type Source } from "./types"

export type Appearance = {
  mediaId: string
  assetId: string
  assetName: string
  assetVersion: number
  itemId: string
  itemName?: string | null
  itemVersion: number
}

export type ReferencePort = {
  appearance?: Appearance
  origin?: {
    original: Source
    documentId: string
    revision: number
    sourceItem: { id: string; version: number }
    crop: { x: number; y: number; width: number; height: number }
  }
  order: number
  kind: string
  slot: number
  nodeId: string
  inputName: string
  effectiveFrames?: number
  measurement?: { rate: number; count: number; timeBase: string; firstPts: number; lastPts: number }
  sourceStartFrame?: number
  sourceEndFrame?: number
  frameCap?: number
}

export function referenceRange(port: ReferencePort) {
  if (port.appearance) {
    const { assetName, assetVersion, itemName, itemVersion } = port.appearance
    const title = " · " + assetName + " v" + assetVersion + " / " + (itemName || "未命名造型") + " v" + itemVersion
    if (!port.origin) {
      return title
    }
    const { crop, revision, original, sourceItem } = port.origin
    return title + " · 工程第 " + revision + " 版 · 原造型 " + sourceItem.id + " v" + sourceItem.version +
      " · 原图 " + original.sha256.slice(0, 12) + " · 裁区 (" + crop.x + ", " + crop.y + ") " +
      crop.width + " × " + crop.height + " 像素"
  }
  if (port.measurement) {
    const { count, rate } = port.measurement
    return " · " + rate + " fps · 实测 " + count + " 帧 · 取用 [" + port.sourceStartFrame + ", " + port.sourceEndFrame +
      ") · " + (port.effectiveFrames! / rate).toFixed(3) + " 秒" + (port.effectiveFrames! < count ? " · 已截短" : "")
  }
  // 历史记录只有按容器时长估出的帧数。
  return port.effectiveFrames && " · 预计取用 " + port.effectiveFrames + " 帧"
}

type Settings = Pick<Props, "api" | "send" | "busy"> & {
  source: Source
  duration?: number
  model: Capability
  slot: number
  revision?: string
  accept: (source: Source, duration: number) => void
}
type Clip = {
  id: string
  revision: number
  sequence: number
  state: string
  mine: boolean
  rate: number
  start: number
  end: number
  output?: Source
  previsRevisionId?: string
}
type Page = { items: Clip[]; hasMore: boolean }

export function ReferenceClips(props: Settings) {
  const host = useEditorHost()
  const [open, toggle] = useState(false)
  return (
    <details className="min-w-0 basis-full" onToggle={e => toggle(e.currentTarget.open)}>
      <summary className="cursor-pointer py-2">截取无声动作参考</summary>
      {open && (host?.catalog.some(item => item.editorId === "fusion.cuts")
        ? <Slices {...props} manager={!!host.policy?.canManage} />
        : <p>请先启用拉片工具。</p>)}
    </details>
  )
}

function Slices({ api, source, duration, slot, model, send, busy, accept, revision, manager }: Settings & { manager: boolean }) {
  const { rate, frameCap } = model.videoCaps.find(cap => cap.slot === slot)!
  const [from, begin] = useState("0")
  const [until, finish] = useState("")
  const [history, change] = useState<number[]>([])
  const [tick, reload] = useState(0)
  const [result, show] = useState<Page>()
  const [error, fail] = useState("")
  const before = history.at(-1)
  const start = Number(from)
  const end = Number(until)
  const total = duration && Math.ceil(duration * rate / 1000)
  const invalidStart = !/^\d+$/.test(from) || !total || start >= total
  const invalidEnd = !/^\d+$/.test(until) || !total || end > total || end <= start || frameCap > 0 && end - start > frameCap
  const player = useRef<HTMLVideoElement>(null)
  useEffect(() => {
    let live = true
    let timer: ReturnType<typeof setTimeout>
    async function load() {
      const params = new URLSearchParams({ media: source.mediaId })
      if (before) {
        params.set("before", String(before))
      }
      try {
        const page = await api.get<Page>("/h3/reference-clips?" + params)
        if (live) {
          show(page)
          fail("")
          if (page.items.some(row => activeStates.has(row.state))) {
            timer = setTimeout(load, 2000)
          }
        }
      } catch (cause) {
        if (live) {
          show(undefined)
          fail(getApiErrorMessage(cause))
        }
      }
    }
    void load()
    return () => {
      live = false
      clearTimeout(timer)
    }
  }, [api, before, source.mediaId, tick])
  function refresh(next: number[]) {
    show(undefined)
    change(next)
    reload(value => value + 1)
  }

  return (
    <div className="flex min-w-0 flex-col gap-3 p-1">
      <ManagedVideo controls ref={player} preload="metadata" className="aspect-video w-full max-w-md rounded-lg bg-muted"
        src={sourceName(source)} />
      <p>按 {rate} fps 从第一幅画面重新编号 · {frameCap ? "最多 " + frameCap + " 帧" : "槽位不限帧数"}
        {total ? " · 按文件时长约 " + total + " 帧" : " · 缺少视频时长"}</p>
      <div className="grid min-w-0 grid-cols-2 gap-3">
        <label className="flex min-w-0 flex-col gap-2">入帧（从 0 开始）
          <Input inputMode="numeric" aria-invalid={invalidStart} value={from} onChange={event => begin(event.target.value)} />
        </label>
        <label className="flex min-w-0 flex-col gap-2">出帧（不含）
          <Input inputMode="numeric" aria-invalid={!!until && invalidEnd} value={until} onChange={event => finish(event.target.value)} />
        </label>
      </div>
      <div className="flex flex-wrap gap-2">
        <Button variant="ghost" disabled={invalidStart} onClick={() => {
          if (player.current) {
            player.current.pause()
            player.current.currentTime = start / rate
          }
        }}>查看入点</Button>
        <Button variant="outline" disabled={busy || invalidStart || invalidEnd} onClick={() =>
          send("/h3/reference-clips", { source, workflow: model.workflow, slot, start, end }, () => refresh([]))}>
          另存无声片段
        </Button>
        <Button variant="ghost" disabled={busy} onClick={() => refresh([])}>刷新片段</Button>
      </div>
      {invalidStart || invalidEnd ? <p className="text-muted-foreground">请输入视频范围内的帧号，片段长度不能超过槽位上限。</p> :
        <p>取用 {(start / rate).toFixed(3)}–{(end / rate).toFixed(3)} 秒，共 {end - start} 帧。另存后项目成员可见。</p>}
      {error ? <p role="alert" className="text-destructive">{error}</p> : !result && <p role="status">正在读取片段…</p>}
      {result?.items.map(row => {
        const count = row.end - row.start
        const linked = !row.previsRevisionId || revision === row.previsRevisionId
        const fits = row.rate === rate && (!frameCap || count <= frameCap)
        return (
          <div className="flex flex-col gap-2 border-t border-border/20 pt-3" key={row.id}>
            <div className="flex flex-wrap items-center gap-2">
              <span>帧 [{row.start}, {row.end}) · {row.rate} fps · {stateName(row.state)}</span>
              {row.output && <Button variant="outline" disabled={busy || !fits || !linked}
                onClick={() => accept(row.output!, Math.round(count * 1000 / rate))}>替换此参考位</Button>}
              {["QUEUED", "RUNNING"].includes(row.state) && (row.mine || manager) &&
                <Button variant="ghost" disabled={busy} onClick={() => send("/offline-tools/jobs/cancel",
                  { id: row.id, version: row.revision }, () => refresh(history))}>取消</Button>}
            </div>
            {row.output && <ManagedVideo controls preload="none" className="aspect-video w-full max-w-md rounded-lg bg-muted"
              src={sourceName(row.output)} />}
            {row.output && !linked && <p>请先关联预演修订 {row.previsRevisionId}。</p>}
            {row.output && !fits && <p>请按当前槽位帧率和上限重新截取。</p>}
            {row.state === "FAILED" && <p>请核对原片、帧范围及工作流后重试。</p>}
          </div>
        )
      })}
      {(before || result?.hasMore) && <div className="flex flex-wrap gap-2">
        <Button variant="ghost" disabled={!before} onClick={() => refresh(history.slice(0, -1))}>上一页</Button>
        <Button variant="ghost" disabled={!result?.hasMore}
          onClick={() => refresh([...history, result!.items.at(-1)!.sequence])}>下一页</Button>
      </div>}
    </div>
  )
}
