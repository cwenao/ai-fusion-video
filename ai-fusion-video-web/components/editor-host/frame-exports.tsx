"use client"

import { useEffect, useState } from "react"
import { toast } from "sonner"
import { FrameMaterial, type Attachment as Frame } from "./frame-material"
import { useEditorHost } from "./editor-host"
import { Button } from "@/components/ui/button"
import type { EditorApi } from "@/lib/api/production/editor"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { Session } from "@/lib/editor/types"
import { frameNames as names, isReview, isVideo, type FramePurpose } from "@/lib/editor/frame"

type History = { key: string; items: Frame[] } | { key: string; error: string }
interface Props {
  api: EditorApi
  shotId: string
  session: Session
  saved: boolean
  scene?: boolean
  motion: boolean
  action: string
  durationMs: number
  capture: (purpose: FramePurpose) => Promise<Blob>
}

function download(file: Blob, name: string) {
  const a = document.createElement("a")
  a.download = name
  a.href = URL.createObjectURL(file)
  a.click()
  setTimeout(() => URL.revokeObjectURL(a.href), 1000)
}

export function FrameExports({ api, session, shotId, saved, motion, action, scene = false, durationMs, capture }: Props) {
  const manager = useEditorHost()?.policy?.canManage === true
  const [busy, wait] = useState<FramePurpose>()
  const validDuration = durationMs >= 250 && durationMs <= 15000
  const [history, update] = useState<History>()
  const [tick, reload] = useState(0)
  const { documentId, revision } = session.snapshot
  const key = [documentId, revision, shotId, tick].join("/")
  useEffect(() => {
    let live = true
    let timer: number | undefined
    void api.get<{ items: Frame[] }>(`/documents/${documentId}/previs-frames?revision=${revision}&shotId=${shotId}`, session).then(result => {
      if (live) {
        const items = result.items.filter(item => item.frame.shotId === shotId && item.frame.revision === revision)
        update({ key, items })
        if (items.some(row => row.material?.state === "QUEUED")) {
          timer = window.setTimeout(() => reload(count => count + 1), 3000)
        }
      }
    }).catch(cause => {
      if (live) {
        update({ key, error: getApiErrorMessage(cause) })
      }
    })
    return () => {
      live = false
      window.clearTimeout(timer)
    }
  }, [api, session, shotId, documentId, revision, key])

  async function exportFrame(purpose: FramePurpose, previous?: Frame) {
    wait(purpose)
    try {
      const file = previous ? await api.frameFile(session, previous.id, previous.frame.sha256, purpose) : await capture(purpose)
      if (!previous) {
        await api.storeFrame(session, shotId, purpose, file)
        reload(value => value + 1)
      }
      download(file, `${names[purpose]}-镜${shotId}-v${revision}.${isVideo(purpose) ? "mp4" : "png"}`)
    } catch (cause) {
      toast.error(getApiErrorMessage(cause))
      reload(value => value + 1)
    } finally {
      wait(undefined)
    }
  }
  if (history?.key !== key) {
    return <p className="text-sm text-muted-foreground" role="status">正在读取附件…</p>
  }
  if ("error" in history) {
    return (
      <div className="flex flex-wrap items-center gap-2">
        <p role="alert" className="text-sm text-destructive">{history.error}</p>
        <Button variant="ghost" onClick={() => reload(value => value + 1)}>重读附件</Button>
      </div>
    )
  }
  return (
    <div className="flex flex-wrap items-center gap-2">
      {(Object.keys(names) as FramePurpose[]).map(purpose => {
        if (scene !== purpose.startsWith("SCENE_")) {
          return null
        }
        const previous = history.items.find(item => item.frame.purpose === purpose)
        const blocked = isVideo(purpose) && (!motion || !validDuration || (isReview(purpose) && !action.trim()))
        if (!previous && (session.mode !== "edit" || blocked)) {
          return null
        }
        return (
          <Button key={purpose} variant="outline" disabled={!!busy || !saved}
            onClick={() => exportFrame(purpose, previous)}>
            {busy === purpose ? "处理中…" : (previous ? "下载" : "导出") + names[purpose]}
          </Button>
        )
      })}
      {!session.privateDraft && session.timing === "locked" && history.items.map(item =>
        !isReview(item.frame.purpose) && scene === item.frame.purpose.startsWith("SCENE_") && (
          <FrameMaterial item={item} key={item.id} api={api} session={session} disabled={!!busy || !saved}
            manager={manager} refresh={() => reload(value => value + 1)} />
        ))}
      {motion && !validDuration && <p className="text-sm">视频支持 0.25 至 15 秒的镜头</p>}
      {motion && validDuration && session.mode === "edit" && (
        <p className="w-full text-xs text-muted-foreground">
          {action.trim() ? "审阅片以镜头动作为字幕，仅供审阅。动作段不含字幕。" : "填写镜头动作后可导出字幕审阅片。"}
        </p>
      )}
    </div>
  )
}
