"use client"

import { useEffect, useRef, useState } from "react"
import { strToU8, Zip, ZipPassThrough } from "fflate"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"
import { frameNames, isReview, isVideo, type FramePurpose } from "@/lib/editor/frame"
import { preparePackage, type AttachmentIndex } from "@/lib/editor/previs-package"
import type { Previs, Session } from "@/lib/editor/types"
import { ScenePicker } from "./scene-picker"

const types = Object.keys(frameNames) as FramePurpose[]
const options = types.map((key, value) => ({ label: frameNames[key], value }))

export function PrevisPackage({ api, session, draft }: { api: EditorApi; session: Session; draft: Previs }) {
  const [start, from] = useState(0)
  const [end, until] = useState(draft.shots.length - 1)
  const [type, pick] = useState(0)
  const [edl, include] = useState(false)
  const [status, report] = useState("")
  const [error, fail] = useState("")
  const [busy, wait] = useState(false)
  const controller = useRef<AbortController | null>(null)
  const purpose = types[type]
  const shots = draft.shots.map((row, value) => ({
    value, label: "镜头 " + (value + 1) + " · " + row.startMs / 1000 + " 秒",
  }))
  useEffect(() => () => controller.current?.abort(), [])
  async function download() {
    wait(true)
    fail("")
    report("正在核对预演附件…")
    const { documentId, revision } = session.snapshot
    const task = new AbortController()
    controller.current = task
    try {
      const index = await api.get<AttachmentIndex>("/documents/" + documentId + "/previs-package?revision=" + revision, session)
      task.signal.throwIfAborted()
      const listing = preparePackage(session.snapshot, session.timing, draft, index, purpose, start, end, edl)
      const parts: BlobPart[] = []
      let size = 0
      const zip = new Zip((error, data) => {
        if (error) {
          throw new Error("附件打包失败，请缩小范围后重试")
        }
        parts.push(new Uint8Array(data))
      })
      function append(name: string, file: Uint8Array) {
        size += file.byteLength
        if (size > 256 * 1024 * 1024) {
          throw new Error("本次附件超过 256 MiB，请分段下载")
        }
        const entry = new ZipPassThrough(name)
        zip.add(entry)
        entry.push(file, true)
      }
      append("previs.json", strToU8(JSON.stringify(listing.manifest, null, 2)))
      if (listing.edl) {
        append("previs.edl", strToU8(listing.edl))
      }
      for (const [i, shot] of listing.manifest.shots.entries()) {
        report("正在打包 " + (i + 1) + " / " + listing.manifest.shots.length)
        const file = await api.frameFile(session, shot.frameId, shot.sha256, purpose, task.signal)
        const bytes = new Uint8Array(await file.arrayBuffer())
        task.signal.throwIfAborted()
        append(shot.file, bytes)
      }
      zip.end()
      const link = document.createElement("a")
      link.download = "预演-" + frameNames[purpose] + "-v" + revision + "-" + (start + 1) + "-" + (end + 1) + ".zip"
      link.href = URL.createObjectURL(new Blob(parts, { type: "application/zip" }))
      link.click()
      setTimeout(() => URL.revokeObjectURL(link.href), 1000)
      report("已打包 " + listing.manifest.shots.length + " 个镜头")
    } catch (error) {
      report(task.signal.aborted ? "已取消打包" : "")
      if (!task.signal.aborted) {
        fail(getApiErrorMessage(error))
      }
    } finally {
      controller.current = null
      wait(false)
    }
  }
  return (
    <details className="text-sm">
      <summary className="cursor-pointer">按镜头打包附件</summary>
      <div className="flex min-w-0 flex-col gap-3 p-1 pt-3">
        {!busy && <>
          <ScenePicker label="附件用途" items={options} value={type} select={value => {
            pick(value)
            include(false)
            fail("")
            report("")
          }} />
          <ScenePicker label="首镜" items={shots} value={start} select={value => {
            from(value)
            until(Math.max(value, end))
          }} />
          <ScenePicker label="末镜" items={shots.slice(start)} value={end} select={until} />
          {isVideo(purpose) && <Button aria-pressed={edl} variant={edl ? "secondary" : "outline"}
            onClick={() => include(!edl)}>{edl ? "已包含" : "附带"} CMX 3600 剪辑表</Button>}
          <p className="text-xs text-muted-foreground">包含镜头表和同版已导出附件。
            {isReview(purpose) && "字幕片仅用于审阅。"}{edl && "剪辑表按每秒 24 帧计时。"}
          </p>
        </>}
        <Button variant="outline" onClick={busy ? () => controller.current?.abort() : download}>
          {busy ? "取消打包" : "下载预演包"}
        </Button>
        {status && <p role="status">{status}</p>}
        {error && <p role="alert" className="text-destructive">{error}</p>}
      </div>
    </details>
  )
}
