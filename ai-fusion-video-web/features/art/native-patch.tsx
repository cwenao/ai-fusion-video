import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { imageDigest } from "@/lib/editor/art-layers"
import { toolStatus, useOfflineTools } from "@/lib/editor/offline-tools"
import type { ArtProps } from "./editor"

type Preview = { url: string; hash: string; digest: string; key: string }

export function NativePatch({ api, session, value, saved, edit, refresh }: ArtProps & { refresh: () => void }) {
  const { data, error, retry } = useOfflineTools(api)
  const model = data?.tools.find(item => item.tool === "INPAINT")
  const [busy, wait] = useState(false)
  const [preview, show] = useState<Preview>()
  const [failure, fail] = useState("")
  const operation = useRef<AbortController | null>(null)
  const { documentId, contentDigest, revision } = session.snapshot
  const ready = saved && !!value.retouch?.mask.length && edit && !session.privateDraft
  useEffect(() => () => operation.current?.abort(), [])
  useEffect(() => () => {
    if (preview) {
      URL.revokeObjectURL(preview.url)
    }
  }, [preview])
  async function prepare(digest: string) {
    wait(true)
    fail("")
    const controller = new AbortController()
    operation.current = controller
    try {
      const mask = await api.artImage(session, controller.signal)
      const hash = await imageDigest(mask)
      controller.signal.throwIfAborted()
      const url = URL.createObjectURL(new Blob([mask], { type: "image/png" }))
      show({ url, hash, digest, key: crypto.randomUUID() })
    } catch (cause) {
      if (!controller.signal.aborted) {
        fail(getApiErrorMessage(cause))
      }
    } finally {
      wait(false)
    }
  }
  async function submit(input: Preview) {
    wait(true)
    fail("")
    try {
      await api.post("/documents/" + documentId + "/art-inpaint", {
        source: { revision, digest: contentDigest }, maskSha256: input.hash,
        capabilityDigest: input.digest, intent: "REMOVE",
      }, session, input.key)
      show(undefined)
      refresh()
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  if (error) {
    return (
      <div className="flex flex-wrap items-center gap-2 text-sm">
        <span role="alert">{error}</span>
        <Button variant="ghost" onClick={retry}>重试读取模型</Button>
      </div>
    )
  }
  if (!data) {
    return <p role="status">正在读取蒙版模型…</p>
  }
  if (!model || model.status !== "READY") {
    return <p className="text-sm text-muted-foreground">原生蒙版修补 · {model ? toolStatus[model.status] : "未登记"}</p>
  }
  return (
    <section className="flex min-w-0 flex-col gap-2 text-sm">
      <h4 className="font-medium">原生蒙版修补 · {model.assets[0].weight.version}</h4>
      <p>从不透明原图移除选区内物体，按周围画面填补。选区跨度最多 480 × 480 像素，不使用文字提示。</p>
      {session.privateDraft ? <p>请分享本版后在共享工程内修补。</p> : edit && (
        preview && ready ? <>
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img src={preview.url} alt="修补蒙版，白色为修补区域" className="max-h-56 w-full rounded-lg bg-muted object-contain" />
          <p>第 {revision} 版 · 白色为修补区域。本次使用本机 CPU，完整候选图和合成图将保存为项目素材。</p>
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" disabled={busy} onClick={() => submit(preview)}>确认修补</Button>
            <Button variant="ghost" disabled={busy} onClick={() => show(undefined)}>取消</Button>
          </div>
        </> : <Button variant="outline" className="self-start" disabled={busy || !ready}
          onClick={() => prepare(model.digest)}>核对已保存蒙版</Button>
      )}
      {failure && <p role="alert" className="text-destructive">{failure}</p>}
    </section>
  )
}
