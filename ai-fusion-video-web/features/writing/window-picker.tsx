"use client"

import { useEffect, useState } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"
import type { DialogueWindow, Session } from "@/lib/editor/types"

type Page = {
  items: { episodeNumber: number; window: DialogueWindow; excerpt: string }[]
  hasMore: boolean
}

export function windowTitle(value: DialogueWindow) {
  return "场 " + value.sceneId + " · 镜头 " + value.shotId + " v" + value.version +
    " · 场内 " + (value.startMs / 1000).toFixed(3) + "–" + (value.endMs / 1000).toFixed(3) + " 秒"
}

type Props = {
  api: EditorApi
  session: Session
  current?: DialogueWindow
  update: (value?: DialogueWindow) => void
}

function Choices({ api, session, page, move, update }: Props & { page: number; move: (value: number) => void }) {
  const [data, show] = useState<Page>()
  const [error, fail] = useState("")
  useEffect(() => {
    let live = true
    const scene = session.snapshot.subject
    void api.get<Page>("/writing-stages/" + scene.id + "/windows?version=" + scene.version + "&page=" + page, session)
      .then(result => {
        if (live) {
          show(result)
        }
      }).catch(cause => {
        if (live) {
          fail(getApiErrorMessage(cause))
        }
      })
    return () => {
      live = false
    }
  }, [api, session, page])
  return (
    <div className="flex min-w-0 flex-col gap-2 p-1">
      <p className="text-muted-foreground">请选择关联分集中的镜头。时段随修改后的正文送审。</p>
      {error ? <p role="alert" className="text-destructive">{error}</p> :
        !data ? <p role="status">正在读取镜头…</p> :
          !data.items.length && <p>暂无可用时段，请核对分集关联和镜头时长。</p>}
      <ol className="divide-y divide-border/20">
        {data?.items.map(row => (
          <li key={row.window.shotId} className="flex min-w-0 flex-wrap items-center gap-2 py-2">
            <div className="min-w-0 grow basis-52 wrap-anywhere">
              <p>第 {row.episodeNumber} 集 · {windowTitle(row.window)}</p>
              <p className="whitespace-pre-wrap text-muted-foreground">对白摘录 · {row.excerpt || "—"}</p>
            </div>
            <Button variant="outline" onClick={() => update(row.window)}>关联此镜</Button>
          </li>
        ))}
      </ol>
      <div className="flex flex-wrap gap-2">
        <Button variant="ghost" disabled={!page} onClick={() => move(page - 1)}>上一页</Button>
        <Button variant="ghost" disabled={!data?.hasMore} onClick={() => move(page + 1)}>下一页</Button>
      </div>
    </div>
  )
}

export function WindowPicker(props: Props) {
  const [open, toggle] = useState(false)
  const [page, move] = useState(0)
  return (
    <div className="flex min-w-0 flex-col gap-2 text-sm sm:col-span-2">
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" aria-expanded={open} onClick={() => toggle(!open)}>
          {open ? "收起镜头" : props.current ? "更换对白时段" : "关联对白时段"}
        </Button>
        {props.current && <Button variant="ghost" onClick={() => props.update()}>移除关联</Button>}
      </div>
      {open && <Choices key={page} {...props} move={move} page={page} update={value => {
        props.update(value)
        toggle(false)
      }} />}
    </div>
  )
}
