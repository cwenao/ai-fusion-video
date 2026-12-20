"use client"

import { createContext, useContext, useEffect, useLayoutEffect, useMemo, useState, type ReactNode } from "react"
import { toast } from "sonner"
import { Button } from "@/components/ui/button"
import { useAuthStore } from "@/lib/store/auth-store"
import { useResourceChangeStore } from "@/lib/store/resource-change-store"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { DraftMemory, type Unsent } from "@/lib/editor/draft-memory"
import { editorApi, projectClient, type EditorApi } from "@/lib/api/production/editor"
import { editorNames, entryOf } from "@/lib/editor/names"
import { verify } from "@/lib/editor/registry"
import type { Descriptor, DocumentInfo, Draft, Installation, Ref, Session } from "@/lib/editor/types"
import { EditorPanel } from "./editor-panel"
import type { DeliveryDraft } from "@/app/(dashboard)/projects/[id]/studio/production/_components/delivery-desk"

export type Target = {
  subject: Ref
  entry?: "canvas" | "review"
  timing?: Session["timing"]
  shotId?: string
  documentId?: string
  revision?: number
  editorVersion?: string
  headRevision?: number
  expectedDigest?: string
}
type Tab = { shot: string; session: Session; draft: Draft; fixed?: number; doc: string; unsent?: Unsent }
interface Host {
  timelines: Map<string, DeliveryDraft>
  api: EditorApi
  policy?: Installation
  catalog: Descriptor[]
  failure: string
  refresh: () => void
  open: (target: Target) => Promise<void>
  busy: boolean
  active: boolean
}

const Context = createContext<Host | null>(null)
export const useEditorHost = () => useContext(Context)

export function EditorHostProvider({ project, children }: { project: number | null; children: ReactNode }) {
  const user = useAuthStore(state => state.user?.id)
  const scope = useResourceChangeStore(state => state.scope)
  const { memory, byProject } = useMemo(() => ({
    memory: new DraftMemory(user, scope),
    byProject: new Map<number, Map<string, DeliveryDraft>>(),
  }), [user, scope])
  useEffect(() => {
    function warn(event: BeforeUnloadEvent) {
      memory.warn(event)
      if ([...byProject.values()].some(drafts => drafts.size)) {
        event.preventDefault()
        event.returnValue = true
      }
    }
    window.addEventListener("beforeunload", warn)
    return () => window.removeEventListener("beforeunload", warn)
  }, [memory, byProject])
  if (!project || !user || !Number.isSafeInteger(project)) {
    return children
  }
  return <ProjectHost key={`${project}/${user}/${scope}`} project={project}
    memory={memory} byProject={byProject}>{children}</ProjectHost>
}

function ProjectHost({ project, children, memory, byProject }: {
  project: number; children: ReactNode; memory: DraftMemory; byProject: Map<number, Map<string, DeliveryDraft>>
}) {
  const [tabs, setTabs] = useState<Tab[]>([])
  const [timelines] = useState(() => byProject.get(project) ?? new Map<string, DeliveryDraft>())
  useLayoutEffect(() => {
    byProject.set(project, timelines)
    return () => {
      if (!timelines.size) {
        byProject.delete(project)
      }
    }
  }, [project, timelines, byProject])
  const [active, select] = useState("")
  const [busy, setBusy] = useState(false)
  const [policy, setPolicy] = useState<Installation>()
  const [catalog, setCatalog] = useState<Descriptor[]>([])
  const [failure, setFailure] = useState("")
  const [attempt, setAttempt] = useState(0)
  const client = useMemo(() => projectClient(project), [project])
  useLayoutEffect(() => client.connect(), [client])
  const api = client.api

  useEffect(() => {
    const controller = new AbortController()
    const client = editorApi(project, () => controller.signal)
    async function load() {
      try {
        const current = await client.get<Installation>("/editor-installation")
        if (controller.signal.aborted) {
          return
        }
        setPolicy(current)
        const descriptors = current.mode === "LEGACY" ? [] :
          (await client.get<{ editors: Descriptor[] }>("/editors")).editors.map(verify)
        if (!controller.signal.aborted) {
          setCatalog(descriptors)
          setFailure("")
        }
      } catch (error) {
        if (!controller.signal.aborted) {
          setCatalog([])
          setFailure(getApiErrorMessage(error))
        }
      }
    }
    void load()
    return () => controller.abort()
  }, [project, attempt])

  async function open({ expectedDigest, entry, subject, shotId, documentId, editorVersion, headRevision, revision, timing = "locked" }: Target) {
    if (busy || !policy) {
      return
    }
    setBusy(true)
    try {
      const descriptor = catalog.find(row => row.subjects.includes(subject.kind))
      if (!descriptor) {
        throw new Error("项目未启用此编辑器")
      }
      if (!documentId) {
        const page = await api.get<{ items: DocumentInfo[] }>(
          `/documents?subjectKind=${subject.kind}&subjectId=${subject.id}`,
        )
        const latest = page.items.filter(doc => doc.editorId === descriptor.editorId && !doc.branch &&
          doc.subject.version === subject.version).sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))[0]
        documentId = latest?.documentId
        editorVersion = latest?.editorVersion
        headRevision = latest?.headRevision
      }
      if (editorVersion && editorVersion !== descriptor.editorVersion && revision === undefined) {
        revision = headRevision
      }
      const existing = tabs.find(tab => tab.doc === documentId && tab.fixed === revision)
      if (existing) {
        if (expectedDigest && existing.session.snapshot.contentDigest !== expectedDigest) {
          throw new Error("预演版本与原片记录不符，请核对工程")
        }
        if (shotId) {
          if (!existing.session.snapshot.baseRefs.some(ref => ref.kind === "shot" && ref.id === shotId)) {
            throw new Error("镜头已移出本场，请刷新后重试")
          }
          setTabs(current => current.map(tab => tab === existing ? { ...tab, shot: shotId } : tab))
        }
        select(existing.session.sessionId)
        return
      }
      if (!documentId && !policy.canEdit) {
        throw new Error("暂无可查看的工程")
      }
      const session = await api.post<Session>("/editor-sessions", {
        editorId: descriptor.editorId, editorVersion: descriptor.editorVersion, subject, documentId,
        mode: policy.canEdit && revision === undefined ? "edit" : "read", entry: entry ?? entryOf(subject, shotId), focus: { shotId }, timing,
      })
      if (revision !== undefined) {
        session.snapshot = await api.get(`/documents/${documentId}/revisions/${revision}`, session)
        if (expectedDigest && session.snapshot.contentDigest !== expectedDigest) {
          await api.sessionAction(session, "CLOSE")
          throw new Error("预演版本与原片记录不符，请核对工程")
        }
      }
      let unsent = session.mode === "edit" ? memory.read(session.snapshot) : undefined
      if (unsent) {
        session.focus = { shotId: unsent.shotId, timeMs: unsent.timeMs }
      }
      const draft = await api.content(session, session.snapshot)
      if (unsent && JSON.stringify(unsent.value) === JSON.stringify(draft)) {
        memory.keep(session.snapshot)
        unsent = undefined
      }
      const shot = subject.kind === "storyboardScene" ?
        session.focus.shotId ?? session.snapshot.baseRefs.find(ref => ref.kind === "shot")!.id : subject.id
      setTabs(current => [...current, { session, draft, shot, unsent, fixed: revision, doc: session.snapshot.documentId }])
      select(session.sessionId)
    } catch (error) {
      toast.error(getApiErrorMessage(error))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Context.Provider value={{ api, catalog, timelines, policy, failure, open, busy, active: !!active, refresh: () => setAttempt(v => v + 1) }}>
      {children}
      {tabs.length > 0 && !active && (
        <div className="fixed bottom-20 left-1/2 z-40 flex max-w-full -translate-x-1/2 gap-2 overflow-x-auto rounded-2xl border border-border/40 bg-popover/80 p-2 shadow-xl backdrop-blur-xl md:bottom-4">
          {tabs.map(({ session }, i) => (
            <Button key={session.sessionId} variant="secondary" onClick={() => select(session.sessionId)}>
              {editorNames[session.descriptor.editorId]} {i + 1}
            </Button>
          ))}
        </div>
      )}
      {tabs.map(({ session, draft, fixed, unsent, shot }) => (
        <EditorPanel key={session.sessionId} api={api} initial={session} original={draft} unsent={unsent} memory={memory} fixed={fixed !== undefined}
          shot={shot} focus={id => setTabs(current => current.map(tab =>
            tab.session === session ? { ...tab, shot: id } : tab))}
          canBranch={!!policy?.canEdit} canManage={!!policy?.canManage}
          openRemapped={snapshot => open({ subject: snapshot.subject, documentId: snapshot.documentId })}
          onBranch={doc => setTabs(current => current.map(tab => tab.session === session ? { ...tab, doc, fixed: undefined } : tab))}
          active={active === session.sessionId} minimize={() => select("")}
          close={() => {
            setTabs(current => current.filter(t => t.session !== session))
            select("")
          }} />
      ))}
    </Context.Provider>
  )
}
