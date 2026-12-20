"use client"

import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import type { EditorApi } from "@/lib/api/production/editor"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { Session, Staging } from "@/lib/editor/types"
import { AgentPicker } from "./agent-picker"

type Page = {
  pageId: string
  revision: number
  shotId: string
  state: "OPEN" | "SUGGESTED" | "ACCEPTED" | "CLOSED"
  suggestedView?: number
  suggestedStaging?: Partial<Staging>
}

const labels = { WARM: "暖光", COOL: "冷光", WALK: "迈步", WAVE: "挥手", TURN: "转身" }

export function AgentCamera({ api, session, shotId, staging, apply }: {
  api: EditorApi
  session: Session
  shotId: string
  staging: Staging
  apply: (value: Staging) => void
}) {
  const { view } = staging
  const [extended, allow] = useState(false)
  const [credentialId, choose] = useState("")
  const [page, update] = useState<Page>()
  const [error, fail] = useState("")
  const [busy, wait] = useState(false)
  const [expanded, show] = useState(false)
  const current = useRef<string | undefined>(undefined)
  const mounted = useRef(false)
  const { revision, documentId } = session.snapshot
  const { pageId } = page ?? {}
  const endpoint = "/camera-invites/"

  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
      const id = current.current
      current.current = undefined
      if (id) {
        void api.post(endpoint + id + "/close?accept=false", {}, session).catch(cause => {
          console.warn("关闭机位邀请未收到确认", getApiErrorMessage(cause))
        })
      }
    }
  }, [api, session])

  useEffect(() => {
    if (!pageId) {
      return
    }
    let live = true
    let timer: ReturnType<typeof setTimeout>
    async function poll() {
      try {
        const result = await api.post<Page>(endpoint + pageId + "/heartbeat", {}, session)
        if (live && current.current === pageId) {
          update(result)
          timer = setTimeout(poll, 3000)
        }
      } catch {
        if (live && current.current === pageId) {
          current.current = undefined
          update(undefined)
          fail("协作已断开，请核对凭证与工程版本后重新邀请")
        }
      }
    }
    void poll()
    return () => {
      live = false
      clearTimeout(timer)
    }
  }, [api, session, pageId])

  async function invite() {
    wait(true)
    fail("")
    try {
      const result = await api.post<Page>(`/documents/${documentId}/camera-invites`,
        { shotId, view, credentialId, revision, scope: extended ? "STAGING" : undefined }, session)
      if (!mounted.current) {
        await api.post(endpoint + result.pageId + "/close?accept=false", {}, session)
        return
      }
      current.current = result.pageId
      update(result)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }

  async function close(accept: boolean) {
    wait(true)
    fail("")
    try {
      const result = await api.post<Page>(endpoint + pageId + "/close?accept=" + accept, {}, session)
      if (mounted.current && current.current === pageId) {
        current.current = undefined
        update(undefined)
        if (accept && result.state === "ACCEPTED" && result.suggestedView !== undefined) {
          apply({ ...staging, ...result.suggestedStaging, view: result.suggestedView })
        }
      }
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }

  const suggestion = page?.suggestedStaging
  return (
    <details className="text-sm" onToggle={event => show(event.currentTarget.open)}>
      <summary className="cursor-pointer">{page ? "机位协作中" : "邀请 Agent 建议机位"}</summary>
      <div className="flex min-w-0 flex-col gap-3 p-1 pt-3">
        {expanded && <AgentPicker api={api} disabled={busy || !!page} value={credentialId} change={choose} />}
        {!page ? (
          <>
            <Button variant="secondary" aria-pressed={extended} disabled={busy} onClick={() => allow(!extended)}>
              {extended ? "已允许排演建议" : "允许排演建议"}
            </Button>
            <p className="text-muted-foreground">
              {extended ? "共享本镜机位、群演人数、动作和灯光，可接收一组建议。" : "仅共享本镜机位，可接收一条机位建议。"}
              切镜、修改或离开预演后需重新邀请。
            </p>
            <Button variant="outline" disabled={busy || !credentialId} onClick={invite}>邀请建议机位</Button>
          </>
        ) : (
          <>
            <p role="status">{page.suggestedView === undefined ? "等待机位建议" :
              `当前 ${view * 30}° · 建议 ${page.suggestedView * 30}°`}</p>
            {suggestion && (
              <ul className="flex flex-col gap-1">
                {suggestion.extras !== undefined && <li>群演 · {staging.extras} → {suggestion.extras} 人</li>}
                {suggestion.motion && <li>动作 · {staging.motion ? labels[staging.motion] : "无"} → {labels[suggestion.motion]}</li>}
                {suggestion.light && <li>灯光 · {staging.light ? labels[staging.light] : "默认"} → {labels[suggestion.light]}</li>}
              </ul>
            )}
            <div className="flex flex-wrap gap-2">
              <Button disabled={busy} variant="outline" onClick={() => close(false)}>结束协作</Button>
              {page.suggestedView !== undefined && (
                <Button disabled={busy} variant="secondary" onClick={() => close(true)}>采用到草稿</Button>
              )}
            </div>
          </>
        )}
        {error && <p role="alert">{error}</p>}
      </div>
    </details>
  )
}
