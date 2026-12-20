"use client"

import { useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Checkbox } from "@/components/ui/checkbox"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"
import { frameNames as label, type FramePurpose } from "@/lib/editor/frame"
import type { Session } from "@/lib/editor/types"

type Option = { id: string; shotId: string; purpose: FramePurpose }

export function ShareVersion({ api, session, disabled, share, world }: {
  world?: import("@/lib/editor/truman").World
  api: EditorApi
  session: Session
  disabled: boolean
  share: (files: string[], operation: string) => void
}) {
  const { documentId, revision, media, baseRefs } = session.snapshot
  const files = session.snapshot.layerFiles?.length
  const [agreed, agree] = useState(false)
  const [options, show] = useState<Option[]>([])
  const [chosen, select] = useState<string[]>([])
  const [loading, wait] = useState(false)
  const [failure, fail] = useState("")
  const keys = useRef(new Map<string, string>())
  const shots = baseRefs.filter(item => item.kind === "shot")
  const previs = session.descriptor.editorId === "fusion.previs"
  async function load() {
    wait(true)
    fail("")
    try {
      const result = await api.get<{ items: Option[] }>(
        `/documents/${documentId}/share-attachments?revision=${revision}`, session,
      )
      show(result.items)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  function submit() {
    const selected = options.filter(item => chosen.includes(item.id)).map(item => item.id)
    const signature = selected.join("/")
    const operation = keys.current.get(signature) ?? crypto.randomUUID()
    keys.current.set(signature, operation)
    share(selected, operation)
  }
  return (
    <details onToggle={event => {
      if (event.currentTarget.open && previs && !loading) {
        void load()
      }
    }}>
      <summary className="cursor-pointer text-sm font-medium">分享本版</summary>
      <div className="flex min-w-0 flex-col items-start gap-3 p-1 text-sm">
        <p>项目成员可查看本版内容、引用的 {media.length} 份素材和所选附件。分享后将切换到项目副本。</p>
        {files && (
          <label className="flex min-w-0 items-center gap-2">
            <Checkbox checked={agreed} disabled={disabled} onCheckedChange={value => agree(value === true)} />
            确认分享全部 {files} 份图层原件，包含隐藏图层和裁区外内容
          </label>
        )}
        {world && (
          <label className="flex min-w-0 items-center gap-2">
            <Checkbox checked={agreed} disabled={disabled} onCheckedChange={value => agree(value === true)} />
            确认分享 Toonflow 原始场景、调整记录和 {world.models.length} 份模型{world.library && "、人物动作库"}
          </label>
        )}
        {previs && (
          <div className="flex w-full min-w-0 flex-col gap-2">
            <div className="flex flex-wrap items-center gap-2">
              <span>随版分享附件 · 已选 {chosen.length} / 48</span>
              <Button variant="ghost" disabled={disabled || loading} onClick={load}>刷新附件</Button>
            </div>
            {failure ? <p role="alert" className="text-destructive">{failure}</p> :
              loading ? <p>正在读取附件</p> : options.length ? (
                <div className="grid min-w-0 gap-3 p-1 sm:grid-cols-2">
                  {options.map(option => {
                    const checked = chosen.includes(option.id)
                    return (
                      <label key={option.id} className="flex min-w-0 items-center gap-3">
                        <Checkbox checked={checked} disabled={disabled || !checked && chosen.length >= 48}
                          onCheckedChange={value => select(value ? [...chosen, option.id] : chosen.filter(id => id !== option.id))} />
                        镜 {shots.findIndex(shot => shot.id === option.shotId) + 1} · {label[option.purpose]}
                      </label>
                    )
                  })}
                </div>
              ) : <p className="text-muted-foreground">本版暂无附件</p>}
          </div>
        )}
        <Button variant="outline" disabled={disabled || loading || !!failure || (!!world || !!files) && !agreed}
          onClick={submit}>确认分享第 {revision} 版</Button>
      </div>
    </details>
  )
}
