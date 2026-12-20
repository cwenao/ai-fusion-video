"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import type { EditorApi } from "@/lib/api/production/editor"
import type { Position, Previs, Session } from "@/lib/editor/types"
import { continuityNotes } from "@/lib/editor/staging"
import { getApiErrorMessage } from "@/lib/api/api-error"

type Edge = {
  sceneId: string
  previous: boolean
  formalAction?: string
} & (
  | { state: "READY"; point: Position; revision: number; action: string }
  | { state: "EMPTY" | "STALE" | "MISSING" }
)
const states = { EMPTY: "尚无镜头", MISSING: "暂无当前版主工程", STALE: "镜头已变更，请核对预演版本" }

export function Continuity({ api, session, draft, focus }: {
  api: EditorApi
  session: Session
  draft: Previs
  focus: (shotId: string) => void
}) {
  const [items, show] = useState<Edge[]>()
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  async function inspect() {
    wait(true)
    fail("")
    const { snapshot } = session
    try {
      const result = await api.get<{ items: Edge[] }>(
        `/documents/${snapshot.documentId}/continuity?revision=${snapshot.revision}`, session)
      show(result.items)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
      show(undefined)
    } finally {
      wait(false)
    }
  }
  return (
    <section className="flex min-w-0 flex-col gap-3 text-sm">
      <div>
        <Button variant="outline" disabled={busy} onClick={inspect}>
          {busy ? "检查中…" : items ? "重新检查接镜" : "检查跨场接镜"}
        </Button>
      </div>
      {error && <p role="alert">{error}</p>}
      {items?.length === 0 && <p role="status">本集没有相邻场次</p>}
      {items?.map(item => {
        const shot = item.previous ? draft.shots[0] : draft.shots.at(-1)!
        const point = draft.positions[shot.shot.id]
        const notes = item.state === "READY" ?
          (item.previous ? continuityNotes(item.point, point) : continuityNotes(point, item.point)) : []
        return (
          <div key={item.sceneId} className="flex min-w-0 flex-col gap-2 border-t border-border/20 pt-3">
            <div className="flex flex-wrap items-center gap-2">
              <span>{item.previous ? "上场末镜" : "下场首镜"} · 场次 {item.sceneId}</span>
              <Button variant="ghost" onClick={() => focus(shot.shot.id)}>{item.previous ? "定位本场首镜" : "定位本场末镜"}</Button>
            </div>
            {item.state === "READY" ? (
              <>
                <p className="whitespace-pre-wrap break-words">主工程 v{item.revision} · {item.action || "—"}</p>
                <p className="text-muted-foreground">{notes.length ? notes.join(" · ") : "站位、朝向、轴侧、灯光和群演一致"}</p>
              </>
            ) : (
              <p className="break-words text-muted-foreground">{states[item.state]}{item.formalAction && " · " + item.formalAction}</p>
            )}
          </div>
        )
      })}
    </section>
  )
}
