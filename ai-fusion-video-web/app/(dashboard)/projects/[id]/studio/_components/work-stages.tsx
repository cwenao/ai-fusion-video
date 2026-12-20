"use client"

import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Textarea } from "@/components/ui/textarea"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { ProjectMember } from "@/lib/api/project-members"
import { Picker } from "../production/_components/picker"
import { useMembers } from "../production/_components/selection-stage"
import { ScopeSummary, StageLog, TargetView } from "./work-summary"
import { labels, states, type Board, type Stage, type WorkProps } from "./workflow"

function StageActions({ stage, desk, policy, api, members, refresh }: WorkProps & {
  stage: Stage; members: ProjectMember[]; refresh: () => void
}) {
  const { step, subject, blocked } = stage
  const [owner, assign] = useState(step?.assignment.assigneeId ?? "")
  const [reviewer, select] = useState(step?.assignment.reviewerId ?? "")
  const [reason, write] = useState("")
  const [error, fail] = useState("")
  const [planId, choose] = useState("")
  const pending = useRef(new Map<string, string>())
  const [busy, wait] = useState(false)
  const plan = subject.startsWith("PLAN_")
  const paused = step?.state === "PAUSED"
  const awaiting = step?.state === "PENDING"
  const manual = plan || !!stage.current
  const canDecide = manual && awaiting && step.reviewByMe && policy.canManage
  const submit = manual && step?.assignedToMe && !awaiting && !paused
  const withdraw = manual && step?.assignedToMe && awaiting
  const options = (limit: number) => members.filter(m => m.enabled && m.role && m.role <= limit)
    .map(({ person }) => ({ value: String(person.userId), label: person.name + " · " + person.username }))
  const available = desk?.plans.filter(row => row.state === "PREVIEW" && row.mine) ?? []
  const selected = available.find(row => row.id === planId)
  const valid = !!reason.trim() && !busy
  async function act(action: string) {
    const target = action === "SUBMIT" ? (plan ? selected : stage.current) : step?.target
    const body = {
      subject, expected: step?.version ?? 0, reason, action,
      assignment: action === "ASSIGN" ? { assigneeId: owner, reviewerId: reviewer } : undefined,
      planId: plan && action === "SUBMIT" ? planId : undefined,
      digest: ["SUBMIT", "APPROVE", "RETURN"].includes(action) ? target?.digest : undefined,
    }
    const signature = JSON.stringify(body)
    const id = pending.current.get(signature) ?? crypto.randomUUID()
    pending.current.set(signature, id)
    fail("")
    wait(true)
    try {
      await api.post("/production/stages", body, undefined, id)
      pending.current.delete(signature)
      refresh()
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  if (!policy.canEdit || !policy.canManage && !submit && !withdraw) {
    return null
  }
  return (
    <div className="flex min-w-0 flex-col gap-3 p-1">
      {policy.canManage && !paused && (
        <div className="grid min-w-0 gap-3 sm:grid-cols-2">
          <label className="flex min-w-0 flex-col gap-2">负责人
            <Picker label="选择负责人" options={options(subject.startsWith("DELIVERY_") ? 2 : 3)}
              value={owner} change={assign} disabled={busy} />
          </label>
          <label className="flex min-w-0 flex-col gap-2">复核人
            <Picker label="选择复核人" options={options(2)} value={reviewer} change={select} disabled={busy} />
          </label>
        </div>
      )}
      {submit && plan && (
        <label className="flex min-w-0 flex-col gap-2">本页待送审计划
          <Picker label="选择本人预检的版本" options={available.map(row => ({
            value: row.id, label: "第 " + row.sequence + " 版 · " + row.digest.slice(0, 12),
          }))} value={planId} change={choose} disabled={busy} />
          {selected && <span className="whitespace-pre-wrap">{selected.body.request.prompt}</span>}
        </label>
      )}
      <label className="flex min-w-0 flex-col gap-2">{paused ? "纠正方案与放行理由" : "办理说明"}
        <Textarea maxLength={2000} disabled={busy} value={reason} onChange={event => write(event.target.value)} />
      </label>
      {subject === "SCRIPT" && !step && <p>首次分派将为全项目启用逐级审核。上游通过后才能修改下游正式稿、发单或交付。现有预检和签署需重做，启用后无法切回比对模式。</p>}
      {step?.state === "APPROVED" && <p>重新分派或送审会开启新一轮，下游需重新审核。</p>}
      <div className="flex flex-wrap gap-2">
        {policy.canManage && (paused ?
          <Button disabled={!valid} onClick={() => act("RELEASE")}>放行并继续返工</Button> :
          <Button variant="outline" disabled={!valid || !owner || !reviewer} onClick={() => act("ASSIGN")}>
            {step ? "重新分派" : subject === "SCRIPT" ? "启用并分派" : "确认分派"}
          </Button>)}
        {submit && <Button disabled={!valid || blocked || (plan ? !selected : !stage.ready)}
          onClick={() => act("SUBMIT")}>{step.returns ? "回复并送审" : "提交审核"}</Button>}
        {withdraw && <Button variant="outline" disabled={!valid} onClick={() => act("WITHDRAW")}>撤回送审</Button>}
        {canDecide && (
          <>
            <Button variant="destructive-ghost" disabled={!valid} onClick={() => act("RETURN")}>退回</Button>
            <Button disabled={!valid || blocked || stage.stale} onClick={() => act("APPROVE")}>批准此版</Button>
          </>
        )}
      </div>
      {error && <p role="alert" className="text-destructive">{error}</p>}
    </div>
  )
}

function StageList({ board, refresh, ...props }: WorkProps & { board: Board; refresh: () => void }) {
  const { members, error } = useMembers()
  const [mode, filter] = useState("全部")
  const name = (id: string) => members.find(m => String(m.person.userId) === id)?.person.name ?? "成员 " + id
  const rows = board.items.filter(row => (
    (board.enabled || row.subject === "SCRIPT") && (!props.desk || !row.current) &&
    (mode === "全部" || mode === "我负责" && row.step?.assignedToMe ||
      mode === "待我复核" && row.step?.reviewByMe && row.step.state === "PENDING" ||
      mode === "受阻" && (row.blocked || row.stale || row.step?.state === "PAUSED"))
  ))
  return (
    <div className="flex min-w-0 flex-col gap-3 py-2">
      <div className="flex flex-wrap items-center gap-2 p-1">
        {["全部", "我负责", "待我复核", "受阻"].map(label => (
          <Button variant={mode === label ? "secondary" : "ghost"} aria-pressed={mode === label}
            key={label} onClick={() => filter(label)}>{label}</Button>
        ))}
        <Button className="ml-auto" variant="outline" onClick={refresh}>刷新工序</Button>
      </div>
      {error && <p role="alert" className="text-destructive">{error}</p>}
      {!rows.length && <p className="text-muted-foreground">暂无符合条件的工序</p>}
      {rows.map(row => {
        const { step, subject } = row
        const [phase, id] = subject.split("_")
        const scope = id ? (phase === "PLAN" ? "场次 " : "分集 ") + id : ""
        return (
          <details open={props.focus === subject} className="min-w-0 border-t border-border/20 p-1 wrap-anywhere" key={subject}>
            <summary className="cursor-pointer py-2">
              {labels[phase]} {scope} · {step ? states[step.state] : "未分派"}
              {step && " · " + name(step.assignment.assigneeId)}
              {row.blocked ? " · 等待上游" : row.stale ? " · 待核对" : ""}
            </summary>
            <div className="flex min-w-0 flex-col gap-2">
              {step && (
                <>
                  <p>第 {step.cycle} 轮 · 退回 {step.returns} 次 · {name(step.assignment.reviewerId)} 复核</p>
                  <p className="whitespace-pre-wrap">{step.reason}</p>
                  {step.target && <TargetView target={step.target} title="送审版本" />}
                </>
              )}
              <ScopeSummary stage={row} />
              {phase === "EDIT" && <p>负责人在时间线提交清单，复核人核对后签署或退回。</p>}
              {phase === "DELIVERY" && <p>负责人导出母版，复核人核看核听后签收或退回。</p>}
              <StageActions {...props} stage={row} members={members} refresh={refresh} key={step?.version ?? 0} />
              {step && <StageLog api={props.api} name={name} stage={row} key={"log-" + step.version} />}
            </div>
          </details>
        )
      })}
    </div>
  )
}

export function WorkStages(props: WorkProps) {
  const { api, desk } = props
  const [board, show] = useState<Board>()
  const [error, fail] = useState("")
  const [tick, reset] = useState(0)
  const scene = desk?.scene.scene.id
  const episode = desk?.scene.episode.id
  const latest = [desk?.timelines[0], desk?.exports[0], desk?.plans[0]].map(row => row?.id + "/" + row?.state).join()
  const refresh = () => reset(n => n + 1)
  useEffect(() => {
    let live = true
    const path = "/production/stages" + (scene ? "?scene=" + scene + "&episode=" + episode : "")
    void api.get<Board>(path).then(result => {
      if (live) {
        show(result)
        fail("")
      }
    }).catch(cause => {
      if (live) {
        show(undefined)
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      live = false
    }
  }, [api, tick, scene, episode, latest])
  if (error) {
    return (
      <div className="flex flex-wrap items-center gap-2 p-1 text-sm">
        <p role="alert">{error}</p>
        <Button variant="outline" onClick={refresh}>重试</Button>
      </div>
    )
  }
  if (!board) {
    return <p role="status" className="text-sm">正在读取工序…</p>
  }
  if (!board.enabled && (desk || !props.policy.canManage)) {
    return null
  }
  return (
    <details open={board.items.some(row => row.subject === props.focus)} className="min-w-0 rounded-xl border border-border/30 bg-card p-4 text-sm">
      <summary className="cursor-pointer font-medium">
        {desk ? "场计划与本集交付审核" : "制作工序"} · {board.enabled ? "逐级审核中" : "未启用"}
      </summary>
      <StageList {...props} board={board} refresh={refresh} />
    </details>
  )
}
