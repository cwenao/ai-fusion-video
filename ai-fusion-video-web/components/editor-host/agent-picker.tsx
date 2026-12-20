"use client"

import { useEffect, useState } from "react"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import type { EditorApi } from "@/lib/api/production/editor"
import { getApiErrorMessage } from "@/lib/api/api-error"

type Options = { enabled: boolean; items: { value: string; label: string }[] }

export function AgentPicker({ api, value, change, disabled }: {
  api: EditorApi
  value: string
  change: (credentialId: string) => void
  disabled: boolean
}) {
  const [options, show] = useState<Options>()
  const [error, fail] = useState("")
  const [tick, refresh] = useState(0)
  useEffect(() => {
    let live = true
    void api.get<Options>("/agent-credentials").then(result => {
      if (live) {
        show(result)
        fail("")
      }
    }).catch(cause => {
      if (live) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      live = false
    }
  }, [api, tick])
  if (error) {
    return (
      <div role="alert" className="flex flex-wrap items-center gap-2">
        {error}<Button variant="ghost" onClick={() => refresh(n => n + 1)}>重试</Button>
      </div>
    )
  }
  if (!options) {
    return <p>正在读取项目凭证</p>
  }
  if (!options.enabled) {
    return <p>项目 MCP 未启用</p>
  }
  if (!options.items.length) {
    return <p>请先创建本项目的读写凭证</p>
  }
  return (
    <Select items={options.items} value={value || null} disabled={disabled}
      onValueChange={id => change(id ?? "")}>
      <SelectTrigger aria-label="Agent 项目凭证" className="w-full min-w-0">
        <SelectValue placeholder="选择 Agent 的项目凭证" />
      </SelectTrigger>
      <SelectContent>
        <SelectGroup>
          {options.items.map(row => <SelectItem key={row.value} value={row.value}>{row.label}</SelectItem>)}
        </SelectGroup>
      </SelectContent>
    </Select>
  )
}
