"use client"

import { useEffect, useEffectEvent, useRef, useState } from "react"
import { TrumanView } from "./truman-view"
import { Textarea } from "@/components/ui/textarea"
import { Button } from "@/components/ui/button"
import { hasLink } from "@/lib/editor/draft-memory"
import { attachFrame } from "@/lib/editor/frame"
import { cameraSheet, crossesAxis, historyCamera, stageScene } from "@/lib/editor/staging"
import { DialogueEditor } from "./dialogue-editor"
import { TimingControl } from "./timing-control"
import { AgentCamera } from "./agent-camera"
import { PerformanceControls } from "./performance-controls"
import { Continuity } from "./continuity"
import { SavedPreviews } from "./saved-previews"
import { PrevisPackage } from "./previs-package"
import { FrameExports } from "./frame-exports"
import type { EditorApi } from "@/lib/api/production/editor"
import type { Position, Previs, Session } from "@/lib/editor/types"

interface Props {
  session: Session
  api: EditorApi
  saved: boolean
  fixed: boolean
  bundle: string
  draft: Previs
  editable: boolean
  shotId: string
  focus: (id: string) => void
  change: (draft: Previs) => void
}

function Stage({ bundle, editable, shotId, point, onMove, session, api, saved, durationMs, action }: Pick<Props,
  "bundle" | "editable" | "shotId" | "session" | "api" | "saved"> & {
  point: Position
  durationMs: number
  action: string
  onMove: (point: Position) => void
}) {
  const ref = useRef<HTMLDivElement>(null)
  const channel = useRef<ReturnType<typeof attachFrame> | null>(null)
  const [error, setError] = useState("")
  const [attempt, setAttempt] = useState(0)
  const start = useEffectEvent(() => point)
  const move = useEffectEvent(onMove)
  useEffect(() => {
    try {
      const frame = attachFrame(ref.current!, bundle, shotId, start(), editable, value => move(value),
        () => setError("白模视图连接中断，请检查预演服务或浏览器的三维加速"))
      channel.current = frame
      return () => {
        channel.current = null
        frame.dispose()
      }
    } catch (failure) {
      const handle = window.setTimeout(() => setError((failure as Error).message), 0)
      return () => clearTimeout(handle)
    }
  }, [bundle, shotId, editable, attempt])
  return (
    <>
      <div className="relative aspect-video overflow-hidden rounded-xl bg-muted">
        <div ref={ref} className="size-full" />
        {error && <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 p-4">
          <p role="alert">{error}</p>
          <Button variant="outline" onClick={() => {
            setError("")
            setAttempt(value => value + 1)
          }}>重载视图</Button>
        </div>}
      </div>
      {!session.grants.includes("scene.source") && (
        <SavedPreviews key={session.snapshot.revision + "/" + shotId} api={api} session={session} shotId={shotId} />
      )}
      {point.staging && !error && session.grants.includes("scene.source") && <FrameExports action={action} api={api} session={session} shotId={shotId}
        saved={saved} motion={!!point.staging.motion} durationMs={durationMs}
        capture={purpose => channel.current!.capture(purpose, point, durationMs, action)} />}
    </>
  )
}

export function PrevisView(props: Props) {
  const { draft, session, editable, change } = props
  const history = props.fixed && session.timing === "locked"
  const index = draft.shots.findIndex(row => row.shot.id === props.shotId)
  const camera = history ? historyCamera(draft, props.shotId) : undefined
  const [stage, select] = useState(history && !camera?.link)
  const [dialogue, openDialogue] = useState(camera?.primary === "dialogue" && session.grants.includes("scene.source"))
  const header = history && (
    <div className="flex min-w-0 flex-wrap items-center gap-2 text-sm">
      <span className="mr-auto">镜头 {index + 1} / {draft.shots.length} · {draft.shots[index].action.slice(0, 40)}</span>
      {camera?.primary === "unset" && <span className="text-muted-foreground">本镜未排机位</span>}
      <Button variant="outline" disabled={!index}
        onClick={() => props.focus(draft.shots[index - 1].shot.id)}>上一镜</Button>
      <Button variant="outline" disabled={index === draft.shots.length - 1}
        onClick={() => props.focus(draft.shots[index + 1].shot.id)}>下一镜</Button>
    </div>
  )
  const toggle = draft.sourceWindows && (!history || camera?.paired) && <Button variant="outline" aria-pressed={dialogue}
    onClick={() => openDialogue(!dialogue)}>{dialogue ? "返回分镜" : camera?.paired ? "本镜对白机位" : "对白排镜"}</Button>
  if (dialogue) {
    return (
      <>
        {header}
        <div className="flex flex-wrap items-center gap-2">{toggle}</div>
        <DialogueEditor draft={draft} session={session} saved={props.saved} editable={editable} change={change}
          initialMs={camera?.paired ? draft.shots[index].startMs : 0}
          back={id => {
            props.focus(id)
            select(true)
            openDialogue(false)
          }} />
      </>
    )
  }
  if (draft.truman && !session.grants.includes("scene.source")) {
    return (
      <>
        {header}
        {!history && (
          <div className="flex flex-wrap items-center gap-2">
            <span className="mr-auto text-sm">镜头 {index + 1} / {draft.shots.length}</span>
            <Button variant="outline" disabled={!index}
              onClick={() => props.focus(draft.shots[index - 1].shot.id)}>上一镜</Button>
            <Button variant="outline" disabled={index === draft.shots.length - 1}
              onClick={() => props.focus(draft.shots[index + 1].shot.id)}>下一镜</Button>
          </div>
        )}
        <p className="whitespace-pre-wrap wrap-anywhere text-sm">{draft.shots[index].action}</p>
        <SavedPreviews key={session.snapshot.revision + "/" + props.shotId} api={props.api}
          session={session} shotId={props.shotId} />
      </>
    )
  }
  if (!draft.truman) {
    return (
      <>
        {editable && !session.privateDraft && (
          <p className="text-xs text-muted-foreground">导入 Toonflow 场景，请先另存个人分支。</p>
        )}
        {header}
        {toggle && <div className="flex flex-wrap items-center gap-2">{toggle}</div>}
        <ShotView {...props} />
      </>
    )
  }
  return (
    <>
      {header}
      <div className="flex flex-wrap items-center gap-2">
        <Button variant={stage ? "ghost" : "secondary"} aria-pressed={!stage} onClick={() => select(false)}>
          {camera?.link ? "本镜场景机位" : "导入场景"}
        </Button>
        <Button variant={stage ? "secondary" : "ghost"} aria-pressed={stage} onClick={() => select(true)}>分镜排演</Button>
        {toggle}
      </div>
      {stage ? <ShotView {...props} /> : (
        <TrumanView key={session.snapshot.documentId} session={session} api={props.api} saved={props.saved}
          initialLink={camera?.link} bundle={props.bundle} world={draft.truman} shots={draft.shots}
          editable={editable} change={truman => change({ ...draft, truman })} />
      )}
    </>
  )
}

function ShotView({ bundle, draft, fixed, editable, shotId, focus, change, session, api, saved }: Props) {
  const { snapshot } = session
  const index = draft.shots.findIndex(row => row.shot.id === shotId)
  const current = draft.shots[index]
  const point = draft.positions[shotId]
  const crossing = crossesAxis(index > 0 ? draft.positions[draft.shots[index - 1].shot.id] : undefined, point)
  const planned = point.staging
  function download() {
    const sheet = cameraSheet(draft, snapshot.documentId, snapshot.revision, snapshot.contentDigest)
    const link = document.createElement("a")
    const url = URL.createObjectURL(new Blob([JSON.stringify(sheet, null, 2)], { type: "application/json" }))
    link.href = url
    link.download = `镜头表-${snapshot.subject.id}-v${snapshot.revision}.json`
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  }
  function position(value: Position) {
    change({ ...draft, positions: { ...draft.positions, [shotId]: value } })
  }
  return (
    <div className="grid min-w-0 gap-4 lg:grid-cols-[2fr_1fr]">
      <div className="flex min-w-0 flex-col gap-3">
        <Stage key={[shotId, point.yaw, planned?.view, planned?.extras, planned?.light, planned?.motion].join("/")} shotId={shotId}
          session={session} api={api} saved={saved} action={current.action} durationMs={current.endMs - current.startMs}
          point={point} editable={editable} bundle={bundle} onMove={position} />
        <div className="flex flex-wrap items-center gap-2">
          <span className="text-xs text-muted-foreground tabular-nums">位置 ({point.x}, {point.z}) · 朝向 {point.yaw}°</span>
          {editable && <Button variant="secondary" className="ml-auto"
            onClick={() => position({ ...point, yaw: point.yaw >= 180 ? -135 : point.yaw + 45 })}>转向 45°</Button>}
        </div>
      </div>
      <div className="flex min-w-0 flex-col gap-4 p-1">
        {(!fixed || session.timing !== "locked") && (
          <div className="flex items-center gap-2">
            <h3 className="font-medium">镜头 {index + 1} / {draft.shots.length}</h3>
            <Button variant="outline" className="ml-auto" disabled={!index}
              onClick={() => focus(draft.shots[index - 1].shot.id)}>上一镜</Button>
            <Button variant="outline" disabled={index === draft.shots.length - 1}
              onClick={() => focus(draft.shots[index + 1].shot.id)}>下一镜</Button>
          </div>
        )}
        <p className="text-xs text-muted-foreground">计划区间 {current.startMs / 1000} – {current.endMs / 1000} 秒 · {session.timing === "locked" ? "已锁时" : "自由试排"}</p>
        {editable && session.timing === "free" && (
          draft.coverage ?
            <p className="text-sm text-muted-foreground">调整时长前，请先在对白排镜中移除方案。</p> :
          draft.truman?.links?.some(link => link.shotId === shotId) ?
            <p className="text-sm text-muted-foreground">调整时长前，请在导入场景中解除此分镜的绑定。</p> :
            <TimingControl key={[shotId, current.startMs, current.endMs].join("/")} value={draft} index={index} change={change} />
        )}
        <label className="flex min-w-0 flex-col gap-2">
          镜头动作
          <Textarea value={current.action} aria-invalid={hasLink(current.action)} readOnly={!editable} maxLength={10000}
            onChange={event => change({ ...draft, shots: draft.shots.map((shot, i) =>
              i === index ? { ...shot, action: event.target.value } : shot) })} />
        </label>
        <div className="flex flex-wrap items-center gap-2">
          {editable && <Button variant="outline" disabled={Object.values(draft.positions).every(p => p.staging)}
            onClick={() => change(stageScene(draft))}>补齐机位</Button>}
          {session.grants.includes("scene.source") && (
            <Button variant="outline" disabled={!saved || !Object.values(draft.positions).every(p => p.staging)}
              onClick={download}>导出镜头表</Button>
          )}
        </div>
        {planned && (
          <>
            <p className="text-sm">已排机位 {planned.view * 30}° · 群演 {planned.extras} 人</p>
            {editable && (
              <div className="flex flex-wrap gap-2">
                <Button variant="secondary" onClick={() => position({
                  ...point, staging: { ...planned, view: (planned.view + 1) % 12 },
                })}>转机位 30°</Button>
                <Button variant="outline" disabled={planned.extras >= 8} onClick={() => position({
                  ...point, staging: { ...planned, extras: planned.extras + 1 },
                })}>加一人</Button>
                <Button variant="outline" disabled={!planned.extras} onClick={() => position({
                  ...point, staging: { ...planned, extras: planned.extras - 1 },
                })}>减一人</Button>
              </div>
            )}
            <PerformanceControls staging={planned} editable={editable}
              update={staging => position({ ...point, staging })} />
            {editable && saved && !session.privateDraft && (
              <AgentCamera key={[session.sessionId, snapshot.revision, shotId].join("/")}
                api={api} session={session} shotId={shotId} staging={planned}
                apply={staging => position({ ...point, staging })} />
            )}
            {crossing && (
              <div role="status" className="flex flex-wrap items-center gap-2 text-sm">
                与上一镜分处舞台横轴两侧
                {editable && <Button variant="outline" onClick={() => position({
                  ...point, staging: { ...planned, view: (18 - planned.view) % 12 },
                })}>切回同侧</Button>}
              </div>
            )}
          </>
        )}
        {saved && editable && <PrevisPackage key={snapshot.documentId + "/" + snapshot.revision}
          api={api} session={session} draft={draft} />}
        {saved && !fixed && <Continuity key={snapshot.revision} api={api} session={session} draft={draft} focus={focus} />}
        {editable && <p className="text-xs text-muted-foreground">拖动白模调整站位。{draft.coverage?.mode === "free" ?
          "自由排镜仅供对照，请在对白排镜中按原镜锁时或移除方案后再送审。" :
          session.timing === "free" ? "送审范围包括动作和时长。" : "送审时仅提交镜头动作。"}</p>}
      </div>
    </div>
  )
}
