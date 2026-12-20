"use client"

import { useState } from "react"
import { useEditorHost } from "@/components/editor-host/editor-host"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { SelectionStage, useMembers } from "./selection-stage"
import { ReviewPart } from "./review-part"
import { StillPreview, StillSelection } from "./still-selection"
import { panel, choiceRef, stateName, type FrameAnchor, type Choice, type Props } from "./types"

const controls: Record<string, string[]> = {
  DRAFT: ["SUBMIT"], PENDING: ["APPROVE", "RETURN"], APPROVED: ["LOCK", "REOPEN"], LOCKED: ["UNLOCK"],
}
const titles: Record<string, string> = {
  SUBMIT: "送审", APPROVE: "通过", RETURN: "退回", LOCK: "锁定", REOPEN: "重开", UNLOCK: "解锁",
}

function Review({ current, api, data, send, busy, edit, manager }: Props & { current: Choice }) {
  const [reason, write] = useState("")
  const [anchor, mark] = useState<FrameAnchor>()
  const host = useEditorHost()
  const { feedback } = current
  const step = data.stages[current.body.shot.id]
  const assigned = !!step?.assigneeId
  const pending = current.state === "PENDING" && manager && (!assigned || step.reviewByMe)
  const reply = !!step?.issueId
  const scene = data.scene.scene
  const actions = controls[current.state]?.filter(action => {
    if (action === "SUBMIT") {
      return edit && step?.returns !== 5 && (!assigned || step.assignedToMe)
    }
    return current.state === "PENDING" ? pending : manager
  })
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <p className="text-sm">第 {current.sequence} 版 · {stateName(current.state)} · {current.body.audioPolicy === "SEPARATE_TRACK" ? "独立音轨" : "保留原声"}</p>
      {current.body.still && <StillPreview still={current.body.still} />}
      {feedback && (
        <div className="flex min-w-0 flex-col gap-2 text-sm">
          <p className="whitespace-pre-wrap break-words">退回意见{!reply && step?.action === "APPROVE" ? "（已复核）" : ""} · {feedback.reason}</p>
          {host?.catalog.some(d => d.editorId === "fusion.previs") && (
            <div>
              <Button variant="outline" disabled={host.busy} onClick={() => host.open({
                entry: "review", subject: { kind: "storyboardScene", ...scene }, shotId: current.body.shot.id,
              })}>打开当前预演</Button>
            </div>
          )}
        </div>
      )}
      {current.body.parts.map(({ partOrder }) => (
        <ReviewPart key={partOrder} api={api} order={partOrder} selection={current.id}
          issue={feedback?.anchor?.partOrder === partOrder ? feedback.anchor.frame : undefined}
          mark={pending && !busy ? mark : undefined} />
      ))}
      {pending && anchor && (
        <div className="flex flex-wrap items-center gap-2 text-sm">
          退回将定位到片段 {anchor.partOrder} · 帧 {anchor.frame}
          <Button variant="ghost" disabled={busy} onClick={() => mark(undefined)}>清除定位</Button>
        </div>
      )}
      {actions?.length > 0 && (
        <div className="flex flex-wrap items-center gap-2">
          <Input aria-label="审定意见" className="min-w-0 grow basis-56" value={reason} maxLength={2000}
            placeholder={current.state === "DRAFT" && reply ? "说明本版如何修改" : "填写审定意见"} disabled={busy} onChange={event => write(event.target.value)} />
          {actions.map(action => (
            <Button key={action} disabled={busy || !reason.trim() || (action === "APPROVE" && !!anchor)}
              variant={action === "RETURN" || action === "REOPEN" ? "outline" : "secondary"}
              onClick={() => send("/selection-reviews", { subject: choiceRef(current), action, reason, anchor, stageVersion: step?.stageVersion ?? 0 },
                () => {
                  write("")
                  mark(undefined)
                })}>{reply && action === "SUBMIT" ? "回复并送审" : titles[action]}</Button>
          ))}
        </div>
      )}
    </div>
  )
}

export function ReviewDesk(props: Props & { focus?: string }) {
  const { scene, selections, stages } = props.data
  const { members, error } = useMembers()
  const [filter, choose] = useState(props.focus ? "focus" : "all")
  const rows = scene.shots.map(({ shot }, index) => ({
    shot, index, step: stages[shot.id], versions: selections.filter(s => s.body.shot.id === shot.id),
  })).filter(({ shot, versions, step }) => {
    if (filter === "focus") {
      return shot.id === props.focus
    }
    if (filter === "mine") {
      return step?.returns !== 5 && (versions[0]?.state === "PENDING" ? step?.reviewByMe : step?.assignedToMe)
    }
    return filter === "all" || step?.returns === 5
  })
  return (
    <section className={panel}>
      <h3 className="font-medium">镜头审定</h3>
      <div className="flex flex-wrap items-center gap-2">
        {props.focus && (
          <Button variant={filter === "focus" ? "secondary" : "ghost"} aria-pressed={filter === "focus"}
            onClick={() => choose("focus")}>待办镜头</Button>
        )}
        {Object.entries({ all: "全部", mine: "我的待办", paused: "已暂停" }).map(([value, name]) => (
          <Button key={value} variant={filter === value ? "secondary" : "ghost"} aria-pressed={filter === value}
            onClick={() => choose(value)}>{name}</Button>
        ))}
      </div>
      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
      {!rows.length && <p className="text-sm text-muted-foreground">暂无符合条件的镜头</p>}
      <ol className="divide-y divide-border/20">
        {rows.map(({ shot, index, versions, step }) => {
          return (
            <li key={shot.id} className="grid min-w-0 gap-4 py-4 md:grid-cols-[1fr_2fr]">
              <h4 className="break-words text-sm font-medium">镜 {index + 1} · {scene.actions[index] || "—"}</h4>
              <div className="flex min-w-0 flex-col gap-4">
                {versions.length > 0 && <SelectionStage key={versions[0].id + "/" + step?.stageVersion}
                  item={versions[0]} step={step} members={members} {...props} />}
                {versions.length ? versions.map(row => <Review key={row.id + "/" + row.revision} current={row} {...props} />) :
                  <p className="text-sm text-muted-foreground">尚未选片</p>}
                {props.edit && !versions.some(item => item.state === "LOCKED") && (
                  <StillSelection key={versions[0]?.sequence ?? 0} shot={scene.shots[index]}
                    base={versions[0]?.sequence ?? 0} media={props.media} send={props.send} busy={props.busy} />
                )}
              </div>
            </li>
          )
        })}
      </ol>
    </section>
  )
}
