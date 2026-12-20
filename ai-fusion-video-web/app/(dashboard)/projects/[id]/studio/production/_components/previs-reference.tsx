"use client"

import { useEffect, useState } from "react"
import { useEditorHost } from "@/components/editor-host/editor-host"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { Picker } from "./picker"
import type { PrevisLink, Props, Ref } from "./types"

type ListPage = { items: PrevisLink[]; hasMore: boolean }
type Origin = {
  kind: "PLAN" | "IMPORT" | "SEGMENT" | "MEDIA" | "REMAPPED"
  shotId: string
  sourceFrame: number
  previs?: PrevisLink
}

const sources = {
  PLAN: "整场计划", IMPORT: "手工登记", SEGMENT: "补拍计划", MEDIA: "手工替换", REMAPPED: "补拍后改绑",
}

function edition(link: PrevisLink) {
  return `第 ${link.revision} 版 · ${link.documentId.slice(0, 8)}`
}

export function PrevisReference({ link, shotId }: { link: PrevisLink; shotId?: string }) {
  const host = useEditorHost()
  const available = host?.catalog.some(entry => entry.editorId === "fusion.previs")
  return (
    <div className="flex min-w-0 flex-wrap items-center gap-2 text-sm">
      <span title={link.contentDigest}>锁时预演 · {edition(link)}</span>
      {host && available ? (
        <Button variant="outline" disabled={host.busy} onClick={() => host.open({
          entry: "review", subject: link.subject, documentId: link.documentId, revision: link.revision,
          expectedDigest: link.contentDigest, shotId,
        })}>{shotId ? "回看当时机位" : "查看预演"}</Button>
      ) : <span className="text-muted-foreground">预演暂不可用</span>}
    </div>
  )
}

export function PrevisPicker({ api, scene, value, change, busy }: Pick<Props, "api" | "busy"> & {
  scene: Ref
  value?: PrevisLink
  change: (value?: PrevisLink) => void
}) {
  const host = useEditorHost()
  const [items, list] = useState<PrevisLink[]>()
  const [pending, wait] = useState(false)
  const [error, fail] = useState("")
  const [more, extend] = useState(false)
  if (!host?.catalog.some(entry => entry.editorId === "fusion.previs")) {
    return null
  }
  async function load() {
    wait(true)
    fail("")
    try {
      const before = items?.at(-1)?.revisionId
      const path = `/h3/previs?sceneId=${scene.id}&version=${scene.version}`
      const page = await api.get<ListPage>(before ? path + "&before=" + before : path)
      list([...(items ?? []), ...page.items])
      extend(page.hasMore)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  if (value) {
    return (
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <PrevisReference link={value} />
        <Button variant="ghost" disabled={busy} onClick={() => {
          list(undefined)
          extend(false)
          fail("")
          change()
        }}>取消关联</Button>
      </div>
    )
  }
  return (
    <div className="flex min-w-0 flex-col gap-2 text-sm">
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        {!!items?.length && (
          <div className="w-64 max-w-full">
            <Picker label="选择锁时预演" value="" disabled={busy || pending}
              options={items.map(row => ({ value: row.revisionId, label: edition(row) }))}
              change={id => change(items.find(row => row.revisionId === id))} />
          </div>
        )}
        {items?.length === 0 && <span>暂无与本场分镜一致的共享锁时预演</span>}
        {(!items || !items.length || more) && (
          <Button variant="ghost" disabled={busy || pending} onClick={load}>
            {pending ? "正在读取" : error ? "重试" : !items ? "关联预演" : more ? "加载更多" : "刷新预演"}
          </Button>
        )}
        {items && items.length > 0 && (
          <Button variant="ghost" disabled={busy || pending} onClick={() => {
            list(undefined)
            extend(false)
            fail("")
          }}>收起</Button>
        )}
        <span className="text-xs text-muted-foreground">可选，仅用于审片时回看</span>
      </div>
      {error && <p role="alert">{error}</p>}
    </div>
  )
}

export function FrameOrigin({ api, selection, order, frame }: Pick<Props, "api"> & {
  selection: string; order: number; frame: number
}) {
  const [origin, set] = useState<Origin>()
  const [error, fail] = useState("")
  const [attempt, reload] = useState(0)
  useEffect(() => {
    let live = true
    api.get<Origin>(`/selections/${selection}/parts/${order}/previs?frame=${frame}`).then(value => {
      if (live) {
        set(value)
      }
    }).catch(cause => {
      if (live) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      live = false
    }
  }, [api, selection, order, frame, attempt])
  if (error) {
    return (
      <div role="alert" className="flex flex-wrap items-center gap-2">
        预演关联读取失败。{error}
        <Button variant="ghost" onClick={() => {
          fail("")
          reload(n => n + 1)
        }}>重试</Button>
      </div>
    )
  }
  if (!origin) {
    return <p role="status">正在核对预演来源</p>
  }
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <p>
        帧 {frame} · {sources[origin.kind]}
        {origin.sourceFrame !== frame && " · 来源帧 " + origin.sourceFrame}
      </p>
      {origin.previs ? <PrevisReference link={origin.previs} shotId={origin.shotId} /> :
        <span className="text-muted-foreground">{origin.kind === "REMAPPED" ?
          "补拍时未关联此镜头" : "此帧未关联预演"}</span>}
    </div>
  )
}
