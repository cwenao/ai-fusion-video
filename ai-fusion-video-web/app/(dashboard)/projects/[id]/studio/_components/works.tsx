"use client"

import { useEffect, useState } from "react"
import { Button } from "@/components/ui/button"
import type { useEditorHost } from "@/components/editor-host/editor-host"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { DocumentInfo, Installation, Proposal } from "@/lib/editor/types"
import { editorNames } from "@/lib/editor/names"
import { StorageUsage } from "./storage-usage"
import { ProposalReview } from "./proposal-review"

type Host = NonNullable<ReturnType<typeof useEditorHost>>
type Page<T> = { items: T[]; cursor: string; hasMore: boolean }
type Entry = DocumentInfo | Proposal

const status = {
  SUBMITTED: "待审", APPROVED: "已批准", RETURNED: "已退回", WITHDRAWN: "已撤回",
  STALE: "已失效", APPLIED: "已应用",
}

function History({ host, item }: { host: Host; item: DocumentInfo }) {
  const [revisions, setRevisions] = useState<number[]>([])
  const [error, setError] = useState("")
  const [more, setMore] = useState(true)
  async function load() {
    try {
      const after = revisions.length ? "?after=" + revisions[revisions.length - 1] : ""
      const page = await host.api.get<Page<{ revision: number }>>(`/documents/${item.documentId}/revisions${after}`)
      setMore(page.hasMore)
      setRevisions([...revisions, ...page.items.map(row => row.revision)])
      setError("")
    } catch (cause) {
      setError(getApiErrorMessage(cause))
    }
  }
  return (
    <div className="flex flex-wrap items-center gap-2">
      {revisions.map(revision => (
        <Button variant="secondary" key={revision} disabled={host.busy}
          onClick={() => host.open({ ...item, revision })}>查看第 {revision} 版</Button>
      ))}
      {more && <Button variant="ghost" onClick={load}>{revisions.length ? "加载更多" : "版本历史"}</Button>}
      {error && <p role="alert">{error}</p>}
    </div>
  )
}

export function Works({ host, policy }: { host: Host; policy: Installation }) {
  const [review, setReview] = useState(false)
  const [selection, select] = useState<Proposal>()
  const [rows, setRows] = useState<Page<Entry>>()
  const [cursor, setCursor] = useState("")
  const [error, setError] = useState("")
  const [refresh, request] = useState(0)
  const { api } = host
  useEffect(() => {
    let live = true
    const path = review ? "/editor-proposals" : "/documents"
    void api.get<Page<Entry>>(path + (cursor ? "?after=" + cursor : "")).then(page => {
      if (live) {
        setRows(page)
        setError("")
      }
    }).catch(cause => {
      if (live) {
        setError(getApiErrorMessage(cause))
      }
    })
    return () => {
      live = false
    }
  }, [api, review, refresh, cursor])
  function reload(toReview: boolean) {
    setReview(toReview)
    setRows(undefined)
    setCursor("")
    request(n => n + 1)
  }
  return (
    <section className="flex min-w-0 flex-col gap-4">
      <div className="flex flex-wrap gap-2">
        <Button variant={review ? "ghost" : "secondary"} aria-pressed={!review} onClick={() => reload(false)}>工程</Button>
        <Button variant={review ? "secondary" : "ghost"} aria-pressed={review} onClick={() => reload(true)}>送审提案</Button>
        <Button className="ml-auto" variant="outline" onClick={() => reload(review)}>刷新</Button>
      </div>
      {policy.canManage && <StorageUsage api={api} refresh={refresh} />}
      {error ? <p role="alert">{error}</p> : !rows ? <p>正在加载</p> : !rows.items.length ?
        <p className="text-muted-foreground">{review ? "暂无提案" : "暂无工程，请从剧本、分镜或资产页打开编辑器。"}</p> : (
          <ul className="divide-y divide-border/20 rounded-xl border border-border/30 bg-card/50 px-4 backdrop-blur-sm">
            {rows.items.map(item => {
              const proposal = "proposalId" in item
              const target = proposal ? item.targets[0] : item.subject
              return (
                <li key={proposal ? item.proposalId : item.documentId} className="flex flex-wrap items-center gap-3 py-4">
                  <div className="flex min-w-0 flex-col gap-1 sm:min-w-64">
                    <strong>
                      {proposal ? item.kind === "writing.change" ? "剧本修订" : "场次预演" : editorNames[item.editorId]} · {target.id}
                      {item.timing === "free" && " · 自由试排"}
                      {!proposal && item.branch && (item.privateDraft ? " · 个人分支" : " · 项目副本")}
                    </strong>
                    <span className="text-xs text-muted-foreground">
                      {proposal ? `第 ${item.revision} 版 · ${status[item.status]}` :
                        `第 ${item.headRevision} 版 · ${new Date(item.updatedAt).toLocaleString()}`}
                    </span>
                  </div>
                  {proposal ? (
                    <>
                      <Button variant="outline" onClick={() => select(item)}>查看差异</Button>
                      <Button variant="ghost" disabled={host.busy} onClick={() => host.open({
                        entry: "review", subject: target, documentId: item.documentId, revision: item.revision, timing: item.timing,
                      })}>查看送审版</Button>
                    </>
                  ) : (
                    <>
                      <Button variant="outline" disabled={host.busy} onClick={() => host.open(item)}>打开</Button>
                      <History host={host} item={item} />
                    </>
                  )}
                </li>
              )
            })}
          </ul>
        )}
      <div className="flex gap-2">
        {cursor && <Button variant="ghost" onClick={() => setCursor("")}>回到首页</Button>}
        {rows?.hasMore && <Button variant="outline" onClick={() => setCursor(rows.cursor)}>下一页</Button>}
      </div>
      {selection && <ProposalReview locate={shotId => {
        const { documentId, revision, targets, timing } = selection
        select(undefined)
        void host.open({ entry: "review", documentId, revision, timing, subject: targets[0], shotId })
      }} proposal={selection} api={api} policy={policy} close={() => {
        select(undefined)
        request(n => n + 1)
      }} />}
    </section>
  )
}
