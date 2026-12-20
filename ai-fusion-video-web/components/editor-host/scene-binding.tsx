"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import type { World } from "@/lib/editor/truman"
import type { Shot } from "@/lib/editor/types"

interface Props {
  camera: number
  shot: number
  duration: number
  storyboard: Shot[]
  world: World
  change: (world: World) => void
  editable: boolean
}

export function SceneBinding({ camera, shot, duration, storyboard, world, change, editable }: Props) {
  const [selected, select] = useState<string | null>(null)
  const links = world.links ?? []
  const linked = links.find(item => item.camera === camera && item.shot === shot)
  const title = (item: Shot, index: number) => `镜头 ${index + 1} · ${item.action.slice(0, 40)}`
  if (linked) {
    const index = storyboard.findIndex(item => item.shot.id === linked.shotId)
    return (
      <div className="flex min-w-0 flex-col gap-2 text-sm">
        <span className="text-muted-foreground">已绑定分镜</span>
        <span className="wrap-anywhere">{title(storyboard[index], index)}</span>
        {editable && (
          <Button variant="outline" className="self-start" onClick={() => {
            select(null)
            change({ ...world, links: links.filter(item => item !== linked) })
          }}>解除绑定</Button>
        )}
      </div>
    )
  }
  if (!editable) {
    return <p className="text-sm text-muted-foreground">未绑定分镜</p>
  }
  const taken = new Set(links.map(item => item.shotId))
  const items = storyboard.flatMap((item, i) => item.endMs - item.startMs === duration && !taken.has(item.shot.id)
    ? [{ value: item.shot.id, label: title(item, i) }] : [])
  if (!items.length) {
    return <p className="text-sm text-muted-foreground">没有时长为 {duration / 1000} 秒的未绑定分镜</p>
  }
  const value = items.some(item => item.value === selected) ? selected : null
  return (
    <div className="flex min-w-0 flex-col gap-2 text-sm">
      <label className="flex min-w-0 flex-col gap-2">
        绑定分镜 · {duration / 1000} 秒
        <Select value={value} items={items} onValueChange={select}>
          <SelectTrigger aria-label="绑定分镜" className="w-full min-w-0">
            <SelectValue placeholder="选择同等时长的分镜" />
          </SelectTrigger>
          <SelectContent>
            <SelectGroup>
              {items.map(item => <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>)}
            </SelectGroup>
          </SelectContent>
        </Select>
      </label>
      <Button variant="outline" className="self-start" disabled={!value}
        onClick={() => value && change({ ...world, links: [...links, { camera, shot, shotId: value }] })}>
        绑定
      </Button>
    </div>
  )
}
