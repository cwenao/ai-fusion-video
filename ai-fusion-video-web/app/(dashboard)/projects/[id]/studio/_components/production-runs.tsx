"use client"

import Link from "next/link"
import { useParams } from "next/navigation"
import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { RecordPage } from "@/components/editor-host/record-page"
import type { EditorApi } from "@/lib/api/production/editor"
import { Picker } from "../production/_components/picker"
import { useMembers } from "../production/_components/selection-stage"
import { stateName } from "../production/_components/types"

const kinds: Record<string, string> = {
  TAKE: "原片", SEGMENT: "补拍", EXPORT: "交付", PREVIS_MEDIA: "预演入库", H3_REFERENCE: "参考截段",
  ART: "美术导出", ART_PATCH: "局部合成", ART_TEXTURE: "贴图", ART_MODEL: "蒙版修补",
  LOCAL_MODEL: "离线处理", TRACK: "选区跟踪",
}
const states = ["QUEUED", "RUNNING", "TRANSFERRING", "INGESTING", "UNKNOWN_SUBMISSION", "NEEDS_REVIEW",
  "CANCEL_REQUESTED", "CANCELLED", "LATE_RESULT", "FAILED", "INGEST_FAILED", "ANALYSIS_FAILED", "READY",
  "RETRIED", "PUBLISHED", "ACCEPTED", "RETURNED", "NO_SOFT_EDGE"]
type Run = {
  kind: string; actor: string; created: string; state: string; edition: number
  scene?: string; version?: number; sceneNumber?: string
}

function Filter({ api }: { api: EditorApi }) {
  const { id } = useParams<{ id: string }>()
  const { members, error } = useMembers()
  const [state, select] = useState("all")
  const [actor, choose] = useState("all")
  const [scene, change] = useState("")
  const [start, from] = useState("")
  const [end, until] = useState("")
  const [url, load] = useState("/production/runs?")
  const [tick, reload] = useState(0)
  const invalid = !!start && !!end && Date.parse(start) >= Date.parse(end)
  function search() {
    const params = new URLSearchParams()
    if (scene.trim()) {
      params.set("scene", scene.trim())
    }
    if (actor !== "all") {
      params.set("actor", actor)
    }
    if (state !== "all") {
      params.set("state", state)
    }
    if (start) {
      params.set("start", new Date(start).toISOString())
    }
    if (end) {
      params.set("end", new Date(end).toISOString())
    }
    load("/production/runs?" + params)
    reload(n => n + 1)
  }
  return (
    <div className="flex min-w-0 flex-col gap-3 p-1">
      <div className="grid min-w-0 gap-3 sm:grid-cols-2 xl:grid-cols-3">
        <label className="flex min-w-0 flex-col gap-2">场次编号
          <Input value={scene} maxLength={32} onChange={event => change(event.target.value)} placeholder="原片和补拍" />
        </label>
        <label className="flex min-w-0 flex-col gap-2">提交人
          <Picker label="提交人" value={actor} change={choose} options={[{ value: "all", label: "所有成员" },
            ...members.map(m => ({ value: String(m.person.userId), label: m.person.name }))]} />
        </label>
        <label className="flex min-w-0 flex-col gap-2">状态
          <Picker label="任务状态" value={state} change={select} options={[{ value: "all", label: "全部状态" },
            ...states.map(value => ({ value, label: stateName(value) }))]} />
        </label>
        <label className="flex min-w-0 flex-col gap-2">提交时间从
          <Input type="datetime-local" value={start} onChange={e => from(e.target.value)} />
        </label>
        <label className="flex min-w-0 flex-col gap-2">提交时间至（不含）
          <Input type="datetime-local" value={end} aria-invalid={invalid} onChange={e => until(e.target.value)} />
          {invalid && <span role="alert">结束时间须晚于开始时间</span>}
        </label>
        <Button variant="outline" className="self-end justify-self-start" disabled={invalid} onClick={search}>查询任务</Button>
      </div>
      {error && <p role="alert">{error}</p>}
      <RecordPage<Run> key={tick} api={api} url={url} row={row => (
        <>
          <div className="min-w-0 grow basis-48">
            <p>{kinds[row.kind]} · 第 {row.edition} 版 · {stateName(row.state)}</p>
            <p className="text-muted-foreground">{row.scene && "场 " + (row.sceneNumber || row.scene) + " · "}
              {members.find(m => String(m.person.userId) === row.actor)?.person.name ?? "成员 " + row.actor}
              {" · "}{new Date(row.created).toLocaleString()}</p>
          </div>
          {row.scene && <Button variant="outline" nativeButton={false}
            render={<Link href={"/projects/" + id + "/studio/production?scene=" + row.scene +
              "&version=" + row.version + "&task=TAKES"} />}>查看原片</Button>}
        </>
      )} />
    </div>
  )
}

export function ProductionRuns({ api }: { api: EditorApi }) {
  const [open, toggle] = useState(false)
  return (
    <details className="min-w-0 text-sm" onToggle={event => toggle(event.currentTarget.open)}>
      <summary className="cursor-pointer py-2 font-medium">项目制作任务</summary>
      {open && <Filter api={api} />}
    </details>
  )
}
