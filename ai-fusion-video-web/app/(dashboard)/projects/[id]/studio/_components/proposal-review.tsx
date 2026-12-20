"use client"

import { useEffect, useState } from "react"
import { Button } from "@/components/ui/button"
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog"
import { Textarea } from "@/components/ui/textarea"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"
import { windowTitle } from "@/features/writing/window-picker"
import type { DialogueWindow, Installation, Proposal, Ref } from "@/lib/editor/types"
import { useAuthStore } from "@/lib/store/auth-store"

type Difference = {
  edits: { shot: Ref; before: string; after: string; beforeMs?: number; afterMs?: number }[]
  script?: {
    reason: string
    edits: { line: number; label: string; before: string; after: string; comment?: string; window?: DialogueWindow }[]
    impacts: { episodeId: string; episodeNumber: number; shots: number; version?: number }[]
  }
}
type Stage = { stateVersion: number; paused: boolean; returns: number }

export function ProposalReview({ proposal, api, policy, close, locate }: {
  locate: (shot: string) => void
  proposal: Proposal; api: EditorApi; policy: Installation; close: () => void
}) {
  const author = useAuthStore(state => String(state.user?.id) === proposal.authorId)
  const [diff, setDiff] = useState<Difference>()
  const [stage, setStage] = useState<Stage>()
  const [reason, setReason] = useState("")
  const [pending, setPending] = useState(false)
  const [error, setError] = useState("")
  const path = "/editor-proposals/" + proposal.proposalId
  const script = proposal.kind === "writing.change"
  const stagePath = (script ? "/writing-stages/" : "/previs-stages/") + proposal.targets[0].id
  const manager = policy.canManage && policy.canEdit
  const submitted = proposal.status === "SUBMITTED"
  const canDecide = submitted && (manager || author && policy.canEdit)
  useEffect(() => {
    void Promise.all([api.get<Difference>(path + "/diff"), api.get<Stage>(stagePath)]).then(([view, stage]) => {
      setDiff(view)
      setStage(stage)
    }).catch(cause => setError(getApiErrorMessage(cause)))
  }, [api, path, stagePath])

  async function perform(action: string) {
    setPending(true)
    try {
      const version = { expectedDigest: proposal.changeDigest, stateVersion: proposal.stateVersion }
      if (action === "APPLY") {
        await api.post(path + "/apply", { ...version, expectedTargets: proposal.targets })
      } else if (action === "RELEASE") {
        await api.post(stagePath + "/release", { stateVersion: stage!.stateVersion, reason })
      } else {
        await api.post(path + "/decisions", { ...version, decision: action, reason })
      }
      close()
    } catch (cause) {
      setError(getApiErrorMessage(cause))
    } finally {
      setPending(false)
    }
  }
  const disabled = !reason.trim() || pending
  return (
    <Dialog open onOpenChange={open => {
      if (!open && !pending) {
        close()
      }
    }}>
      <DialogContent className="flex max-h-[calc(100vh-2rem)] flex-col overflow-hidden sm:max-w-2xl">
        <DialogHeader className="shrink-0">
          <DialogTitle>{script ? "剧本修订" : "预演提案"} · 第 {proposal.revision} 版</DialogTitle>
        </DialogHeader>
        <div className="min-h-0 overflow-y-auto">
          <div className="flex min-w-0 flex-col gap-4 p-2">
            {error && <p role="alert" className="text-destructive">{error}</p>}
            {!diff && !error && <p>正在核对差异</p>}
            {diff?.script && <>
              <p className="whitespace-pre-wrap wrap-anywhere">修订理由 · {diff.script.reason}</p>
              {diff.script.edits.map(edit => (
                <section key={edit.line} className="flex flex-col gap-2 whitespace-pre-wrap wrap-anywhere">
                  <h3 className="font-medium">{edit.line >= 0 && (edit.line + 1) + " · "}{edit.label}</h3>
                  <del className="text-muted-foreground">{edit.before || "—"}</del>
                  <p>{edit.after || "—"}</p>
                  {edit.window && <p className="text-sm">关联时段 · {windowTitle(edit.window)}</p>}
                  {edit.comment && <p className="text-sm text-muted-foreground">批注 · {edit.comment}</p>}
                </section>
              ))}
              <div className="flex flex-col gap-2 text-sm">
                <h3 className="font-medium">关联分镜</h3>
                {diff.script.impacts.length === 0 ? <p>暂无关联分集</p> :
                  diff.script.impacts.map(item => (
                    <p key={item.episodeId}>第 {item.episodeNumber} 集 · {item.shots} 镜需复核{item.version !== undefined && " · v" + item.version}</p>
                  ))}
                <p className="text-muted-foreground">应用后只更新剧本场次，保留现有分镜。</p>
              </div>
            </>}
            {diff?.edits.map(edit => (
              <section key={edit.shot.id} className="flex flex-col gap-2 wrap-anywhere">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h3 className="font-medium">镜头 {edit.shot.id}</h3>
                  <Button variant="outline" disabled={pending} onClick={() => locate(edit.shot.id)}>定位到送审镜头</Button>
                </div>
                {edit.beforeMs !== undefined && edit.afterMs !== undefined &&
                  <p>时长 {edit.beforeMs / 1000} 秒 → {edit.afterMs / 1000} 秒</p>}
                {edit.before !== edit.after && <del className="text-muted-foreground">{edit.before}</del>}
                <p>{edit.after}</p>
              </section>
            ))}
            {proposal.reason && <p className="wrap-anywhere">审核意见 · {proposal.reason}</p>}
            {stage?.paused && <p>本场已连续退回五次，等待项目负责人放行。</p>}
            {(canDecide || stage?.paused && manager) && (
              <label className="flex min-w-0 flex-col gap-2">
                {stage?.paused ? "处理原因" : "审核意见"}
                <Textarea value={reason} required maxLength={2000} disabled={pending}
                  onChange={event => setReason(event.target.value)} />
              </label>
            )}
          </div>
        </div>
        {diff && stage && <div className="flex shrink-0 flex-wrap justify-end gap-2">
          {author && submitted && policy.canEdit &&
            <Button variant="outline" onClick={() => perform("WITHDRAW")} disabled={disabled}>撤回</Button>}
          {manager && (stage.paused ?
            <Button disabled={disabled} onClick={() => perform("RELEASE")}>放行工序</Button> :
            submitted ? <>
              <Button variant="outline" disabled={disabled} onClick={() => perform("RETURN")}>退回</Button>
              <Button disabled={disabled} onClick={() => perform("APPROVE")}>批准</Button>
            </> : proposal.status === "APPROVED" &&
              <Button disabled={pending} onClick={() => perform("APPLY")}>{script ? "应用到剧本" : "应用到分镜"}</Button>)}
        </div>}
      </DialogContent>
    </Dialog>
  )
}
