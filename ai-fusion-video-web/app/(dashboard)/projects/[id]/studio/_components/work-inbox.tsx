"use client"

import { useSearchParams } from "next/navigation"
import { Input } from "@/components/ui/input"
import { Picker } from "../production/_components/picker"
import Link from "next/link"
import { useEffect, useState } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { labels, states, type WorkProps } from "./workflow"

type Task = {
  projectId: string
  projectName: string
  episodeNumber?: number
  sceneNumber?: string
  block?: string
  ownerId?: string
  reviewerId?: string
  subject: string
  state: "PENDING" | "PAUSED" | "DRAFT" | "ASSIGNED" | "RETURNED"
  cycle: number
  returnCount: number
  reason: string
  scene?: string
  version?: number
}
type Page = { items: Task[]; hasMore: boolean }
type Props = WorkProps
const filters = { OWNER: "我负责", REVIEW: "待我复核", PAUSED: "已暂停", TEAM: "项目全部待办" }
const blocks: Record<string, string> = {
  FROZEN: "项目暂停", PAUSED: "等待放行", MISSING: "缺少场次", RETURNED: "退回修改", UPSTREAM: "等待上游批准",
}
const types: Record<string, string> = { ...labels, SHOT: "镜头审定" }
const options = (rows: Record<string, string>) => Object.entries(rows).map(([value, label]) => ({ value, label }))
type Filter = { mode: string; across: boolean; phase: string; episode: string; scene: string; block: string }

function TaskList({ api, filter }: Props & { filter: Filter }) {
  const [history, change] = useState([""])
  const [result, show] = useState<Page>()
  const [error, fail] = useState("")
  const [tick, reload] = useState(0)
  const after = history.at(-1)!
  useEffect(() => {
    let current = true
    const query = new URLSearchParams({ mode: filter.mode, across: String(filter.across), after })
    for (const key of ["episode", "scene", "phase", "block"] as const) {
      if (filter[key]) {
        query.set(key, filter[key])
      }
    }
    void api.get<Page>("/production/tasks?" + query).then(page => {
      if (current) {
        show(page)
      }
    }).catch(cause => {
      if (current) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      current = false
    }
  }, [api, filter, after, tick])
  function request(next: string[]) {
    fail("")
    show(undefined)
    change(next)
    reload(n => n + 1)
  }
  return (
    <>
      {error ? <p role="alert">{error}</p> : !result ? <p role="status">正在读取待办…</p> :
        !result.items.length && <p className="text-muted-foreground">暂无符合条件的待办</p>}
      {result && (
        <ol className="divide-y divide-border/20">
          {result.items.map(item => {
            const [phase, id] = item.subject.split("_")
            const name = types[phase]
            const state = item.state === "DRAFT" ? "待送审" : states[item.state]
            const params = new URLSearchParams({ task: item.subject })
            if (item.scene) {
              params.set("scene", item.scene)
              params.set("version", String(item.version))
            }
            return (
              <li className="flex flex-wrap items-center gap-3 py-3" key={item.projectId + "/" + item.subject}>
                <div className="flex min-w-0 grow basis-48 flex-col gap-1 wrap-anywhere">
                  <strong>{item.projectName} · {name} {id} · {state}</strong>
                  {item.episodeNumber !== undefined && item.episodeNumber !== null && (
                    <span>第 {item.episodeNumber} 集{["PLAN", "SHOT"].includes(phase) && item.sceneNumber && " · 场 " + item.sceneNumber}</span>
                  )}
                  {item.block && <span className="font-medium">{blocks[item.block]}</span>}
                  <span className="text-muted-foreground">
                    负责人 {item.ownerId ?? "未指派"} · 复核人 {item.reviewerId ?? "未指派"}
                  </span>
                  <p className="text-muted-foreground">第 {item.cycle} 轮 · 退回 {item.returnCount} 次</p>
                  <p className="whitespace-pre-wrap">{item.reason}</p>
                </div>
                {!id ? (
                  <Button variant="outline" nativeButton={false}
                    render={<Link href={"/projects/" + item.projectId + "/studio?" + params} />}>查看工序</Button>
                ) : item.scene ? (
                  <Button variant="outline" nativeButton={false}
                    render={<Link href={"/projects/" + item.projectId + "/studio/production?" + params} />}>进入制作</Button>
                ) : <span className="text-muted-foreground">暂无可用场次</span>}
              </li>
            )
          })}
        </ol>
      )}
      <div className="flex flex-wrap gap-2">
        <Button variant="ghost" disabled={history.length === 1} onClick={() => request(history.slice(0, -1))}>上一页</Button>
        <Button variant="ghost" disabled={!result?.hasMore}
          onClick={() => {
            const last = result!.items.at(-1)!
            request([...history, (filter.across ? last.projectId + ":" : "") + last.subject])
          }}>下一页</Button>
        <Button variant="outline" className="ml-auto" onClick={() => request([""])}>刷新待办</Button>
      </div>
    </>
  )
}

function Query({ initial, ...props }: Props & { initial: Filter }) {
  const [draft, change] = useState(initial)
  const [filter, apply] = useState(initial)
  const { across, episode, scene, phase, block, mode } = draft
  const invalid = !!episode && (!/^[1-9][0-9]*$/.test(episode) || Number(episode) > 2147483647)
  function submit() {
    const next = { ...draft, scene: scene.trim() }
    const url = new URL(location.href)
    if (!next.phase && !next.block && !next.episode && !next.scene && !next.across && next.mode === "OWNER") {
      url.searchParams.delete("inbox")
    } else {
      url.searchParams.set("inbox", new URLSearchParams({ ...next, across: String(across) }).toString())
    }
    window.history.replaceState(null, "", url)
    apply(next)
  }
  return (
    <div className="flex min-w-0 flex-col gap-3 p-1">
      <div className="flex flex-wrap gap-2">
        {Object.entries(filters).filter(([key]) => key !== "TEAM" || props.policy.canManage).map(([key, title]) => (
          <Button key={key} variant={mode === key ? "secondary" : "ghost"} aria-pressed={mode === key}
            onClick={() => change({ ...draft, mode: key, across: across && ["OWNER", "REVIEW"].includes(key) })}>
            {title}
          </Button>
        ))}
        {["OWNER", "REVIEW"].includes(mode) &&
          <Button className="ml-auto" variant={across ? "secondary" : "outline"} aria-pressed={across}
            onClick={() => change({ ...draft, across: !across })}>跨项目</Button>}
      </div>
      <div className="grid min-w-0 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <label className="flex min-w-0 flex-col gap-2">
          工序
          <Picker label="工序" value={phase || "all"} options={options({ all: "全部工序", ...types })}
            change={value => change({ ...draft, phase: value === "all" ? "" : value })} />
        </label>
        <label className="flex min-w-0 flex-col gap-2">
          阻塞原因
          <Picker label="阻塞原因" value={block || "all"} options={options({ all: "不限", ...blocks })}
            change={value => change({ ...draft, block: value === "all" ? "" : value })} />
        </label>
        <label className="flex min-w-0 flex-col gap-2">
          集数
          <Input value={episode} inputMode="numeric" placeholder="全部分集" aria-invalid={invalid}
            onChange={event => change({ ...draft, episode: event.target.value })} />
          {invalid && <span role="alert" className="text-destructive">请输入有效集数</span>}
        </label>
        <label className="flex min-w-0 flex-col gap-2">
          场次编号
          <Input value={scene} maxLength={32} placeholder="场计划和镜头审定"
            onChange={event => change({ ...draft, scene: event.target.value })} />
        </label>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" disabled={invalid} onClick={submit}>筛选</Button>
        <span className="text-muted-foreground">
          {filter.across ? "可访问的试点项目" : "当前项目"} · {filters[filter.mode as keyof typeof filters]}
          {filter.phase && " · " + types[filter.phase]}{filter.block && " · " + blocks[filter.block]}
          {filter.episode && " · 第 " + filter.episode + " 集"}{filter.scene && " · 场 " + filter.scene}
        </span>
      </div>
      <TaskList {...props} key={JSON.stringify(filter)} filter={filter} />
    </div>
  )
}

export function WorkInbox(props: Props) {
  const query = useSearchParams().get("inbox")
  const [open, toggle] = useState(!!query)
  const stored = new URLSearchParams(query ?? "")
  const mode = stored.get("mode") ?? "OWNER"
  const initial = {
    mode, across: stored.get("across") === "true", phase: stored.get("phase") ?? "",
    episode: stored.get("episode") ?? "", scene: stored.get("scene") ?? "", block: stored.get("block") ?? "",
  }
  if (!Object.hasOwn(filters, mode) || mode === "TEAM" && !props.policy.canManage ||
      initial.phase && !Object.hasOwn(types, initial.phase) || initial.block && !Object.hasOwn(blocks, initial.block)) {
    return <p role="alert" className="text-sm">待办筛选无效，请从项目重新进入工作台。</p>
  }
  return (
    <details open={open} className="min-w-0 text-sm" onToggle={event => toggle(event.currentTarget.open)}>
      <summary className="cursor-pointer py-2 font-medium">制作待办</summary>
      {open && <Query {...props} initial={initial} />}
    </details>
  )
}
