"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"
import { cameraNames, compareDialogue } from "@/lib/editor/dialogue"
import type { Previs, Ref, Session, Snapshot } from "@/lib/editor/types"

type Mapping = {
  scene: Ref
  candidates: boolean
  entries: {
    sourceId: string; shot: Ref; startMs: number; endMs: number; action: string; dialogue: string
  }[]
  confirmation: { revision: number; sourceDigest: string; mappingDigest: string }
}

interface Props {
  session: Session
  api: EditorApi
  draft: Previs
  disabled: boolean
  open: (snapshot: Snapshot) => void
}

function ShotPairs({ draft, mapping }: { draft: Previs; mapping: Mapping }) {
  const plan = draft.coverage
  const pair = plan && compareDialogue(draft, plan)
  const names = plan && cameraNames(plan.names)
  return (
    <ol className="divide-y divide-border/20">
      {mapping.entries.map((item, index) => {
        const source = pair?.cuts[index]
        const original = draft.shots[index]
        return (
          <li className="grid min-w-0 gap-2 py-3 wrap-anywhere sm:grid-cols-2" key={item.sourceId}>
            <div className="flex min-w-0 flex-col gap-1">
              <span title={item.sourceId}>{mapping.candidates ? "候选" : "原镜"} {index + 1} · {item.startMs / 1000} – {item.endMs / 1000} 秒</span>
              {source && names && <span>{names[source.camera]} · {source.text || "—"}</span>}
              {mapping.candidates && source ?
                <span className="text-xs text-muted-foreground">时间重叠 · {source.sources.length ?
                  source.sources.map(row => "原镜 " + (row.index + 1)).join("、") : "无"}</span> :
                <span className="text-muted-foreground">{original.action || "—"}</span>}
            </div>
            <div className="flex min-w-0 flex-col gap-1">
              <span>正式镜头 {index + 1} · 编号 {item.shot.id} · 第 {item.shot.version} 版</span>
              <span className="whitespace-pre-wrap">{item.action || "—"}</span>
              {item.dialogue && <span className="whitespace-pre-wrap text-muted-foreground">{item.dialogue}</span>}
            </div>
          </li>
        )
      })}
    </ol>
  )
}

export function PrevisRemap({ session, api, draft, open, disabled }: Props) {
  const [preview, show] = useState<{ mapping: Mapping; operation: string }>()
  const [created, finish] = useState<Snapshot>()
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const { documentId, revision, contentDigest } = session.snapshot
  const path = `/documents/${documentId}/previs-remap`
  async function compare() {
    wait(true)
    fail("")
    try {
      const mapping = await api.get<Mapping>(path + "?revision=" + revision, session)
      if (mapping.confirmation.sourceDigest !== contentDigest) {
        throw new Error("预演已变更，请重新打开")
      }
      show({ mapping, operation: crypto.randomUUID() })
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  async function create() {
    wait(true)
    fail("")
    try {
      const result = await api.post<Snapshot>(path, preview!.mapping.confirmation, session, preview!.operation)
      finish(result)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  if (created) {
    return (
      <div className="flex flex-wrap items-center gap-2 text-sm">
        <span role="status">已按正式分镜另存个人分支</span>
        <Button variant="outline" disabled={disabled} onClick={() => open(created)}>打开锁时分支</Button>
      </div>
    )
  }
  return (
    <section className="flex min-w-0 flex-col gap-2 text-sm">
      {preview && !disabled && (
        <>
          <h3 className="font-medium">核对正式分镜 · 第 {preview.mapping.scene.version} 版</h3>
          <p className="text-muted-foreground">
            动作和对白取自正式分镜。{preview.mapping.candidates ?
              "仅带入对白机位和角色名，站位和场景保留在原工程。" :
              "沿用同一镜头的站位、机位和场景绑定。"}附件留在原工程。
          </p>
          <ShotPairs draft={draft} mapping={preview.mapping} />
        </>
      )}
      {error && <p role="alert" className="text-destructive">{error}</p>}
      <div className="flex flex-wrap items-center gap-2">
        {preview && !disabled ? (
          <>
            <Button variant="outline" disabled={busy} onClick={() => {
              show(undefined)
              fail("")
            }}>取消核对</Button>
            <Button disabled={busy} onClick={create}>{busy ? "正在另存" : "确认并另存锁时分支"}</Button>
          </>
        ) : (
          <Button variant="outline" disabled={disabled || busy} onClick={compare}>
            {busy ? "正在读取" : "核对正式分镜"}
          </Button>
        )}
      </div>
    </section>
  )
}
