"use client"

import Link from "next/link"
import { useParams, useSearchParams } from "next/navigation"
import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { useEditorHost } from "@/components/editor-host/editor-host"
import { getApiErrorMessage, getApiErrorStatus } from "@/lib/api/api-error"
import { OfflineDesk } from "./_components/offline-desk"
import { TrialReport } from "./_components/trial-report"
import { WorkStages } from "../_components/work-stages"
import { PlanEditor } from "./_components/plan-editor"
import { TakeInbox } from "./_components/take-inbox"
import { ReviewDesk } from "./_components/review-desk"
import { DeliveryDesk } from "./_components/delivery-desk"
import { activeStates, type Desk, type Media, type Props } from "./_components/types"

const tabs = ["整场计划", "原片与分段", "逐镜审定", "时间线与交付", "离线处理"]
type Host = NonNullable<ReturnType<typeof useEditorHost>>

export default function ProductionPage() {
  const host = useEditorHost()
  const { id } = useParams<{ id: string }>()
  const query = useSearchParams()
  const scene = query.get("scene")
  const version = query.get("version")
  if (!scene || !version || !/^[1-9]\d*$/.test(scene) || !/^\d+$/.test(version)) {
    return <p>请从分镜场次进入整场制作</p>
  }
  if (!host?.policy) {
    return <p>{host?.failure || "正在读取项目权限"}</p>
  }
  if (host.policy.mode === "LEGACY") {
    return <p>当前项目尚未启用制剧工作台</p>
  }
  const plan = query.get("plan")
  if (plan && !/^[1-9][0-9]{0,4}$/.test(plan)) {
    return <p role="alert">计划版本无效，请从造型重新进入</p>
  }
  const task = query.get("task")
  return <Workspace key={[id, scene, version, task, plan].join("/")} host={host}
    focusPlan={Number(plan)} project={id} scene={scene} version={version} task={task} />
}

function Workspace({ host, project, scene, version, task, focusPlan }: {
  focusPlan: number
  host: Host; project: string; scene: string; version: string; task: string | null
}) {
  const { api, policy } = host
  const shot = task?.startsWith("SHOT_") ? task.slice(5) : undefined
  const edition = task?.startsWith("EDIT_") || task?.startsWith("DELIVERY_")
  const [tab, choose] = useState(shot ? 2 : edition ? 3 : task === "TAKES" ? 1 : 0)
  const [data, show] = useState<Desk>()
  const [media, files] = useState<Media[]>([])
  const [page, go] = useState(1)
  const [planPage, goPlan] = useState(1)
  const initialPlan = useRef(focusPlan)
  const [tick, reload] = useState(0)
  const [busy, wait] = useState(false)
  const [failure, fail] = useState("")
  const [loadError, report] = useState("")
  const pending = useRef(new Map<string, string>())
  const sending = useRef(false)
  useEffect(() => {
    let live = true
    let timer: ReturnType<typeof setTimeout>
    async function fetchDesk() {
      try {
        const result = await api.get<Desk>(`/production/scenes/${scene}?version=${version}&page=${page}&planPage=${planPage}`)
        if (live) {
          if (initialPlan.current) {
            const wanted = initialPlan.current
            initialPlan.current = 0
            const newest = result.plans[0]?.sequence
            if (!newest || newest < wanted) {
              throw new Error("当前场次没有此版本的计划")
            }
            const target = Math.floor((newest - wanted) / 10) + 1
            if (target !== planPage) {
              goPlan(target)
              return
            }
          }
          report("")
          show(result)
          if ([...result.takes, ...result.exports].some(row => activeStates.has(row.state))) {
            timer = setTimeout(fetchDesk, 3000)
          }
        }
      } catch (cause) {
        if (live) {
          const status = getApiErrorStatus(cause)
          if (status === 401 || status === 403) {
            show(undefined)
            files([])
            pending.current.clear()
          }
          report(getApiErrorMessage(cause))
        }
      }
    }
    void fetchDesk()
    return () => {
      live = false
      clearTimeout(timer)
    }
  }, [api, page, planPage, scene, version, tick])

  useEffect(() => {
    let live = true
    async function load() {
      const all: Media[] = []
      let n = 1
      while (live) {
        const batch = await api.get<{ items: Media[]; hasMore: boolean }>("/production/media?page=" + n++)
        all.push(...batch.items)
        if (!batch.hasMore) {
          if (live) {
            files(all)
          }
          return
        }
      }
    }
    void load().catch(error => {
      if (live) {
        fail(getApiErrorMessage(error))
      }
    })
    return () => {
      live = false
    }
  }, [api, tick])

  const send: Props["send"] = async (path, input, done) => {
    if (sending.current) {
      return
    }
    sending.current = true
    wait(true)
    fail("")
    const signature = JSON.stringify([path, input])
    const key = pending.current.get(signature) ?? crypto.randomUUID()
    pending.current.set(signature, key)
    try {
      const request: Parameters<NonNullable<typeof done>>[0] = await api.post(path, input, undefined, key)
      pending.current.delete(signature)
      done?.(request)
      reload(t => t + 1)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      sending.current = false
      wait(false)
    }
  }
  const props = data && {
    api, data, media, send, busy: busy || host.busy || !!loadError,
    edit: !!policy?.canEdit, manager: !!policy?.canManage && !!policy.canEdit,
  }
  return (
    <div className="flex min-w-0 flex-col gap-4">
      <header className="flex flex-wrap items-center gap-2">
        <h1 className="mr-auto text-2xl font-semibold">整场制作</h1>
        <Button variant="ghost" disabled={busy} onClick={() => {
          fail("")
          reload(t => t + 1)
        }}>刷新</Button>
        <Button variant="outline" nativeButton={false} render={<Link href={`/projects/${project}/storyboards`} />}>返回分镜</Button>
      </header>
      <nav aria-label="制作阶段" className="flex gap-2 overflow-x-auto p-1">
        {tabs.map((name, index) => (
          <Button key={name} aria-pressed={index === tab} variant={index === tab ? "secondary" : "ghost"}
            onClick={event => {
              choose(index)
              event.currentTarget.scrollIntoView({ inline: "center", block: "nearest" })
            }}>{name}</Button>
        ))}
      </nav>
      {(loadError || failure) && <p role="alert" className="text-sm text-destructive">{loadError || failure}</p>}
      {props ? (
        <>
          <div className="flex flex-wrap items-center gap-3 text-sm text-muted-foreground">
            <h2 className="font-medium text-foreground">场次 {scene}</h2>
            <span>{props.data.scene.shots.length} 镜 · 稿面 {props.data.scene.shots.at(-1)!.endMs / 1000} 秒</span>
            {!props.edit && <span>只读</span>}
          </div>
          {policy && <WorkStages api={api} policy={policy} desk={props.data} focus={task} />}
          <div hidden={tab !== 0}><PlanEditor {...props} pager={{ page: planPage, go: goPlan, focus: focusPlan }}
            submitted={() => {
              go(1)
              choose(1)
              reload(value => value + 1)
            }} /></div>
          {tab === 1 && <TakeInbox {...props} page={page} go={go} review={() => choose(2)} />}
          {tab === 2 && <ReviewDesk {...props} focus={shot} />}
          {tab === 4 && <OfflineDesk {...props} editors={host.catalog.map(row => row.editorId)} refresh={() => reload(t => t + 1)} />}
          <div hidden={tab !== 3}>
            {policy && <DeliveryDesk {...props} host={host} key={[props.data.scene.episode.id, policy.epoch, props.edit,
              host.catalog.some(row => row.editorId === "fusion.sequence")].join("/")}
              epoch={policy.epoch} active={tab === 3} />}
            {policy?.canManage && <TrialReport api={api} episode={props.data.scene.episode} />}
          </div>
        </>
      ) : !loadError && <p>正在读取制作记录</p>}
    </div>
  )
}
