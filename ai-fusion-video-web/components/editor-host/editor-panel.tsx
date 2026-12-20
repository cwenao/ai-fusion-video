"use client"

import { lazy, Suspense, useMemo, useEffect, useLayoutEffect, useEffectEvent, useRef, useState } from "react"
import { toast } from "sonner"
import { Button } from "@/components/ui/button"
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog"
import { ClientErrorBoundary } from "@/components/client-error-boundary"
import { getApiErrorMessage, getApiErrorStatus } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"
import { cameraNames } from "@/lib/editor/dialogue"
import { editorNames, entryOf } from "@/lib/editor/names"
import { proposeMerge } from "@/lib/editor/merge"
import { validationMessage, type DraftMemory, type Unsent } from "@/lib/editor/draft-memory"
import { attachImages, type Bitmap } from "@/lib/editor/art-layers"
import type { ArtDraft, Draft, Ref, Session, Snapshot } from "@/lib/editor/types"
import { useLocalCopies, LocalCopies } from "./local-copies"
import { TrumanImport } from "./truman-import"
import { ShareVersion } from "./share-version"
import { PrevisRemap } from "./previs-remap"
import { PrevisView } from "./previs-view"

const WritingEditor = lazy(() => import("@/features/writing/editor"))
const ArtEditor = lazy(() => import("@/features/art/editor"))
const CutEditor = lazy(() => import("@/features/cuts/editor"))

interface Props {
  shot: string
  focus: (id: string) => void
  initial: Session
  original: Draft
  unsent?: Unsent
  memory: DraftMemory
  active: boolean
  fixed: boolean
  canBranch: boolean
  canManage: boolean
  openRemapped: (snapshot: Snapshot) => void
  onBranch: (doc: string) => void
  minimize: () => void
  close: () => void
  api: EditorApi
}

type EventPage = {
  cursor: string
  hasMore: boolean
  reset: boolean
  events: { kind: string; subjectId: string; version: number }[]
}

function describe(draft: Draft) {
  if ("lines" in draft) {
    const notes = Object.entries(draft.notes ?? {}).flatMap(([index, note]) => {
      const name = index === "0" ? "场景描述" : "第 " + index + " 行"
      return [note.comment && name + "批注 · " + note.comment, note.alternative && name + "备选 · " + note.alternative]
        .filter((text): text is string => !!text)
    })
    const windows = Object.entries(draft.windows ?? {}).map(([index, item]) => "第 " + index +
      " 行 · 镜头 " + item.shotId + " v" + item.version + " · " + item.startMs + "–" + item.endMs + " 毫秒")
    return [draft.description, ...draft.lines, draft.reason, ...notes, ...windows]
  }
  if ("layers" in draft) {
    return [`裁剪 (${draft.crop.x}, ${draft.crop.y}) · ${draft.crop.w} × ${draft.crop.h}`,
      ...(draft.looks ?? []).map(({ camera, key, rim }, i) =>
        `方案 ${i + 1} · ${camera.azimuth}° / ${camera.elevation}° · ${camera.lens} mm · 主光 ${key.color}${rim ? " · 轮廓光 " + rim.color : ""}`),
      ...(draft.retouch ? [`重绘选区 ${draft.retouch.mask.length} 笔 · ${draft.retouch.prompt}`] : []),
      ...draft.layers.map((item, i) => {
        const label = item.kind === "text" ? "文字 · " + item.caption.text : item.kind === "background" ?
          "背景" : item.kind === "image" ? "图片" : item.kind === "fill" ? "色块" : "光照"
        const file = "sha256" in item ? item.sha256.slice(0, 12) : item.color
        return `图层 ${i + 1} · ${label} ${file} · (${item.x}, ${item.y}) ${item.w} × ${item.h} · ` +
          (item.visible ? item.opacity + "%" : "已隐藏") + (item.mask ? " · 蒙版 " + item.mask.length + " 笔" : "")
      })]
  }
  if ("marks" in draft) {
    return draft.marks.map(mark => `${mark.timeMs / 1000} 秒 · ${mark.note}`)
  }
  const lines = draft.shots.map((shot, i) => {
    const point = draft.positions[shot.shot.id]
    return `镜头 ${i + 1} · ${(shot.endMs - shot.startMs) / 1000} 秒 · (${point.x}, ${point.z}) ${point.yaw}° · ${shot.action}`
  })
  if (draft.coverage) {
    const { mode, names, cuts } = draft.coverage
    lines.push((mode === "free" ? "自由排镜" : "锁时排镜") + " · " + names.join("、"))
    const cameras = cameraNames(names)
    for (const [i, cut] of cuts.entries()) {
      const view = cameras[cut.camera]
      lines.push(`第 ${i + 1} 段 · ${cut.startMs / 1000}–${cut.endMs / 1000} 秒 · ${view}`)
    }
    lines.push(...draft.coverage.windows.filter(Boolean))
  }
  if (draft.truman) {
    lines.push("Toonflow 场景 · " + draft.truman.models.length + " 份模型")
    if (draft.truman.library) {
      lines.push("人物动作库 · 第 3 版")
    }
    for (const link of draft.truman.links ?? []) {
      const index = draft.shots.findIndex(row => row.shot.id === link.shotId)
      lines.push(`镜头 ${index + 1} · 机位 ${link.camera + 1} · 片段 ${link.shot + 1}`)
    }
    if (draft.truman.motion) {
      const changes = Object.keys(draft.truman.motion)
      const group = (prefix: string) => changes.filter(name => name.startsWith(prefix)).length
      lines.push(`场景调整 · 运镜 ${group("/cameras/")} 项 · 演绎 ${group("/life/")} 项 · 灯光 ${group("/weather/")} 项`)
    }
    for (const item of draft.truman.edits) {
      lines.push((item.axis === "focalLength" ? "机位 " : "物体 ") + (item.index + 1) +
        (item.axis === "focalLength" ? " 焦距 " : " " + item.axis.toUpperCase() + " ") + item.value)
    }
  }
  return lines
}

export function EditorPanel({ shot, focus, initial, original, unsent, memory, api, active, fixed, canBranch, canManage, openRemapped, onBranch, minimize, close }: Props) {
  const [session, setSession] = useState(unsent ? { ...initial, snapshot: unsent.snapshot } : initial)
  const [base, setBase] = useState(unsent?.base ?? original)
  const [draft, setDraft] = useState(unsent?.value ?? original)
  const [history, rememberEdit] = useState<Draft[]>([])
  const [resetView, reset] = useState(0)
  const [obsolete, setObsolete] = useState(false)
  const [closing, setClosing] = useState(false)
  const [switching, setSwitching] = useState(false)
  const [pending, setPending] = useState(false)
  const [revoked, setRevoked] = useState(false)
  const [comparingCopy, compareCopy] = useState(false)
  const [error, setError] = useState("")
  const [latest, setLatest] = useState<{ snapshot: Snapshot; draft: Draft } | undefined>(
    unsent && unsent.snapshot.revision !== initial.snapshot.revision ?
      { snapshot: initial.snapshot, draft: original } : undefined,
  )
  const [time, remember] = useState(initial.focus.timeMs ?? 0)
  const operation = useRef<string>(unsent?.operation ?? "")
  const { snapshot, descriptor } = session
  const analysis = useMemo(() => api.analysis(session), [api, session])
  const dirty = draft !== base
  const { merged, conflicts } = useMemo(() => {
    const conflicts: string[] = []
    if (!dirty || !latest) {
      return { conflicts }
    }
    const unchanged = comparingCopy && snapshot.revision === latest.snapshot.revision &&
      snapshot.contentDigest === latest.snapshot.contentDigest
    return { conflicts, merged: unchanged ? draft : proposeMerge(base, draft, latest.draft, conflicts) }
  }, [dirty, base, draft, latest, comparingCopy, snapshot])
  const invalid = useMemo(() => validationMessage(draft), [draft])
  const editable = session.mode === "edit" && !revoked
  const copies = useLocalCopies({
    api, session, draft, dirty: dirty && !comparingCopy, editable, shot, time, failure, operation: () => operation.current,
  })
  const canSave = editable && dirty && !latest && !pending && !closing && !invalid

  useLayoutEffect(() => {
    if (session.mode === "edit") {
      memory.keep(snapshot, dirty && !comparingCopy && !revoked ? {
        snapshot, base, value: draft, operation: operation.current, shotId: shot, timeMs: time,
      } : undefined)
    }
  }, [memory, session.mode, snapshot, base, dirty, draft, shot, time, revoked, comparingCopy])

  function failure(cause: unknown) {
    setError(getApiErrorMessage(cause))
    const status = getApiErrorStatus(cause)
    if (status === 403 || status === 401) {
      setRevoked(true)
    }
  }

  function change(value: Draft, undo = false) {
    if (closing || switching || !editable) {
      return
    }
    // 只修改导入场景时原件相同，撤销也沿用当前机位、播放位置和模型。
    const sameScene = "shots" in draft && "shots" in value && draft.truman && value.truman &&
      draft.truman.scene.sha256 === value.truman.scene.sha256 &&
      draft.positions === value.positions && draft.shots === value.shots
    if (undo && !sameScene) {
      reset(v => v + 1)
    }
    rememberEdit(previous => undo ? previous.slice(0, -1) : [...previous.slice(-49), draft])
    operation.current = crypto.randomUUID()
    setDraft(value)
    setError("")
  }

  async function save() {
    setPending(true)
    try {
      const saved = await api.save(session, draft, operation.current)
      setSession({ ...session, snapshot: saved })
      setBase(draft)
      setError("")
      setLatest(current => current && current.snapshot.revision > saved.revision ? current : undefined)
      return true
    } catch (cause) {
      failure(cause)
      return false
    } finally {
      setPending(false)
    }
  }

  async function updateArtParent(parent: Ref) {
    setPending(true)
    setSwitching(true)
    try {
      const saved = await api.post<Snapshot>("/documents/" + snapshot.documentId + "/art-parent", {
        revision: snapshot.revision, digest: snapshot.contentDigest, parent,
      }, session)
      setSession({ ...session, snapshot: saved })
      setObsolete(false)
      setError("")
      setLatest(current => current && current.snapshot.revision > saved.revision ? current : undefined)
      toast.success("已更新父资产版本，请重新导出")
    } catch (cause) {
      failure(cause)
    } finally {
      setSwitching(false)
      setPending(false)
    }
  }

  async function restoreArt(body: Blob, images: Map<string, Bitmap>) {
    setPending(true)
    setSwitching(true)
    try {
      const next: ArtDraft = JSON.parse(await body.text())
      attachImages(next, images)
      const saved = await api.save(session, next, crypto.randomUUID(), body)
      setSession({ ...session, snapshot: saved })
      setBase(next)
      setDraft(next)
      rememberEdit(previous => [...previous.slice(-49), draft])
      reset(v => v + 1)
      setError("")
      setLatest(current => current && current.snapshot.revision > saved.revision ? current : undefined)
      toast.success("已导入个人分支，可撤销本次导入")
    } catch (cause) {
      failure(cause)
    } finally {
      setSwitching(false)
      setPending(false)
    }
  }

  async function importWorld(source: File, models: Map<string, File>, poses?: File) {
    setPending(true)
    setSwitching(true)
    try {
      const truman = await api.uploadWorld(session, source, models, poses)
      const next = { ...draft, truman }
      const saved = await api.save(session, next, crypto.randomUUID())
      setSession({ ...session, snapshot: saved })
      setBase(next)
      setDraft(next)
      rememberEdit([])
      setError("")
      setLatest(current => current && current.snapshot.revision > saved.revision ? current : undefined)
    } catch (cause) {
      failure(cause)
    } finally {
      setSwitching(false)
      setPending(false)
    }
  }

  const autoSave = useEffectEvent(save)
  useEffect(() => {
    if (!canSave || error) {
      return
    }
    const timer = setTimeout(() => void autoSave(), 1500)
    return () => clearTimeout(timer)
  }, [canSave, draft, error])

  useEffect(() => {
    if (!dirty || revoked) {
      return
    }
    function guard(event: MouseEvent) {
      const anchor = event.target instanceof Element && event.target.closest("a")
      if (anchor && !new URL(anchor.href).pathname.startsWith("/projects/" + snapshot.projectId + "/")) {
        event.preventDefault()
        event.stopPropagation()
        toast.error("请先保存未同步的工程或另存分支")
      }
    }
    document.addEventListener("click", guard, true)
    return () => {
      document.removeEventListener("click", guard, true)
    }
  }, [dirty, revoked, snapshot.projectId])

  const report = useEffectEvent(failure)
  const renew = useEffectEvent(() => api.sessionAction(session, "RENEW"))
  const sync = useEffectEvent(async (events: EventPage, stopped: () => boolean) => {
    if (events.events.some(e => e.kind === "target.changed" &&
      snapshot.baseRefs.some(ref => e.subjectId === ref.kind + "_" + ref.id && e.version > ref.version))) {
      setObsolete(true)
    }
    const newer = events.events.filter(row => row.kind === "document.changed" && row.subjectId === snapshot.documentId)
    if (events.reset || events.events.some(e => e.kind === "capability.revoked" && e.version > session.epoch)) {
      await api.sessionAction(session, "RENEW")
    }
    const revision = Math.max(snapshot.revision, ...newer.map(row => row.version))
    if (!fixed && revision > snapshot.revision && revision > (latest?.snapshot.revision ?? 0)) {
      const remote = await api.get<Snapshot>(`/documents/${snapshot.documentId}/revisions/${revision}`, session)
      const content = await api.content(session, remote)
      if (!stopped()) {
        setLatest({ snapshot: remote, draft: content })
      }
    }
  })
  useEffect(() => {
    if (revoked) {
      return
    }
    let stopped = false
    let cursor = "0"
    let timer: ReturnType<typeof setTimeout>
    async function poll() {
      let delay = 4000
      try {
        const page = await api.get<EventPage>("/editor-events?after=" + cursor)
        if (!stopped) {
          await sync(page, () => stopped)
          cursor = page.cursor
          delay = page.hasMore ? 0 : 4000
        }
      } catch (cause) {
        if (!stopped) {
          report(cause)
        }
      }
      if (!stopped) {
        timer = setTimeout(poll, delay)
      }
    }
    void poll()
    const renewal = setInterval(() => {
      void renew().catch(cause => {
        if (!stopped) {
          report(cause)
        }
      })
    }, 5 * 60 * 1000)
    return () => {
      stopped = true
      clearTimeout(timer)
      clearInterval(renewal)
    }
  }, [api, session.sessionId, revoked])

  async function branch(mode: "private" | "share" | "free", files?: string[], operation?: string) {
    setSwitching(true)
    setPending(true)
    try {
      const next = await api.post<Session>("/editor-sessions", {
        editorId: descriptor.editorId, editorVersion: descriptor.editorVersion, subject: snapshot.subject,
        branchFrom: {
          documentId: snapshot.documentId, revision: snapshot.revision,
          shareDigest: mode === "share" ? snapshot.contentDigest : undefined,
          frameIds: files?.length ? files : undefined,
          layerDigests: mode === "share" ? snapshot.layerFiles?.map(file => file.sha256) : undefined,
          trumanDigest: mode === "share" && "shots" in draft ? draft.truman?.scene.sha256 : undefined,
        },
        entry: entryOf(snapshot.subject, shot), timing: mode === "free" ? "free" : session.timing, mode: "edit",
        focus: "shots" in draft || "marks" in draft ? { shotId: shot } : {},
      }, undefined, operation)
      if (dirty) {
        next.snapshot = await api.save(next, draft, crypto.randomUUID())
      }
      setBase(draft)
      if (editable) {
        memory.keep(snapshot)
      }
      setSession(next)
      compareCopy(false)
      onBranch(next.snapshot.documentId)
      setLatest(undefined)
      setError("")
      rememberEdit([])
      reset(v => v + 1)
      toast.success(mode === "share" ? "已创建项目副本" : "已另存为个人分支")
      await api.sessionAction(session, "CLOSE").catch(() => toast.error("原会话关闭失败，将在到期后关闭"))
    } catch (cause) {
      failure(cause)
    } finally {
      setSwitching(false)
      setPending(false)
    }
  }

  async function submit() {
    setPending(true)
    try {
      await api.submit(session, draft)
      toast.success("已送审，可在制剧工作台查看")
    } catch (cause) {
      failure(cause)
    } finally {
      setPending(false)
    }
  }

  async function finish() {
    setClosing(true)
    try {
      if (!revoked && dirty && (!canSave || !await save())) {
        return
      }
      if (!revoked) {
        await api.sessionAction(session, "CLOSE")
      }
      close()
    } catch (cause) {
      failure(cause)
    } finally {
      setClosing(false)
    }
  }

  return (
    <Dialog open={active} onOpenChange={open => {
      if (!open) {
        minimize()
      }
    }}>
      <DialogContent showCloseButton={false} className="flex max-h-[calc(100vh-2rem)] flex-col gap-4 overflow-hidden transition-[opacity,transform] sm:max-w-5xl">
        <DialogHeader className="shrink-0">
          <DialogTitle>
            {editorNames[descriptor.editorId]}{session.timing === "free" && " · 自由试排"}
            {session.privateDraft ? " · 个人分支" : " · 项目共享"} · 第 {snapshot.revision} 版
          </DialogTitle>
          <span role="status" className="text-xs text-muted-foreground">
            {revoked ? "访问已失效" : pending ? "正在同步" : dirty ? "未同步" : editable ? "已保存" : "只读"}
          </span>
        </DialogHeader>
        <div className="min-h-0 overflow-y-auto scroll-py-2">
          <div className="flex min-w-0 flex-col gap-4 p-2">
            {error && <p className="text-destructive" role="alert">{error}</p>}
            {obsolete && !revoked && !("layers" in draft) && <p role="status">原始内容已更新。可保留本版草稿，请从原入口打开最新版本。</p>}
            {invalid && !revoked && <p className="text-destructive" role="alert">{invalid}</p>}
            {editable && !closing && <LocalCopies key={session.sessionId} api={api} session={session}
              copies={copies} disabled={pending || switching || comparingCopy} failure={failure} recover={item => {
                if (dirty || pending || switching || closing || !editable) {
                  toast.error("工程状态已变化，请重新载入对照")
                  return
                }
                setLatest(latest ?? { snapshot, draft: base })
                setSession({ ...session, snapshot: item.snapshot })
                setBase(item.base)
                setDraft(item.value)
                compareCopy(true)
                operation.current = item.operation
                focus(item.shot)
                remember(item.time)
                rememberEdit([])
                reset(v => v + 1)
                setError("")
              }} />}
            {latest && !revoked && (
              <div className="flex flex-col gap-2">
                <h3 className="font-medium">{comparingCopy ? "本地副本对照 · 最新" : "已有"}第 {latest.snapshot.revision} 版</h3>
                {comparingCopy && <Button className="self-start" variant="outline" disabled={pending}
                  onClick={() => {
                    setSession({ ...session, snapshot: latest.snapshot })
                    setBase(latest.draft)
                    setDraft(latest.draft)
                    rememberEdit([])
                    compareCopy(false)
                    setLatest(undefined)
                    setError("")
                    reset(v => v + 1)
                  }}>退出对照并载入最新版本</Button>}
                <div className="grid gap-3 sm:grid-cols-3">
                  {[base, draft, latest.draft].map((version, i) => (
                    <div key={i} className="min-w-0">
                      <strong>{["基线", "我的修改", "最新版本"][i]}</strong>
                      {describe(version).map((line, n) => <p key={n} className="wrap-anywhere">{line}</p>)}
                    </div>
                  ))}
                </div>
                {merged && <details>
                  <summary className="cursor-pointer text-sm font-medium">预览合并结果</summary>
                  <div className="flex flex-col gap-2 p-1">
                    {describe(merged).map((line, n) => <p className="wrap-anywhere" key={n}>{line}</p>)}
                    <Button variant="outline" disabled={pending} onClick={() => {
                      setBase(latest.draft)
                      setSession({ ...session, snapshot: latest.snapshot })
                      setLatest(undefined)
                      reset(v => v + 1)
                      compareCopy(false)
                      operation.current = crypto.randomUUID()
                      rememberEdit([latest.draft])
                      setDraft(merged)
                      setError("")
                    }}>合并到草稿</Button>
                  </div>
                </details>}
                {dirty && !merged && <p>
                  {conflicts.length ? conflicts.join("、") + " 需要核对。" : "修改存在冲突。"}请另存分支后核对。
                </p>}
                {!dirty && !comparingCopy && <Button variant="outline" disabled={pending} onClick={() => {
                  reset(v => v + 1)
                  rememberEdit([])
                  setBase(latest.draft)
                  setDraft(latest.draft)
                  if ("layers" in latest.draft) {
                    setObsolete(false)
                  }
                  setSession({ ...session, snapshot: latest.snapshot })
                  setLatest(undefined)
                }}>载入最新版本</Button>}
              </div>
            )}
            {"shots" in draft && editable && !closing && (session.timing === "free" || obsolete) &&
              <PrevisRemap key={snapshot.documentId + "/" + snapshot.revision} draft={draft} session={session}
                api={api} disabled={pending || dirty || !!latest} open={openRemapped} />}
            {session.privateDraft && canBranch && !revoked && !closing && (
              <ShareVersion key={[snapshot.documentId, snapshot.revision, shot].join("/")}
                world={"shots" in draft ? draft.truman : undefined}
                session={session} api={api} disabled={pending || dirty || !!latest}
                share={(files, key) => branch("share", files, key)} />
            )}
            {session.privateDraft && editable && "shots" in draft && !draft.truman &&
              <TrumanImport busy={pending || closing || dirty || !!latest} submit={importWorld} />}
            {active && !revoked && !closing && !switching && <ClientErrorBoundary context="编辑器加载失败">
              {"shots" in draft ? (
                <PrevisView key={fixed ? shot : resetView} fixed={fixed} session={session} api={api} saved={!dirty && !pending && !latest && !obsolete}
                  bundle={descriptor.bundleSha256} draft={draft} editable={editable && !comparingCopy}
                  shotId={shot} focus={focus} change={change} />
              ) : "lines" in draft ? (
                <Suspense fallback={<span>正在加载剧本</span>}>
                  <WritingEditor api={api} session={session} draft={draft} change={change} editable={editable && !comparingCopy} />
                </Suspense>
              ) : "layers" in draft ? (
                <Suspense fallback={<span>正在加载图片编辑器</span>}>
                  <ArtEditor key={resetView} value={draft} change={change} session={session} edit={editable && !comparingCopy} api={api}
                    publish={canManage} saved={!dirty && !pending && !latest}
                    obsolete={obsolete} updateParent={updateArtParent} restore={restoreArt} />
                </Suspense>
              ) : (
                <Suspense fallback={<span>正在加载拉片工具</span>}>
                  <CutEditor key={resetView} port={analysis} source={"media://" + snapshot.media[0].mediaId} draft={draft}
                    editable={editable && !comparingCopy} change={change} timeMs={time} remember={remember} />
                </Suspense>
              )}
            </ClientErrorBoundary>}
          </div>
        </div>
        <div className="flex shrink-0 flex-wrap items-center justify-end gap-2">
          <Button variant="ghost" onClick={minimize}>收起</Button>
          <Button variant="outline" disabled={closing || pending || !revoked && dirty && !canSave} onClick={finish}>关闭</Button>
          {(fixed || editable) && canBranch && !revoked && !closing && <>
            <Button variant="outline" disabled={pending || !!invalid} onClick={() => branch("private")}>另存个人分支</Button>
            {"shots" in draft && session.timing === "locked" &&
              <Button variant="outline" disabled={pending || !!invalid} onClick={() => branch("free")}>自由试排</Button>}
          </>}
          {editable && !closing && !comparingCopy && <>
            <Button variant="ghost" disabled={switching || !history.length} onClick={() => change(history[history.length - 1], true)}>撤销</Button>
            <Button variant="outline" disabled={!canSave} onClick={save}>保存</Button>
            {!session.privateDraft && ("shots" in draft || "lines" in draft) &&
              <Button disabled={pending || dirty || !!latest || obsolete || "lines" in draft && !draft.reason.trim()
                || "shots" in draft && draft.coverage?.mode === "free"}
                onClick={submit}>{"lines" in draft ? "送审修订" : session.timing === "free" ? "送审试排" : "送审动作"}</Button>}
          </>}
        </div>
      </DialogContent>
    </Dialog>
  )
}
