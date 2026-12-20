"use client"

import { referenceRange } from "../production/_components/reference-clips"
import { useState } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { actions, changes, kinds, type Stage, type Step, type Target, type WorkProps } from "./workflow"

export function TargetView({ target, title }: { target: Target; title: string }) {
  return (
    <details className="min-w-0">
      <summary className="cursor-pointer py-1">{title} · {target.digest.slice(0, 12)}</summary>
      <div className="flex min-w-0 flex-col gap-2 p-1 text-xs text-muted-foreground wrap-anywhere">
        {target.upstream && <p>上游批准记录 {target.upstream}</p>}
        {target.entryId && <p>制作记录 {target.entryId}</p>}
        {Object.entries(target.refs).map(([type, rows]) => (
          <p key={type}>{kinds[type]} {rows.length} 项 · {rows.map(row => row.id + " v" + row.version).join("、")}</p>
        ))}
        <p>摘要 {target.digest}</p>
      </div>
    </details>
  )
}

export function ScopeSummary({ stage }: { stage: Stage }) {
  const plan = stage.plan
  const current = stage.current
  const differences = changes(stage)
  const request = plan?.request
  return (
    <>
      {stage.blocked && <p role="status">等待上游审核通过</p>}
      {current && (
        <>
          <p>{Object.entries(current.refs).map(([type, rows]) => kinds[type] + " " + rows.length).join(" · ")}</p>
          <TargetView target={current} title="当前版本" />
        </>
      )}
      {stage.stale && <p role="status" className="text-destructive">{current ?
        "送审内容已变化，请重新核对" : "原预检已失效或已使用"}</p>}
      {!!differences.length && (
        <details>
          <summary className="cursor-pointer">与送审版相比 · {differences.length} 处变化</summary>
          {differences.map(change => <p key={change} className="text-muted-foreground">{change}</p>)}
        </details>
      )}
      {plan && request && (
        <div className="flex min-w-0 flex-col gap-2 rounded-lg border border-border/20 bg-background/70 p-3">
          <p>{request.segment ? "补拍 " + request.segment.start + " – " + request.segment.end + " 帧" : "整场"}
            {" · "}{request.durationSeconds} 秒 · {request.resolution} · {request.aspectRatio}</p>
          <p>模型 {request.workflow.modelId} · 工作流版本 {request.workflow.workflowVersionId} · 种子 {request.seed}</p>
          <p>声音 · {request.soundIntent === "NATIVE" ? "原声" : request.soundIntent === "SEPARATE" ? "独立音轨" : "静音"}
            {" · "}{request.reviewModelId ? "审查模型 " + request.reviewModelId : "不审查"}</p>
          <p className="whitespace-pre-wrap">{request.prompt}</p>
          {plan.ports.map(port => {
            const input = request.inputs[port.order - 1]
            return (
              <div key={port.order}>
                <p>{port.order} · {input.usage} · {port.nodeId} / {port.inputName}
                  {referenceRange(port)}</p>
                <p className="text-xs text-muted-foreground">{input.media.sha256}</p>
              </div>
            )
          })}
          {plan.warnings.map(text => <p key={text}>{text}</p>)}
        </div>
      )}
    </>
  )
}

export function StageLog({ api, stage, name }: Pick<WorkProps, "api"> & { stage: Stage; name: (id: string) => string }) {
  const [rows, list] = useState<Step[]>([])
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const [more, next] = useState(true)
  async function load() {
    wait(true)
    fail("")
    try {
      const path = "/production/stages/" + stage.subject + "/history?before=" + (rows.at(-1)?.version ?? stage.step!.version + 1)
      const result = await api.get<{ items: Step[]; hasMore: boolean }>(path)
      list([...rows, ...result.items])
      next(result.hasMore)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  return (
    <div className="flex min-w-0 flex-col gap-2">
      {rows.map(row => (
        <div key={row.version} className="border-t border-border/20 py-2">
          <p className="text-muted-foreground">第 {row.cycle} 轮 · {name(row.actorId)} · {new Date(row.at).toLocaleString()}</p>
          <p className="whitespace-pre-wrap">{actions[row.action]} · {row.reason}</p>
          {row.action === "ASSIGN" && <p>{name(row.assignment.assigneeId)} 负责 · {name(row.assignment.reviewerId)} 复核</p>}
          {row.target && <TargetView target={row.target} title="关联版本" />}
        </div>
      ))}
      {error && <p role="alert" className="text-destructive">{error}</p>}
      {more && <Button className="self-start" variant="ghost" disabled={busy} onClick={load}>
        {busy ? "正在读取" : rows.length ? "更早记录" : "工序历史"}
      </Button>}
    </div>
  )
}
