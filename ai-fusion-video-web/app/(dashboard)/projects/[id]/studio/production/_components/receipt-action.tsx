"use client"

import { Button } from "@/components/ui/button"
import type { Props, Take } from "./types"

const labels = {
  RECHECK: "核对原任务",
  RETRY_INGEST: "重试转存",
  RECEIVE_LATE: "接收迟到回片",
}

type Receipt = Pick<Take, "takeId" | "revision" | "recovery" | "publicTaskId" | "reviewExpected">

export function ReceiptAction({ row, busy, edit, send }: Pick<Props, "busy" | "edit" | "send"> & { row: Receipt }) {
  const recovery = row.recovery
  return (
    <div className="flex min-w-0 basis-full flex-col gap-2 text-sm">
      <span className="break-all text-muted-foreground">任务号 {row.publicTaskId}</span>
      {edit && recovery && (
        <div className="flex flex-wrap items-center gap-2">
          <Button variant="outline" disabled={busy} onClick={() => send("/h3/takes/recover", {
            take: { id: row.takeId, version: row.revision },
            ...recovery,
          })}>{labels[recovery.action]}</Button>
          <span className="text-muted-foreground">
            仅接收原任务结果，回片需另行审定。{row.reviewExpected && "入库后将按原计划调用审查模型，可能产生费用。"}
          </span>
        </div>
      )}
    </div>
  )
}
