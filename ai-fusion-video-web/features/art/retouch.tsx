"use client"

import { useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { hasLink } from "@/lib/editor/draft-memory"
import type { ArtDraft, Layer, LayerChange, Stroke } from "@/lib/editor/types"
import { NativePatch } from "./native-patch"
import { BrushControls, type Brush } from "./brush"
import type { ArtProps } from "./editor"

export function selection(draft: ArtDraft): Layer & { mask: Stroke[] } {
  return {
    x: 0, y: 0, w: draft.width, h: draft.height, visible: true,
    opacity: 62, color: "#ff0000", kind: "fill", mask: draft.retouch!.mask,
  }
}

interface Controls extends ArtProps {
  brush: Brush
  set: (value: Brush) => void
  update: (fields: LayerChange) => void
  refresh: () => void
}

function Candidate({ value, edit, saved, session, api, refresh }: Controls) {
  const [file, setFile] = useState<File>()
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const field = useRef<HTMLInputElement>(null)
  const operation = useRef("")
  const enabled = saved && file && !busy && value.retouch!.mask.length && value.retouch!.prompt.trim()
  async function submit() {
    wait(true)
    fail("")
    try {
      await api.artPatch(session, file!, operation.current + "." + session.snapshot.revision)
      setFile(undefined)
      if (field.current) {
        field.current.value = ""
      }
      refresh()
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  if (!edit) {
    return null
  }
  if (session.privateDraft) {
    return <p className="text-sm text-muted-foreground">分享本版后可在项目副本中核对候选图。</p>
  }
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <label className="flex min-w-0 flex-col gap-2 text-sm">
        完整候选图 · {value.width} × {value.height}
        <Input ref={field} type="file" accept="image/png" aria-label="完整候选图" aria-invalid={!!error}
          disabled={busy} onChange={event => {
            const candidate = event.currentTarget.files?.[0]
            fail("")
            setFile(undefined)
            if (!candidate) {
              return
            }
            if (candidate.type !== "image/png" || !candidate.size || candidate.size > 32 * 1024 * 1024) {
              fail("请选择 32 MiB 以内的 PNG 图片")
              return
            }
            operation.current = crypto.randomUUID()
            setFile(candidate)
          }} />
      </label>
      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
      <p className="text-xs text-muted-foreground">
        候选图将保存到共享工程。只替换选区内像素，再叠加图层并裁剪。不会发起模型生成。
      </p>
      <Button disabled={!enabled} onClick={submit}>{busy ? "正在上传…" : "提交对照"}</Button>
    </div>
  )
}

export function Retouch(props: Controls) {
  const { value, edit, change, brush, set, update } = props
  const { retouch } = value
  return (
    <section className="flex min-w-0 flex-col gap-4 p-1">
      <h3 className="font-medium">重绘选区</h3>
      {retouch ? (
        <>
          {edit && <BrushControls retouch layer={selection(value)} brush={brush} set={set} update={update} />}
          <NativePatch key={props.session.snapshot.revision} {...props} />
          <h4 className="font-medium">参考图引导</h4>
          <p className="text-sm text-muted-foreground">按原图、红色标注图的顺序提供参考。模型可能修改选区外内容。</p>
          <label className="flex min-w-0 flex-col gap-2 text-sm">
            重绘要求
            <Textarea value={retouch.prompt} aria-label="重绘要求" aria-invalid={hasLink(retouch.prompt)}
              readOnly={!edit} maxLength={2000}
              onChange={e => change({ ...value, retouch: { ...retouch, prompt: e.target.value } })} />
          </label>
          <Candidate {...props} />
          {edit && <Button variant="destructive-ghost" className="self-start"
            onClick={() => change({ ...value, retouch: undefined })}>移除选区与要求</Button>}
        </>
      ) : edit ? (
        <Button variant="outline" onClick={() => {
          set({ ...brush, erase: false })
          update({ mask: [] })
        }}>绘制重绘选区</Button>
      ) : <p className="text-sm text-muted-foreground">本版没有重绘选区</p>}
    </section>
  )
}
