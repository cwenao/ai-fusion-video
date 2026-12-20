"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import type { Previs } from "@/lib/editor/types"
import { retime } from "@/lib/editor/staging"

export function TimingControl({ value, index, change }: {
  value: Previs; index: number; change: (value: Previs) => void
}) {
  const { startMs, endMs } = value.shots[index]
  const [duration, input] = useState(String((endMs - startMs) / 1000))
  const length = Math.round(Number(duration) * 1000)
  const total = value.shots.at(-1)!.endMs + length - (endMs - startMs)
  const valid = /^\d+(\.\d{1,2})?$/.test(duration) && length > 0 && length <= 86400000 && total <= 2147483647
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <label className="flex min-w-0 flex-col gap-2 text-sm">
        镜头时长（秒）
        <Input type="number" value={duration} min={0.01} step={0.01} max={86400}
          aria-invalid={!valid} onChange={event => input(event.target.value)} />
      </label>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-xs text-muted-foreground">{valid ? `调整后全场 ${total / 1000} 秒` : "请输入正数，最多两位小数"}</span>
        <Button variant="outline" disabled={!valid || length === endMs - startMs}
          onClick={() => change(retime(value, index, length))}>调整时长</Button>
      </div>
    </div>
  )
}
