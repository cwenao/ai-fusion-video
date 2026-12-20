"use client"

import { useEffect, useState } from "react"
import { SafeImage } from "@/components/media/managed-image"
import { Button } from "@/components/ui/button"
import type { EditorApi } from "@/lib/api/production/editor"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { Session } from "@/lib/editor/types"

type Props = { api: EditorApi; session: Session }
type Page = {
  items: ({
    assetName: string
    itemName?: string
    itemId: string
    version: number
  } & ({ status: "READY"; mediaId: string; mediaVersion: number } |
    { status: "EMPTY" | "UNMANAGED" | "UNAVAILABLE" }))[]
  hasMore: boolean
}
const states = { EMPTY: "暂无图片", UNMANAGED: "尚未托管", UNAVAILABLE: "图片未就绪" }

function Images({ api, session, page, move }: Props & { page: number; move: (page: number) => void }) {
  const [data, show] = useState<Page>()
  const [error, fail] = useState("")
  useEffect(() => {
    let live = true
    const scene = session.snapshot.subject
    const path = "/writing-stages/" + scene.id + "/materials?version=" + scene.version + "&page=" + page
    void api.get<Page>(path, session).then(result => {
      if (live) {
        show(result)
      }
    }).catch(cause => {
      if (live) {
        show(undefined)
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      live = false
    }
  }, [api, session, page])

  return (
    <div className="flex min-w-0 flex-col gap-3 p-1 pt-3">
      {error ? <p role="alert">{error}</p> : !data ? <p role="status">正在读取造型…</p> :
        !data.items.length && <p>本场暂无关联造型</p>}
      <ul className="grid min-w-0 grid-cols-2 gap-3 md:grid-cols-4">
        {data?.items.map(row => (
          <li className="flex min-w-0 flex-col gap-1 wrap-anywhere" key={row.itemId}>
            {row.status === "READY" ?
              <SafeImage src={"media://" + row.mediaId} alt={row.assetName} loading="lazy"
                className="aspect-square w-full rounded-lg bg-muted object-contain" /> :
              <span className="text-muted-foreground">{states[row.status]}</span>}
            <span>{row.assetName} · {row.itemName || "—"} · v{row.version}</span>
          </li>
        ))}
      </ul>
      {(page > 0 || data?.hasMore) && <div className="flex flex-wrap gap-2">
        <Button variant="ghost" disabled={!page} onClick={() => move(page - 1)}>上一页</Button>
        <Button variant="ghost" disabled={!data?.hasMore} onClick={() => move(page + 1)}>下一页</Button>
      </div>}
    </div>
  )
}

export function SceneMaterials(props: Props) {
  const [open, toggle] = useState(false)
  const [page, move] = useState(0)
  return (
    <details className="min-w-0 text-sm" onToggle={event => toggle(event.currentTarget.open)}>
      <summary className="cursor-pointer py-2">本场关联造型 · 当前版本</summary>
      {open && <Images {...props} key={page} page={page} move={move} />}
    </details>
  )
}
