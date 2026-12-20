"use client"

import Link from "next/link"
import { useParams } from "next/navigation"
import { useState } from "react"
import { Button } from "@/components/ui/button"
import { RecordPage } from "@/components/editor-host/record-page"
import type { EditorApi } from "@/lib/api/production/editor"
import type { AssetItem } from "@/lib/api/asset"

const categories = { INPUT: "已提交生成", PLAN: "预检引用", VISUAL: "造型关联", CONTINUITY: "接镜复核" }
type Row = {
  kind: keyof typeof categories
  scene?: string
  sceneNumber?: string
  version?: number
  shot?: string
  shotNumber?: string
  plan?: number
  itemVersion?: number
  state?: string
}

export function AppearanceUsage({ item, api }: { item: AssetItem; api: EditorApi }) {
  const { id } = useParams<{ id: string }>()
  const [open, toggle] = useState(false)
  const url = "/production/appearances/" + item.id + "/usage?version=" + item.version
  return (
    <details className="min-w-0 text-sm" onToggle={event => toggle(event.currentTarget.open)}>
      <summary className="cursor-pointer py-2 font-medium">查看镜头和生成计划</summary>
      {open && <RecordPage<Row> key={url} api={api} url={url} row={row => {
        const params = new URLSearchParams()
        if (row.shot) {
          params.set("task", "SHOT_" + row.shot)
        }
        if (row.plan) {
          params.set("plan", String(row.plan))
        }
        return (
          <>
            <div className="min-w-0 grow basis-48">
              <p>{categories[row.kind]} · {row.scene ? "场 " + (row.sceneNumber || row.scene) : "未关联当前场次"}</p>
              {row.shot && <p>镜头 {row.shotNumber || row.shot}</p>}
              {row.plan && <p>计划第 {row.plan} 版 · 造型第 {row.itemVersion} 版
                {row.itemVersion !== item.version && " · 造型已更新"}</p>}
            </div>
            {row.scene && <Button variant="outline" nativeButton={false}
              render={<Link href={"/projects/" + id + "/studio/production?scene=" + row.scene + "&version=" +
                row.version + "&" + params} />}>查看</Button>}
          </>
        )
      }} />}
    </details>
  )
}
