"use client"

import Link from "next/link"
import { Button } from "@/components/ui/button"
import type { StoryboardScene, StoryboardItem } from "@/lib/api/storyboard"
import { useEditorHost } from "./editor-host"

export function SceneActions({ project, scene, items, selected }: {
  project: number
  scene: StoryboardScene
  items: StoryboardItem[]
  selected: number | null
}) {
  const host = useEditorHost()
  if (!host?.policy || (host.policy.mode === "LEGACY" && !host.policy.canManage)) {
    return null
  }
  const shot = items.find(item => item.id === selected)
  const video = shot?.generatedVideoUrl || shot?.videoUrl
  const valid = Number.isSafeInteger(scene.id) && (!shot || Number.isSafeInteger(shot.id))
  return (
    <div className="flex flex-wrap items-center gap-2">
      {host.catalog.some(d => d.editorId === "fusion.previs") && (
        <Button size="xs" variant="outline" disabled={!valid || !items.length || host.busy}
          onClick={() => host.open({
            subject: { kind: "storyboardScene", id: String(scene.id), version: scene.version },
            shotId: shot && String(shot.id),
          })}>预演</Button>
      )}
      {host.catalog.some(d => d.editorId === "fusion.cuts") && (
        <Button size="xs" variant="outline" title="选中已绑定托管视频的镜头后拉片"
          disabled={!valid || !video?.startsWith("media://") || host.busy} onClick={() => shot && host.open({
            subject: { kind: "shot", id: String(shot.id), version: shot.version }, shotId: String(shot.id),
          })}>拉片</Button>
      )}
      {host.policy.mode !== "LEGACY" && valid && items.length > 0 && (
        <Button size="xs" variant="outline" nativeButton={false}
          render={<Link href={`/projects/${project}/studio/production?scene=${scene.id}&version=${scene.version}`} />}>
          整场制作
        </Button>
      )}
      <Button size="xs" variant="ghost" nativeButton={false} render={<Link href={`/projects/${project}/studio`} />}>制剧工作台</Button>
    </div>
  )
}
