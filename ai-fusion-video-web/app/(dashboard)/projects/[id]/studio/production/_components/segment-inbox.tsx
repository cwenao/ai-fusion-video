"use client"

import { useEffect, useState } from "react"
import { GenerationReviewBadge } from "@/components/generation-review/generation-review-badge"
import { PrevisReference } from "./previs-reference"
import { ReceiptAction } from "./receipt-action"
import { ManagedVideo } from "@/components/media/managed-video"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { unavailable } from "./repair-list"
import type { FrozenPreview } from "./plan-editor"
import {
  activeStates, sourceName, stateName, type Props, type Mapping, type SegmentCandidate, type Replacement,
} from "./types"

type InboxProps = Props & {
  takeId: string
  mapping: Mapping
  edits: Replacement[]
  append: (item: Replacement) => void
  retry: (preview: FrozenPreview) => void
  openMap: (mapping: Mapping) => void
}

type Page = { items: SegmentCandidate[]; hasMore: boolean }

export function SegmentInbox(props: InboxProps) {
  const { api, data, takeId } = props
  const [result, show] = useState<Page>()
  const [error, fail] = useState("")
  const [page, go] = useState(1)
  const [tick, refresh] = useState(0)
  useEffect(() => {
    let live = true
    let timer: ReturnType<typeof setTimeout>
    async function load() {
      try {
        const result = await api.get<Page>(`/h3/takes/${takeId}/segments?page=${page}`)
        if (live) {
          show(result)
          fail("")
          if (result.items.some(item => activeStates.has(item.state))) {
            timer = setTimeout(load, 3000)
          }
        }
      } catch (cause) {
        if (live) {
          show(undefined)
          fail(getApiErrorMessage(cause))
        }
      }
    }
    void load()
    return () => {
      live = false
      clearTimeout(timer)
    }
  }, [api, takeId, page, data, tick])
  if (error) {
    return (
      <div role="alert" className="flex items-center gap-2">
        {error}<Button variant="outline" onClick={() => refresh(n => n + 1)}>重试读取补拍</Button>
      </div>
    )
  }
  if (!result) {
    return <p>正在读取补拍记录</p>
  }
  return (
    <section className="flex min-w-0 flex-col gap-3 text-sm">
      <div className="flex flex-wrap items-center gap-2">
        <h4 className="mr-auto font-medium">补拍候选</h4>
        {page > 1 && <Button variant="ghost" onClick={() => go(page - 1)}>上一页</Button>}
        {result.hasMore && <Button variant="ghost" onClick={() => go(page + 1)}>下一页</Button>}
      </div>
      {!result.items.length && <p className="text-muted-foreground">暂无补拍记录</p>}
      {result.items.map(row => <Candidate key={row.takeId} {...props} row={row} />)}
    </section>
  )
}

function Candidate({ row, api, busy, edit, send, mapping, edits, append, retry, openMap, data }: InboxProps & {
  row: SegmentCandidate
}) {
  const { start, end, cutMap, regionId } = row.segment
  const [from, setFrom] = useState("0")
  const [opening, wait] = useState(false)
  const [error, fail] = useState("")
  async function restore() {
    wait(true)
    fail("")
    try {
      const map = await api.get<Mapping>(`/h3/takes/${row.segment.takeId}/cut-maps/${cutMap.id}`)
      openMap(map)
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  const same = mapping.id === cutMap.id
  const region = mapping.body.cuts.regions[mapping.body.regionIds.indexOf(regionId)]
  const locked = same && data.selections.some(r => r.state === "LOCKED" && region.shotIds.includes(r.body.shot.id))
  const problem = locked ? "请先解锁镜头" : unavailable(edits, start, end)
  const valid = /^\d{1,5}$/.test(from) && Number(from) <= row.sourceFrames - (end - start)
  const version = { id: row.takeId, version: row.revision }
  return (
    <article className="flex min-w-0 flex-col gap-3 border-t border-border/20 p-1 pt-3">
      {row.previs && <PrevisReference link={row.previs} shotId={same && region.shotIds.length === 1 ? region.shotIds[0] : undefined} />}
      <div className="flex flex-wrap items-center gap-2">
        <span>帧 {start} – {end} · {stateName(row.state)}{row.segment.retryOf && " · 重试"}</span>
        {!same && (
          <Button variant="ghost" disabled={opening || busy || edits.length > 0}
            onClick={restore}>切换到原分段</Button>
        )}
        {!same && edits.length > 0 && <span>切换前请先完成试剪或移除已选片段</span>}
        {error && <span role="alert">{error}</span>}
        {edit && row.canRetryAnalysis && (
          <Button variant="outline" disabled={busy} onClick={() => send("/h3/takes/retry-analysis", version)}>重试分析</Button>
        )}
        {edit && ["QUEUED", "RUNNING", "INGESTING"].includes(row.state) && (
          <Button variant="outline" disabled={busy} onClick={() => send(`/h3/takes/${row.takeId}/cancel`,
            { expectedRevision: row.revision, reason: "取消本段补拍" })}>取消补拍</Button>
        )}
        {edit && same && row.state === "FAILED" && (
          <Button variant="outline" disabled={busy || locked}
            onClick={() => send<FrozenPreview>("/h3/segments/retry-plan", version, retry)}>重新预检此段</Button>
        )}
      </div>
      {row.reason && <p className="text-muted-foreground">{row.reason}</p>}
      {row.publicTaskId && row.state !== "READY" && <ReceiptAction row={row} busy={busy} edit={edit} send={send} />}
      {row.state === "READY" && (
        <details>
          <summary className="cursor-pointer">查看回片 · {row.sourceFrames} 帧 · {row.fpsNum}/{row.fpsDen} fps</summary>
          <div className="flex min-w-0 flex-col gap-3 p-1 pt-3">
            <ManagedVideo src={sourceName(row.source)} preload="none" controls className="aspect-video w-full max-w-lg rounded-xl bg-muted" />
            {row.reviewExpected && <div><GenerationReviewBadge expected source={sourceName(row.source)} /></div>}
            {same && edit && (
              <>
                <label className="flex min-w-0 max-w-xs flex-col gap-2">补拍素材入帧
                  <Input type="number" min={0} max={row.sourceFrames - (end - start)} aria-invalid={!valid}
                    value={from} disabled={locked} onChange={e => setFrom(e.target.value)} />
                </label>
                {!valid && <p role="alert">请前移素材入点或选择更长的回片</p>}
                {problem && <p role="status">{problem}</p>}
                <div>
                  <Button variant="outline" disabled={!!problem || busy || !valid}
                    onClick={() => append({ regionId, start, end, source: row.source, sourceStart: Number(from), candidate: version })}>
                    加入试剪
                  </Button>
                </div>
              </>
            )}
          </div>
        </details>
      )}
    </article>
  )
}
