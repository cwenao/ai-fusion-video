"use client"

import { useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Textarea } from "@/components/ui/textarea"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"
import { frameNames, isVideo, type FramePurpose } from "@/lib/editor/frame"
import type { Session } from "@/lib/editor/types"

export type Attachment = {
  id: string
  frame: { purpose: FramePurpose; shotId: string; revision: number; sha256: string }
  material?: { state: "QUEUED" | "FAILED" | "READY"; revisionId: string; output?: { mediaId: string } }
}

export function FrameMaterial({ api, session, item, refresh, disabled, manager }: {
  api: EditorApi; session: Session; item: Attachment; refresh: () => void; disabled: boolean; manager: boolean
}) {
  const { frame, material } = item
  const name = frameNames[frame.purpose]
  const [reason, write] = useState("")
  const [error, fail] = useState("")
  const [pending, wait] = useState(false)
  const attempt = useRef<{ reason: string; key: string } | null>(null)
  async function submit() {
    const { documentId, contentDigest } = session.snapshot
    const path = "/documents/" + documentId + "/previs-frames/" + item.id + "/material"
    const previous = attempt.current
    const key = previous?.reason === reason ? previous.key : crypto.randomUUID()
    attempt.current = { reason, key }
    wait(true)
    fail("")
    try {
      await api.post(path, {
        revision: frame.revision, digest: contentDigest, shotId: frame.shotId,
        purpose: frame.purpose, sha256: frame.sha256, reason,
      }, session, key)
      refresh()
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  if (material?.state === "READY") {
    return (
      <p className="w-full text-sm wrap-anywhere">
        {name}已入库 · 素材 {material.output!.mediaId} · 生成时请关联预演修订 {material.revisionId}
      </p>
    )
  }
  if (material?.state === "QUEUED") {
    return <p className="w-full text-sm" role="status">{name}正在入库…</p>
  }
  if (!manager || session.mode !== "edit") {
    return material ? <p role="status">{name}入库失败，请联系项目负责人</p> : null
  }
  return (
    <details className="w-full min-w-0 text-sm">
      <summary className="cursor-pointer py-1">{material ? "入库失败 · 重新核准" : "批准入库"} · {name}</summary>
      <div className="flex min-w-0 flex-col gap-3 p-1">
        <p>入库后项目成员可使用此素材。请先下载核对{isVideo(frame.purpose) ? "无字幕动作段" : "画面"}。
          生成计划须另行授权。</p>
        <p className="text-xs break-all text-muted-foreground">第 {frame.revision} 版 · {frame.sha256}</p>
        <label className="flex min-w-0 flex-col gap-2">核准用途
          <Textarea value={reason} maxLength={500} disabled={pending || disabled}
            onChange={event => write(event.target.value)} />
        </label>
        {error && <p role="alert" className="text-destructive">{error}</p>}
        <Button className="self-start" variant="outline" disabled={disabled || pending || !reason.trim()}
          onClick={submit}>{pending ? "正在提交" : "确认加入项目素材"}</Button>
      </div>
    </details>
  )
}
