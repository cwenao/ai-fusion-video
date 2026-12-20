"use client"

import { useEffect, useState, type ReactNode } from "react"
import { Button } from "@/components/ui/button"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"

type Page<T> = { items: T[]; hasMore: boolean }

export function RecordPage<T>({ api, url, row }: {
  api: EditorApi
  url: string
  row: (item: T) => ReactNode
}) {
  const [page, change] = useState(1)
  const [tick, retry] = useState(0)
  const [result, show] = useState<Page<T>>()
  const [error, fail] = useState("")
  useEffect(() => {
    let live = true
    void api.get<Page<T>>(url + "&page=" + page).then(data => {
      if (live) {
        show(data)
      }
    }).catch(cause => {
      if (live) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      live = false
    }
  }, [api, url, page, tick])
  function load(value: number) {
    fail("")
    show(undefined)
    change(value)
    retry(n => n + 1)
  }
  if (error) {
    return <p role="alert">{error} <Button variant="ghost" onClick={() => load(page)}>重试</Button></p>
  }
  if (!result) {
    return <p role="status">正在读取记录…</p>
  }
  return (
    <>
      {!result.items.length && <p className="text-muted-foreground">暂无相关记录</p>}
      <ul className="divide-y divide-border/20">
        {result.items.map((item, index) => (
          <li className="flex flex-wrap items-center gap-2 py-3 wrap-anywhere" key={index}>{row(item)}</li>
        ))}
      </ul>
      {(page > 1 || result.hasMore) && (
        <div className="flex flex-wrap items-center gap-2">
          <Button variant="outline" disabled={page === 1} onClick={() => load(page - 1)}>上一页</Button>
          <span>第 {page} 页</span>
          <Button variant="outline" disabled={!result.hasMore} onClick={() => load(page + 1)}>下一页</Button>
        </div>
      )}
    </>
  )
}
