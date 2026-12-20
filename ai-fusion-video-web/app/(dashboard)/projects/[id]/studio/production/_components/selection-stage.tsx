"use client"

import { useEffect, useState } from "react"
import { useParams } from "next/navigation"
import { Input } from "@/components/ui/input"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { projectMembersApi, type ProjectMember } from "@/lib/api/project-members"
import { Picker } from "./picker"
import { choiceRef, type Choice, type Props, type Step } from "./types"

const labels: Record<string, string> = {
  SUBMIT: "提交审定", APPROVE: "复核通过", ASSIGN: "分派", REPLY: "回复并送审", RETURN: "退回", RELEASE: "人工放行",
}

function History({ api, selection, name }: {
  api: Props["api"]; selection: string; name: (id: string) => string
}) {
  const [list, set] = useState<Step[]>([])
  const [more, next] = useState(true)
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  async function load() {
    wait(true)
    fail("")
    try {
      const cursor = list.length ? "?before=" + list.at(-1)!.stageVersion : ""
      const page = await api.get<{ items: Step[]; hasMore: boolean }>(`/selections/${selection}/history${cursor}`)
      set([...list, ...page.items])
      next(page.hasMore)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  return (
    <div className="flex min-w-0 flex-col items-start gap-2">
      {list.map(item => (
        <div className="flex min-w-0 flex-col gap-1 text-sm wrap-anywhere" key={item.stageVersion}>
          <p className="text-muted-foreground">
            第 {item.edition} 版 · {name(item.actorId)} · {labels[item.action]} · {new Date(item.at).toLocaleString()}
          </p>
          <p className="whitespace-pre-wrap">{item.reason}</p>
          {item.action === "ASSIGN" && <p>负责 {name(item.assigneeId!)} · 复核 {name(item.reviewerId!)}</p>}
          {item.action === "RETURN" && <p>第 {item.cycle} 轮 · 已退回 {item.returns} 次</p>}
        </div>
      ))}
      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
      {more && <Button variant="ghost" disabled={busy} onClick={load}>
        {busy ? "正在读取" : list.length ? "更早记录" : "查看审定记录"}
      </Button>}
    </div>
  )
}

export function useMembers() {
  const { id } = useParams<{ id: string }>()
  const [members, show] = useState<ProjectMember[]>([])
  const [error, fail] = useState("")
  useEffect(() => {
    const controller = new AbortController()
    async function load() {
      const list: ProjectMember[] = []
      let page = 1
      while (!controller.signal.aborted) {
        const batch = await projectMembersApi.list(Number(id), page++, controller.signal)
        list.push(...batch.list)
        if (list.length >= batch.total) {
          show(list)
          return
        }
      }
    }
    void load().catch(cause => {
      if (!controller.signal.aborted) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => controller.abort()
  }, [id])
  return { members, error }
}

export function SelectionStage({ item, step, api, manager, busy, send, members }: Pick<Props, "api" | "manager" | "busy" | "send"> & {
  item: Choice; step?: Step; members: ProjectMember[]
}) {
  const [owner, assign] = useState("")
  const [reviewer, select] = useState("")
  const [reason, write] = useState("")
  const mayAssign = manager && ["DRAFT", "PENDING", "RETURNED"].includes(item.state)
  const paused = step?.returns === 5
  const name = (id: string) => members.find(m => String(m.person.userId) === id)?.person.name ?? "成员 " + id
  const options = (limit: number) => members.filter(m => m.enabled && m.role && m.role <= limit)
    .map(({ person }) => ({ value: String(person.userId), label: person.name + " · " + person.username }))
  const action = {
    selection: choiceRef(item), stageVersion: step?.stageVersion ?? 0, reason, action: paused ? "RELEASE" : "ASSIGN",
    assignment: paused ? undefined : { assigneeId: owner, reviewerId: reviewer },
  }
  return (
    <div className="flex min-w-0 flex-col gap-2 text-sm wrap-anywhere">
      {step?.assigneeId && (
        <p>负责 {name(step.assigneeId)} · 复核 {name(step.reviewerId!)}</p>
      )}
      {step?.issueId && (
        <p className={paused ? "text-destructive" : "text-muted-foreground"}>
          第 {step.cycle} 轮 · 退回 {step.returns} 次 · {paused ? "已暂停送审和生成" :
            item.state === "PENDING" ? "已回应，待复核" : "待修改并回复"}
        </p>
      )}
      {mayAssign && (
        <details open={paused}>
          <summary className="cursor-pointer">{paused ? "人工放行" : "分派审定"}</summary>
          <div className="flex min-w-0 flex-col gap-3 p-1 pt-3">
            {!paused && (
              <div className="grid min-w-0 gap-3 sm:grid-cols-2">
                <label className="flex min-w-0 flex-col gap-2">负责人
                  <Picker label="选择负责人" options={options(3)} value={owner} change={assign} disabled={busy} />
                </label>
                <label className="flex min-w-0 flex-col gap-2">复核人
                  <Picker label="选择复核人" options={options(2)} value={reviewer} change={select} disabled={busy} />
                </label>
              </div>
            )}
            <label className="flex min-w-0 flex-col gap-2">{paused ? "放行理由" : "分派说明"}
              <Input disabled={busy} maxLength={2000} value={reason} onChange={event => write(event.target.value)} />
            </label>
            <div>
              <Button variant="outline" disabled={busy || !reason.trim() || !paused && (!owner || !reviewer)}
                onClick={() => send("/selection-stages", action)}>{paused ? "放行并开启新一轮" : "确认分派"}</Button>
            </div>
          </div>
        </details>
      )}
      {step && <History api={api} name={name} selection={item.id} />}
    </div>
  )
}
