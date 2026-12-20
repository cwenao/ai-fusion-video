"use client"

import { useEffect, useEffectEvent, useState } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { modes, toolNames, toolStatus, useOfflineTools, type Audit, type Tool } from "@/lib/editor/offline-tools"
import { MaskCorrection } from "./mask-correction"
import { mediaKey } from "./audio-model"
import { Picker } from "./picker"
import type { Props, Source } from "./types"

const states = {
  QUEUED: "排队中", RUNNING: "处理中", INGESTING: "正在入库", CANCELLED: "已取消",
  FAILED: "处理失败，请核对素材和模型版本", NO_DETECTION: "未识别到目标，请更换素材或选区", READY: "已入库",
}
type Job = {
  id: string; revision: number; state: keyof typeof states; sequence: number; mine: boolean; sourceName: string
  request: { source: Source; option: string; tool: Tool; capabilityDigest: string }
  models: Audit[]; runtime: string; output?: Source
}
type Page = { items: Job[]; hasMore: boolean }
type DeskProps = Props & { refresh: () => void; editors: string[] }

function choices(input: Record<string, string>) {
  return Object.entries(input).map(([value, label]) => ({ value, label }))
}

function Result({ api, job }: { api: Props["api"]; job: Job }) {
  const [open, select] = useState(false)
  const [editing, editMask] = useState<"new" | "edit" | "compare">("new")
  const mask = job.request.tool === "MASK" && !job.request.option.startsWith("CUTOUT")
  const [error, fail] = useState("")
  const [url, set] = useState("")
  const { mediaId, sha256 } = job.output!
  const audio = job.request.tool === "STEM"
  useEffect(() => {
    if (!open) {
      return
    }
    const controller = new AbortController()
    let object: string | undefined
    void api.mediaFile({ mediaId, sha256 }, controller.signal).then(bytes => {
      if (!controller.signal.aborted) {
        object = URL.createObjectURL(new Blob([bytes], { type: audio ? "audio/wav" : "image/png" }))
        set(object)
      }
    }).catch(cause => {
      if (!controller.signal.aborted) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      controller.abort()
      if (object) {
        URL.revokeObjectURL(object)
      }
    }
  }, [audio, api, open, mediaId, sha256])
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <div className="flex flex-wrap gap-2">
        <Button variant="outline" onClick={() => {
          set("")
          fail("")
          editMask("new")
          select(!open)
        }}>{open ? "收起" : audio ? "试听" : "看图"}</Button>
        {url && mask && <Button variant="outline" aria-pressed={editing === "edit"}
          onClick={() => editMask(editing === "edit" ? "compare" : "edit")}>
          {editing === "edit" ? "查看识别结果" : "校正选区"}
        </Button>}
        {url && <Button variant="ghost" nativeButton={false}
          render={<a href={url} download={toolNames[job.request.tool] + "-" + job.sequence + (audio ? ".wav" : ".png")} />}>
          下载结果
        </Button>}
      </div>
      {error && <p role="alert">{error}</p>}
      {open && !url && !error && <p role="status">正在读取结果…</p>}
      {url && editing !== "new" && <div hidden={editing !== "edit"}>
        <MaskCorrection key={url} api={api} source={job.request.source} sequence={job.sequence} url={url} />
      </div>}
      {url && editing !== "edit" && (audio ? <audio controls className="w-full" aria-label="分离音轨" src={url} /> :
        // eslint-disable-next-line @next/next/no-img-element
        <img src={url} alt={toolNames[job.request.tool]} className="max-h-96 w-full bg-muted object-contain" />)}
    </div>
  )
}

function History({ api, send, edit, manager, busy, refresh }: DeskProps) {
  const [pages, go] = useState([2147483647])
  const [tick, reload] = useState(0)
  const [data, show] = useState<Page>()
  const [error, fail] = useState("")
  const before = pages.at(-1)!
  const refreshFiles = useEffectEvent(refresh)
  useEffect(() => {
    let active = true
    let timer: ReturnType<typeof setTimeout>
    async function read(previous?: Page) {
      try {
        const page = await api.get<Page>("/offline-tools/jobs?before=" + before)
        if (!active) {
          return
        }
        fail("")
        show(page)
        if (previous && page.items.some(job => job.output && !previous.items.some(old => old.id === job.id && old.output))) {
          refreshFiles()
        }
        if (page.items.some(job => ["QUEUED", "RUNNING", "INGESTING"].includes(job.state))) {
          timer = setTimeout(() => void read(page), 3000)
        }
      } catch (cause) {
        if (active) {
          show(undefined)
          fail(getApiErrorMessage(cause))
        }
      }
    }
    void read()
    return () => {
      active = false
      clearTimeout(timer)
    }
  }, [api, before, tick])
  return (
    <section className="flex min-w-0 flex-col gap-3">
      <header className="flex flex-wrap items-center gap-2">
        <h3 className="mr-auto font-medium">项目处理记录</h3>
        <Button variant="ghost" onClick={() => {
          reload(n => n + 1)
          refresh()
        }}>刷新记录</Button>
      </header>
      {error ? <p role="alert">{error}</p> : !data ? <p role="status">正在读取记录…</p> :
        !data.items.length && <p className="text-muted-foreground">暂无离线处理记录</p>}
      <ol className="divide-y divide-border/20">
        {data?.items.map(job => {
          const { source, tool, option, capabilityDigest } = job.request
          const label = choices(modes[tool]).find(item => item.value === option)!.label
          return (
            <li key={job.id} className="flex min-w-0 flex-col gap-2 py-3">
              <div className="flex flex-wrap items-center gap-2">
                <strong className="min-w-0 wrap-anywhere">{job.sequence} · {job.sourceName}</strong>
                <span>{toolNames[tool]} · {label}</span>
                <span className="mr-auto text-muted-foreground">{states[job.state]}</span>
                {edit && (job.mine || manager) && ["QUEUED", "RUNNING"].includes(job.state) &&
                  <Button variant="destructive-ghost" disabled={busy} onClick={() =>
                    send("/offline-tools/jobs/cancel", { id: job.id, version: job.revision }, () => reload(n => n + 1))}>
                    取消任务
                  </Button>}
              </div>
              <details className="text-xs text-muted-foreground">
                <summary className="cursor-pointer">原件与模型版本</summary>
                <div className="flex flex-col gap-2 py-2 wrap-anywhere">
                  <p>原件 {source.mediaId} · 第 {source.mediaVersion} 版 · {source.sha256}</p>
                  <p>CPU · {job.runtime} · {capabilityDigest}</p>
                  {job.models.map(({ weight, licenseSha256 }) => (
                    <p key={weight.id}>{weight.name} {weight.version} · {weight.sha256} · 许可 {licenseSha256}</p>
                  ))}
                  {job.output && <p>结果 {job.output.mediaId} · {job.output.sha256}</p>}
                </div>
              </details>
              {job.output && <Result job={job} api={api} />}
            </li>
          )
        })}
      </ol>
      <div className="flex gap-2">
        {pages.length > 1 && <Button variant="outline" onClick={() => {
          show(undefined)
          go(pages.slice(0, -1))
        }}>上一页</Button>}
        {data?.hasMore && <Button variant="outline" onClick={() => {
          show(undefined)
          go([...pages, data.items.at(-1)!.sequence])
        }}>下一页</Button>}
      </div>
    </section>
  )
}

export function OfflineDesk(props: DeskProps) {
  const { api, busy, media, edit, send } = props
  const { data, error, retry } = useOfflineTools(api)
  const [tool, choose] = useState<Tool>()
  const [option, change] = useState("")
  const [key, select] = useState("")
  const [batch, reload] = useState(0)
  const standalone = data?.tools.filter(item => item.tool !== "INPAINT" && item.tool !== "CAPTION" &&
    item.status === "READY" && props.editors.includes(item.tool === "STEM" ? "fusion.sound" : "fusion.art"))
  const active = standalone?.find(entry => entry.tool === tool && entry.status === "READY")
  const files = media.filter(item => item.kind === (tool === "STEM" ? "AUDIO" : "IMAGE") && item.bytes <= 64 * 1024 * 1024)
  const current = files.find(file => mediaKey(file.source) === key)
  return (
    <div className="flex min-w-0 flex-col gap-4 text-sm">
      <section className="flex min-w-0 flex-col gap-3 rounded-xl border border-border/30 bg-card p-4">
        <h3 className="font-medium">本机处理</h3>
        {error ? <div className="flex flex-wrap items-center gap-2">
          <span role="alert">{error}</span><Button variant="outline" onClick={retry}>重试</Button>
        </div> : !data ? <p role="status">正在读取离线工具…</p> : (
          <>
            <p className="text-muted-foreground">
              {data.tools.map(item => toolNames[item.tool] + " · " + toolStatus[item.status]).join("　")}
            </p>
            {data.tools.some(item => item.tool === "INPAINT" && item.status === "READY") &&
              <p>原生蒙版修补请在共享图片工程的「局部重绘」中使用。</p>}
            {data.tools.some(item => item.tool === "CAPTION" && item.status === "READY") &&
              <p>请在原片分段的「局部处理」中框选并识别字幕。</p>}
            {edit && standalone && standalone.length > 0 && (
              <>
                <div className="grid min-w-0 gap-3 p-1 md:grid-cols-3">
                  <Picker label="选择工具" disabled={busy} options={standalone
                    .map(item => ({ value: item.tool, label: toolNames[item.tool] }))} value={tool ?? ""} change={value => {
                      choose(value as Tool)
                      select("")
                      change("")
                    }} />
                  {active && tool && <>
                    <Picker label="选择素材" options={files.map(item => ({
                      value: mediaKey(item.source), label: item.name + " · " + item.source.sha256.slice(0, 8),
                    }))} disabled={busy} value={current ? key : ""} change={select} />
                    <Picker label="处理方式" disabled={busy} value={option} options={choices(modes[tool])} change={change} />
                  </>}
                </div>
                {active?.status === "READY" && (
                  <>
                    <p>{active.assets.map(asset => asset.weight.name).join("、")} · CPU
                      {tool === "STEM" ? " · 0.1 秒至 3 分钟音频，输出 48 kHz 双声道 WAV" : " · 静态 PNG 或 JPEG，边长最多 4096 像素"}
                    </p>
                    <p>原件上限 64 MiB。结果另存为项目素材，项目成员可见。</p>
                    <Button className="self-start" disabled={busy || !current || !option} onClick={() =>
                      send("/offline-tools/jobs", { source: current!.source, tool, option, capabilityDigest: active.digest },
                        () => reload(i => i + 1))}>
                      开始处理
                    </Button>
                  </>
                )}
              </>
            )}
          </>
        )}
      </section>
      <History key={batch} {...props} />
    </div>
  )
}
