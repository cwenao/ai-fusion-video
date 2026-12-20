"use client"

import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { http } from "@/lib/api/client"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { useAuthStore } from "@/lib/store/auth-store"

const path = "/api/ai/device-groups"
type Summary = { groups: Record<string, boolean> }
type Detail = Summary & {
  group: string
  apis: number[]
  version: string
  external: boolean
  jobs: {
    jobId: string
    kind: "GENERATION" | "COMFY_TEST"
    state: string
    phase: string
    apiId: number
    permit: boolean
    owner?: string
    epoch: number
    attempt?: string
    remote?: string
    revision: number
    heartbeatAt?: string
    leaseUntil?: string
    elapsedSeconds: number
  }[]
  hasMore: boolean
  confirmations: { jobId: string; admin: number; note: string; at: string }[]
  events: {
    decision: { hold: boolean; reason: string }
    admin: number
    at: string
    apis: number[]
  }[]
}

const states: Record<string, string> = {
  QUEUED: "排队", READY: "待领取", RUNNING: "处理中", WAITING: "等待调度",
  UNKNOWN_SUBMISSION: "受理待核对", NEEDS_REVIEW: "等待复核",
}
function stamp(time?: string) {
  return time ? new Date(time).toLocaleString() : "—"
}

function Occupancy({ data, refresh }: { data: Detail; refresh: () => void }) {
  const [reason, write] = useState("")
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const pending = useRef(new Map<string, string>())
  async function confirm() {
    wait(true)
    fail("")
    const evidence = reason.trim()
    const requestId = pending.current.get(evidence) ?? crypto.randomUUID()
    pending.current.set(evidence, requestId)
    try {
      await http.post(path + "/external", {
        group: data.group, expected: data.version, hold: !data.external, reason: evidence, requestId,
      })
      refresh()
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }

  return (
    <div className="flex min-w-0 flex-col gap-2 border-t border-border/20 pt-4">
      <strong>外部占用 · {data.external ? "已登记" : "未登记"}</strong>
      <p className="text-muted-foreground">{data.external ?
        "请确认外部任务已结束。解除后仍有任务占用或受理待核对时，新任务继续等待。" :
        "登记后，同组新生成任务和工作流试跑将等待。已受理的任务继续执行。"}</p>
      <label className="flex min-w-0 flex-col gap-2">
        {data.external ? "解除依据" : "占用原因"}
        <Input disabled={busy} maxLength={500} value={reason} onChange={e => write(e.target.value)} />
      </label>
      <Button variant="outline" className="self-start" disabled={busy || !reason.trim()} onClick={confirm}>
        {busy ? "正在提交" : data.external ? "解除外部占用" : "登记外部占用"}
      </Button>
      {error && <p role="alert" className="text-destructive">{error}</p>}
      {data.events.length > 0 && <details>
        <summary className="cursor-pointer py-2">最近登记与解除记录</summary>
        <ol className="divide-y divide-border/20">
          {data.events.map(item => (
            <li key={item.at} className="py-2 wrap-anywhere">
              <p>{stamp(item.at)} · 管理员 {item.admin} · {item.decision.hold ? "登记" : "解除"} · 接口 {item.apis.join("、")}</p>
              <p className="text-muted-foreground">{item.decision.reason}</p>
            </li>
          ))}
        </ol>
      </details>}
    </div>
  )
}

function ResolveAttempt({ job, group, reload }: { job: Detail["jobs"][number]; group: string; reload: () => void }) {
  const [note, write] = useState("")
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const pending = useRef(new Map<string, string>())
  async function confirm() {
    const reason = note.trim()
    const requestId = pending.current.get(reason) ?? crypto.randomUUID()
    pending.current.set(reason, requestId)
    wait(true)
    fail("")
    try {
      await http.post(path + "/confirm", {
        group, requestId, reason, kind: job.kind, jobId: job.jobId, revision: job.revision,
        attempt: job.attempt, remote: job.remote,
      })
      reload()
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  return (
    <details className="min-w-0">
      <summary className="cursor-pointer py-2 font-medium">核实远端占用</summary>
      <div className="flex min-w-0 flex-col gap-2 p-1">
        <p>确认此尝试在远端已结束或未受理后，解除本次占用。原任务继续保留未知状态，后续可按原回执核对。</p>
        <label className="flex min-w-0 flex-col gap-2">
          核对依据
          <Input maxLength={500} value={note} disabled={busy} onChange={e => write(e.target.value)} />
        </label>
        <Button variant="outline" className="self-start" disabled={busy || !note.trim()} onClick={confirm}>
          {busy ? "正在提交" : "确认已无占用"}
        </Button>
        {error && <p role="alert" className="text-destructive">{error}</p>}
      </div>
    </details>
  )
}

function Board() {
  const [group, select] = useState("")
  const [page, move] = useState(1)
  const [tick, update] = useState(0)
  const [data, show] = useState<Summary | Detail>()
  const [error, fail] = useState("")
  useEffect(() => {
    const controller = new AbortController()
    void http.get<never, Summary | Detail>(path, { params: { group, page }, signal: controller.signal })
      .then(value => {
        if (!controller.signal.aborted) {
          show(value)
        }
      }).catch(cause => {
        if (!controller.signal.aborted) {
          fail(getApiErrorMessage(cause))
        }
      })
    return () => controller.abort()
  }, [group, page, tick])
  function load(target: string, next: number) {
    fail("")
    show(undefined)
    select(target)
    move(next)
    update(value => value + 1)
  }
  const detail = data && "jobs" in data ? data : undefined
  return (
    <div className="flex min-w-0 flex-col gap-4 p-1 pt-4 text-sm">
      <div className="flex flex-wrap items-center gap-2">
        {data && Object.entries(data.groups).map(([name, held]) => (
          <Button key={name} variant={group === name ? "secondary" : "ghost"} aria-pressed={group === name}
            onClick={() => load(name, 1)}>{name} · {held ? "占用" : "无占用记录"}</Button>
        ))}
        <Button className="ml-auto" variant="outline" onClick={() => load(group, page)}>刷新</Button>
      </div>
      {error ? <p role="alert" className="text-destructive">{error}</p> : !data ? <p role="status">正在读取队列…</p> :
        !Object.keys(data.groups).length ? <p>尚未配置设备组</p> : !detail && <p>选择设备组查看任务与外部占用。</p>}
      {detail && <>
        <h3 className="font-medium">{detail.group} · 接口 {detail.apis.join("、")}</h3>
        {!detail.jobs.length && <p>本页暂无待处理任务</p>}
        <ol className="divide-y divide-border/20">
          {detail.jobs.map(job => (
            <li key={job.kind + job.jobId} className="flex min-w-0 flex-col gap-1 py-3 wrap-anywhere">
              <strong>{job.kind === "GENERATION" ? "模型生成" : "工作流试跑"} · 接口 {job.apiId} · {states[job.state]}
                {job.permit && " · 持有许可"} · 已提交 {job.elapsedSeconds} 秒</strong>
              <p>领取实例 {job.owner || "—"} · 租约代数 {job.epoch}</p>
              <p>最近领取或续租 {stamp(job.heartbeatAt)} · 租约截止 {stamp(job.leaseUntil)}</p>
              <p className="text-muted-foreground">任务 {job.jobId} · v{job.revision} · 尝试 {job.attempt || "—"}</p>
              <p className="text-muted-foreground">远端任务 {job.remote || "—"}</p>
              {job.state === "UNKNOWN_SUBMISSION" && <p>请核对原任务回执，确认前同组新任务将继续等待。</p>}
              {job.state === "UNKNOWN_SUBMISSION" && !job.permit && !job.leaseUntil &&
                (job.kind === "COMFY_TEST" || job.phase === "FINISHED") &&
                <ResolveAttempt key={job.revision} job={job} group={group} reload={() => load(group, page)} />}
            </li>
          ))}
        </ol>
        {(page > 1 || detail.hasMore) && <div className="flex flex-wrap gap-2">
          <Button variant="ghost" disabled={page === 1} onClick={() => load(group, page - 1)}>上一页</Button>
          <Button variant="ghost" disabled={!detail.hasMore} onClick={() => load(group, page + 1)}>下一页</Button>
        </div>}
        {detail.confirmations.length > 0 && <details>
          <summary className="cursor-pointer font-medium">最近核实记录</summary>
          <ol className="divide-y divide-border/20">
            {detail.confirmations.map(item => <li key={item.at} className="py-2 wrap-anywhere">
              <p>{stamp(item.at)} · 管理员 {item.admin} · 任务 {item.jobId}</p>
              <p className="text-muted-foreground">{item.note}</p>
            </li>)}
          </ol>
        </details>}
        <Occupancy key={detail.group + detail.version} data={detail} refresh={() => load(group, page)} />
      </>}
    </div>
  )
}

export function DeviceQueues() {
  const user = useAuthStore(state => state.user)
  const [open, toggle] = useState(false)
  if (!user?.roles?.includes("admin")) {
    return null
  }
  return (
    <details className="mb-6 min-w-0 rounded-xl border border-border/30 bg-card p-4"
      onToggle={event => toggle(event.currentTarget.open)}>
      <summary className="cursor-pointer font-medium">设备队列</summary>
      {open && <Board key={user.id} />}
    </details>
  )
}
