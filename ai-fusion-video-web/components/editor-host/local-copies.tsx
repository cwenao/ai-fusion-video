"use client"

import { useEffect, useEffectEvent, useMemo, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage, getApiErrorStatus } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"
import {
  accessKey, discard, listCopies, loadCopy, persist, seal, unseal,
  type Access, type Copy, type Grant,
} from "@/lib/editor/local-recovery"
import type { Draft, Session, Snapshot } from "@/lib/editor/types"

type Options = {
  session: Session; api: EditorApi; draft: Draft; dirty: boolean; editable: boolean
  operation: () => string; shot: string; time: number; failure: (cause: unknown) => void
}

function permission(api: EditorApi, session: Session) {
  return api.get<Grant>("/documents/" + session.snapshot.documentId + "/local-recovery", session)
}

type State = Access & { session: string; slot: string; copies: Copy[] }

// 每个会话单独保存，不能删除另一个窗口尚未同步的版本。最小化时宿主仍在维护副本。
export function useLocalCopies({ session, api, dirty, editable, draft, operation, shot, time, failure }: Options) {
  const [state, set] = useState<State>()
  const [error, fail] = useState("")
  // 标记后继续拖动或切镜也会改变恢复位置。没有未同步内容时，播放不触发写入。
  const shotId = dirty ? shot : ""
  const timeMs = dirty ? time : 0
  const copy = useMemo(() => ({ value: draft, shot: shotId, timeMs }), [draft, shotId, timeMs])
  const [stored, mark] = useState<typeof copy>()
  const [tick, retry] = useState(0)
  const [slot] = useState(() => crypto.randomUUID())
  const current = editable && state?.session === session.sessionId ? state : undefined
  const report = useEffectEvent(failure)
  const authorize = useEffectEvent(() => permission(api, session))
  const readOperation = useEffectEvent(operation)
  const { snapshot, sessionId } = session
  const generation = useRef(0)

  useEffect(() => {
    let live = true
    async function connect() {
      try {
        const grant = await authorize()
        if (!live || !grant.enabled) {
          return
        }
        const access = await accessKey(grant)
        const copies = await listCopies(access.bucket, slot)
        if (live) {
          set({ ...access, slot, copies, session: sessionId })
        }
      } catch (cause) {
        if (live) {
          if ([401, 403].includes(getApiErrorStatus(cause) ?? 0)) {
            report(cause)
          } else {
            fail("无法打开本地副本，请检查网络和浏览器存储权限")
          }
        }
      }
    }
    if (editable) {
      void connect()
    }
    return () => {
      live = false
    }
  }, [editable, sessionId, slot, tick])

  useEffect(() => {
    const version = ++generation.current
    if (!current) {
      return
    }
    async function write(access: State) {
      try {
        if (!dirty) {
          await discard(slot)
        } else {
          const row = await seal(access, slot, snapshot, { ...copy, operation: readOperation(), digest: snapshot.contentDigest })
          if (generation.current !== version) {
            return
          }
          await persist(row)
        }
        if (generation.current === version) {
          mark(dirty ? copy : undefined)
          fail("")
        }
      } catch {
        if (generation.current === version) {
          fail(dirty ? "本地副本保存失败，请检查存储空间并保持页面打开" : "本地副本清除失败，请重试")
        }
      }
    }
    void write(current)
  }, [dirty, copy, current, slot, snapshot])

  function refresh() {
    fail("")
    retry(n => n + 1)
  }

  return { current, error, refresh, backedUp: stored === copy, dirty }
}

type Recovery = { base: Draft; snapshot: Snapshot; value: Draft; shot: string; time: number; operation: string }

export function LocalCopies({ copies, session, api, disabled, recover, failure }: {
  copies: ReturnType<typeof useLocalCopies>; session: Session; api: EditorApi; disabled: boolean
  recover: (item: Recovery) => void; failure: (cause: unknown) => void
}) {
  const [deleting, ask] = useState("")
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const { current, refresh, dirty, backedUp } = copies
  const live = useRef(true)
  useEffect(() => {
    live.current = true
    return () => {
      live.current = false
    }
  }, [])
  const adopt = useRef(recover)
  useEffect(() => {
    adopt.current = recover
  }, [recover])

  async function act(copy: Copy, remove: boolean) {
    wait(true)
    fail("")
    try {
      if (remove) {
        await discard(copy.slot, copy.token)
        ask("")
        refresh()
        return
      }
      const grant = await permission(api, session)
      if (!grant.enabled || grant.bucket !== copy.bucket) {
        fail("恢复权限已变化，请重新打开工程")
        return
      }
      const key = await accessKey(grant)
      const path = "/documents/" + session.snapshot.documentId + "/revisions/" + copy.revision
      const snapshot = await api.get<Snapshot>(path, session)
      const base = await api.content(session, snapshot)
      const saved = await unseal(key, await loadCopy(copy), snapshot, base)
      if (live.current) {
        adopt.current({ base, snapshot, value: saved.value, shot: saved.shot, time: saved.timeMs, operation: saved.operation })
      }
    } catch (cause) {
      if ([401, 403].includes(getApiErrorStatus(cause) ?? 0)) {
        failure(cause)
      } else {
        fail(cause instanceof DOMException ? "无法解密本地副本，请核对原工程与账号" : getApiErrorMessage(cause))
      }
    } finally {
      wait(false)
    }
  }
  if (copies.error) {
    return (
      <div className="flex flex-wrap items-center gap-2 text-sm">
        <p role="alert">{copies.error}</p><Button variant="outline" onClick={refresh}>重试</Button>
      </div>
    )
  }
  if (!current) {
    return null
  }
  return (
    <details className="min-w-0 text-sm" open={current.copies.length > 0 && !dirty}>
      <summary className="cursor-pointer">
        {dirty ? backedUp ? "已加密保存在本机 · 未同步" : "正在保存本地副本…" : "本地恢复"}
        {current.copies.length > 0 && " · " + current.copies.length + " 份其他会话副本"}
      </summary>
      <div className="flex flex-col gap-2 p-1">
        <p className="text-muted-foreground">
          副本可在本机恢复 24 小时。载入后可比较或另存分支，原副本保留至手动清除或到期。
        </p>
        {error && <p role="alert">{error}</p>}
        {current.copies.map(copy => (
          <div key={copy.token} className="flex flex-wrap items-center gap-2">
            <span className="mr-auto">第 {copy.revision} 版 · {new Date(copy.modified).toLocaleString()}</span>
            {deleting === copy.token ? <>
              <span>清除后无法恢复此副本</span>
              <Button variant="ghost" disabled={busy} onClick={() => ask("")}>取消</Button>
              <Button variant="destructive" disabled={busy} onClick={() => act(copy, true)}>确认清除</Button>
            </> : <>
              <Button variant="outline" disabled={busy || disabled || dirty} onClick={() => act(copy, false)}>载入对照</Button>
              <Button variant="destructive-ghost" disabled={busy} onClick={() => ask(copy.token)}>清除</Button>
            </>}
          </div>
        ))}
        <Button variant="ghost" className="self-start" disabled={busy} onClick={refresh}>刷新副本</Button>
      </div>
    </details>
  )
}
