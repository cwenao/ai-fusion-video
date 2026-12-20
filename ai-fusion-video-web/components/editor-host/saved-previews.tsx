"use client"

import { useEffect, useState } from "react"
import type { EditorApi } from "@/lib/api/production/editor"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { frameNames, isVideo } from "@/lib/editor/frame"
import type { Session } from "@/lib/editor/types"
import { Button } from "@/components/ui/button"
import type { Attachment } from "./frame-material"

type Props = { api: EditorApi; session: Session; shotId: string }

function Preview({ api, session, item }: Omit<Props, "shotId"> & { item: Attachment }) {
  const [src, load] = useState("")
  const [error, fail] = useState("")
  const { purpose, sha256 } = item.frame
  useEffect(() => {
    const controller = new AbortController()
    let url: string | undefined
    void api.frameFile(session, item.id, sha256, purpose, controller.signal).then(file => {
      if (!controller.signal.aborted) {
        url = URL.createObjectURL(file)
        load(url)
      }
    }).catch(error => {
      if (!controller.signal.aborted) {
        fail(getApiErrorMessage(error))
      }
    })
    return () => {
      controller.abort()
      if (url) {
        URL.revokeObjectURL(url)
      }
    }
  }, [api, item.id, purpose, session, sha256])
  if (error) {
    return <p role="alert">{error}</p>
  }
  if (!src) {
    return <p role="status">正在读取预览…</p>
  }
  return isVideo(purpose) ? (
    <video className="max-h-96 w-full object-contain" src={src} controls controlsList="nodownload"
      aria-label={frameNames[purpose]} playsInline />
  ) : (
    // eslint-disable-next-line @next/next/no-img-element
    <img className="max-h-96 w-full object-contain" src={src} alt={frameNames[purpose]} />
  )
}

export function SavedPreviews({ session, shotId, api }: Props) {
  const [items, set] = useState<Attachment[]>()
  const [index, select] = useState(0)
  const [error, fail] = useState("")
  const { revision, documentId } = session.snapshot
  useEffect(() => {
    let active = true
    const path = "/documents/" + documentId + "/previs-frames?revision=" + revision + "&shotId=" + shotId
    void api.get<{ items: Attachment[] }>(path, session).then(result => {
      if (active) {
        set(result.items)
      }
    }).catch(error => {
      if (active) {
        fail(getApiErrorMessage(error))
      }
    })
    return () => {
      active = false
    }
  }, [api, documentId, revision, session, shotId])
  if (error) {
    return <p role="alert">{error}</p>
  }
  if (!items?.length) {
    return <p role="status">{items ? "本镜暂无预览，请联系编辑者导出视图。" : "正在读取附件…"}</p>
  }
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <div role="group" aria-label="查看预演附件" className="flex flex-wrap gap-2">
        {items.map((item, i) => (
          <Button key={item.id} variant={index === i ? "secondary" : "outline"}
            aria-pressed={index === i} onClick={() => select(i)}>{frameNames[item.frame.purpose]}</Button>
        ))}
      </div>
      <Preview key={items[index].id} session={session} api={api} item={items[index]} />
    </div>
  )
}
