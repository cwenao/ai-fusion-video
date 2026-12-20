"use client"

import { useEffect, useRef, useState } from "react"
import { toast } from "sonner"
import { SafeImage } from "@/components/media/managed-image"
import { Button } from "@/components/ui/button"
import { Checkbox } from "@/components/ui/checkbox"
import { Input } from "@/components/ui/input"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { artArchive, comparison, downloadArt } from "./art-files"
import { OraExchange } from "./ora-exchange"
import { ArchiveImport } from "./archive-import"
import { TextureTools, TextureView, textureName, type Texture } from "./texture"
import type { ArtProps } from "./editor"

type Result = {
  id: string; state: string; revision: number; sourceRevision: number; sourceDigest: string
  texture?: Texture
  nativeMask?: { maskSha256: string; capabilityDigest: string }
  model?: string
  mine?: boolean
  candidateMediaId?: string
  candidateHash?: string
  difference?: { selected: number; insideChanged: number; outside: number; outsideChanged: number; cropChanged: number }
  output?: { mediaId: string; sha256: string }
}
const states: Record<string, string> = {
  QUEUED: "待处理", RUNNING: "修补中", INGESTING: "正在入库", CANCELLED: "已取消", READY: "已导出", PUBLISHED: "已新增子资产", FAILED: "处理失败，请重新导出",
  NO_SOFT_EDGE: "裁区内没有半透明边缘，请选择保留透明背景的抠图",
}
const labels = ["原图", "候选图", "选区外差异", "导出结果"]

function Comparison({ item, props, checked, confirm }: {
  item: Result; props: ArtProps; checked: boolean; confirm: (checked: boolean) => void
}) {
  const { api, session, value, edit, publish } = props
  const [urls, show] = useState<string[]>([])
  const [mode, select] = useState(2)
  const [error, fail] = useState("")
  const [attempt, retry] = useState(0)
  const difference = item.difference!
  const { mediaId, sha256 } = item.output!
  useEffect(() => {
    const controller = new AbortController()
    const loaded: string[] = []
    void comparison(api, session, value, controller.signal, { id: item.id, candidateHash: item.candidateHash!, mediaId: item.candidateMediaId },
      { mediaId, sha256 })
      .then(images => {
        if (!controller.signal.aborted) {
          loaded.push(...images.map(image => URL.createObjectURL(image)))
          show(loaded)
        }
      }).catch(cause => {
        if (!controller.signal.aborted) {
          fail(getApiErrorMessage(cause))
        }
      })
    return () => {
      controller.abort()
      loaded.forEach(url => URL.revokeObjectURL(url))
    }
  }, [api, session, value, item.id, item.candidateHash, item.candidateMediaId, mediaId, sha256, attempt])
  return (
    <div className="flex min-w-0 flex-col gap-3 text-sm">
      <p>选区内变化 {difference.insideChanged} / {difference.selected} 像素，选区外变化 {difference.outsideChanged} / {difference.outside} 像素</p>
      {error ? (
        <div className="flex flex-wrap items-center gap-2">
          <p role="alert" className="text-destructive">{error}</p>
          <Button variant="outline" onClick={() => {
            fail("")
            retry(n => n + 1)
          }}>重新读取</Button>
        </div>
      ) : urls.length ? (
        <>
          <div className="flex flex-wrap gap-2">
            {labels.map((label, index) => (
              <Button key={index} aria-pressed={mode === index} variant={mode === index ? "secondary" : "ghost"}
                onClick={() => select(index)}>{label}</Button>
            ))}
          </div>
          {/* 本地对象地址由已核对摘要的原件生成。 */}
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img src={urls[mode]} alt={labels[mode] + "对照"} className="h-80 w-full rounded-lg bg-muted object-contain" />
          {mode === 2 && <p className="text-xs text-muted-foreground">红色标出候选图在选区外的可见变化，导出时保留这些位置的原图。</p>}
          {edit && publish && item.state === "READY" && difference.cropChanged > 0 && (
            <label className="flex min-w-0 items-center gap-2">
              <Checkbox checked={checked} onCheckedChange={value => confirm(value === true)} />
              已核对选区外差异和导出结果
            </label>
          )}
        </>
      ) : <p role="status">正在读取对照图…</p>}
      {!difference.cropChanged && <p role="alert">裁区内没有重绘变化，请核对选区和候选图。</p>}
    </div>
  )
}

function Output({ item, props, reload }: { item: Result; props: ArtProps; reload: () => void }) {
  const { session, api, edit, saved, publish } = props
  const [name, write] = useState("")
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const [review, open] = useState(false)
  const [checked, confirm] = useState(false)
  const current = saved && item.sourceRevision === session.snapshot.revision && item.sourceDigest === session.snapshot.contentDigest
  const canPublish = current && edit && publish && item.state === "READY" && (!item.candidateHash || checked)
  const download = useRef<AbortController | null>(null)
  useEffect(() => () => download.current?.abort(), [])

  async function saveImage() {
    const controller = new AbortController()
    download.current = controller
    wait(true)
    fail("")
    try {
      const bytes = await api.mediaFile(item.output!, controller.signal)
      controller.signal.throwIfAborted()
      downloadArt(new Blob([bytes], { type: "image/png" }), `美术导出-v${item.sourceRevision}-${item.id}.png`)
    } catch (cause) {
      if (!controller.signal.aborted) {
        fail(getApiErrorMessage(cause))
      }
    } finally {
      wait(false)
    }
  }

  async function cancel() {
    wait(true)
    fail("")
    try {
      await api.post("/offline-tools/jobs/cancel", { id: item.id, version: item.revision }, session)
      reload()
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }

  async function apply() {
    wait(true)
    fail("")
    try {
      await api.post("/art/" + item.id + "/publish", {
        name: name.trim(), outputHash: item.output!.sha256, revision: item.revision, reviewedCandidate: item.candidateHash,
      }, session)
      toast.success("已新增子资产")
      reload()
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  return (
    <div className="flex min-w-0 flex-col gap-3 border-t border-border/20 py-3 text-sm">
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <span className="mr-auto">第 {item.sourceRevision} 版 · {item.nativeMask ? "原生蒙版修补" : item.texture ? textureName(item.texture) : item.candidateHash ? "参考图引导" : "图层"} · {states[item.state]}</span>
        {edit && item.nativeMask && (item.mine || publish) && ["QUEUED", "RUNNING"].includes(item.state) &&
          <Button disabled={busy} variant="destructive-ghost" onClick={cancel}>取消修补</Button>}
        {item.output && (
          <>
            <SafeImage src={"media://" + item.output.mediaId} width={84} height={64}
              asset={item.state === "PUBLISHED"} alt="导出图片" className="size-16 rounded-lg object-contain" />
            <Button variant="ghost" disabled={busy} onClick={saveImage}>下载</Button>
            {item.texture && <Button variant="outline" aria-expanded={review}
              onClick={() => open(!review)}>{review ? "收起贴图" : "查看贴图"}</Button>}
            {current && item.difference && <Button variant="outline" aria-expanded={review}
              onClick={() => open(!review)}>{review ? "收起对照" : "核对变化"}</Button>}
          </>
        )}
      </div>
      {item.nativeMask && <details className="text-xs text-muted-foreground">
        <summary className="cursor-pointer">修补模型与选区</summary>
        <p className="wrap-anywhere">模型 {item.model} · {item.nativeMask.capabilityDigest}</p>
        <p className="wrap-anywhere">蒙版 {item.nativeMask.maskSha256}</p>
        {item.candidateMediaId && !item.output && <p className="wrap-anywhere">
          已保留候选图 · {item.candidateMediaId}
        </p>}
      </details>}
      {item.texture && item.output && review && <TextureView props={props} settings={item.texture} output={item.output} />}
      {item.difference && review && current && <Comparison item={item} props={props} checked={checked} confirm={confirm} />}
      {canPublish && (
        <div className="flex min-w-0 flex-wrap gap-2">
          <Input aria-label="新子资产名称" placeholder="新子资产名称" className="min-w-0 grow basis-40"
            maxLength={128} value={name} onChange={e => write(e.target.value)} />
          <Button variant="outline" disabled={busy || !name.trim()} onClick={apply}>新增子资产</Button>
        </div>
      )}
      {error && <p role="alert" className="text-destructive">{error}</p>}
    </div>
  )
}

export function Outputs({ props, tick, reload, canSubmit, offset, page }: {
  props: ArtProps & { original: Blob }; tick: number; reload: () => void; canSubmit: boolean
  offset: number; page: (offset: number) => void
}) {
  const { session, api, edit, saved, value } = props
  const { snapshot } = session
  const path = "/documents/" + snapshot.documentId + "/art"
  const [items, list] = useState<Result[]>([])
  const [more, next] = useState(false)
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const [loadError, report] = useState("")
  const operation = useRef<AbortController | null>(null)
  useEffect(() => () => operation.current?.abort(), [])
  useEffect(() => {
    let live = true
    let timer: ReturnType<typeof setTimeout>
    async function load() {
      try {
        const result = await api.get<{ items: Result[]; hasMore: boolean }>(path + "?offset=" + offset, session)
        if (live) {
          report("")
          list(result.items)
          next(result.hasMore)
          if (result.items.some(item => ["QUEUED", "RUNNING", "INGESTING"].includes(item.state))) {
            timer = setTimeout(load, 1800)
          }
        }
      } catch (cause) {
        if (live) {
          report(getApiErrorMessage(cause))
        }
      }
    }
    void load()
    return () => {
      live = false
      clearTimeout(timer)
    }
  }, [api, session, path, tick, offset])
  async function output(archive: boolean) {
    wait(true)
    fail("")
    const controller = new AbortController()
    operation.current = controller
    try {
      if (archive) {
        const plan = await artArchive(api, session, value, controller.signal)
        if (plan.retouch?.mode === "empty") {
          toast.info("已下载分层包。选区为空，未附加标注图")
        }
      } else {
        await api.post(path, { revision: snapshot.revision, digest: snapshot.contentDigest }, session)
        page(0)
        reload()
      }
    } catch (cause) {
      if (!controller.signal.aborted) {
        fail(getApiErrorMessage(cause))
      }
    } finally {
      wait(false)
    }
  }
  return (
    <section className="flex min-w-0 flex-col gap-3 p-1">
      <div className="flex flex-wrap gap-2">
        {edit && !session.privateDraft && <Button variant="outline" disabled={busy || !canSubmit}
          onClick={() => output(false)}>导出已保存版本</Button>}
        <Button variant="outline" disabled={busy || !saved} onClick={() => output(true)}>下载分层包</Button>
        <Button variant="ghost" disabled={busy} onClick={reload}>刷新记录</Button>
      </div>
      {busy && <p className="text-sm" role="status">正在准备导出…</p>}
      {edit && <OraExchange {...props} />}
      {edit && session.privateDraft && (
        <ArchiveImport key={snapshot.revision} session={session} saved={saved && !busy} restore={props.restore} />
      )}
      {edit && !session.privateDraft && (
        <TextureTools props={props} canSubmit={canSubmit && !busy} refresh={() => {
          page(0)
          reload()
        }} />
      )}
      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
      {loadError ? <p role="alert" className="text-sm text-destructive">{loadError}</p> :
        items.map(item => <Output key={item.id} item={item} props={{ ...props, publish: props.publish && canSubmit }} reload={reload} />)}
      {(offset > 0 || more) && <div className="flex gap-2">
        <Button variant="ghost" disabled={!offset} onClick={() => page(offset - 30)}>上一页</Button>
        <Button variant="ghost" disabled={!more} onClick={() => page(offset + 30)}>下一页</Button>
      </div>}
    </section>
  )
}
