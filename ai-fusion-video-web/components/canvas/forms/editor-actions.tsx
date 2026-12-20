"use client"

import { useEditorHost, type Target } from "@/components/editor-host/editor-host"
import type { CanvasResource } from "@/lib/canvas/types"
import type { CanvasLibraryEntry } from "@/lib/canvas/resource-library"
import { CanvasButton } from "../ui/canvas-button"

type Props = {
  entry: CanvasLibraryEntry
  library: CanvasLibraryEntry[]
  resource: CanvasResource
  blocked: boolean
}

export function CanvasEditorActions({ entry, library, resource, blocked }: Props) {
  const host = useEditorHost()
  if (!host?.catalog.length || resource.header.deleted) {
    return null
  }
  const { id, version, type } = entry.ref
  const video = resource.data.generatedVideoUrl || resource.data.videoUrl
  const actions: { name: string; target: Target }[] = []
  if (type === "shot" && typeof video === "string" && video.startsWith("media://")) {
    actions.push({ name: "拉片", target: { subject: { kind: type, id: String(id), version }, shotId: String(id) } })
  }
  if (type === "storyboardScene" || type === "shot") {
    const scene = type === "shot" ? library.find(item =>
      item.ref.type === "storyboardScene" && entry.parent === "storyboardScene:" + item.ref.id) : entry
    if (scene && Number.isSafeInteger(scene.ref.id)) {
      actions.push({
        name: "预演", target: {
          subject: { kind: "storyboardScene", id: String(scene.ref.id), version: scene.ref.version },
          shotId: type === "shot" ? String(id) : undefined,
        },
      })
    }
  }
  if (type === "assetItem" && typeof resource.data.imageUrl === "string" && resource.data.imageUrl.startsWith("media://")) {
    actions.push({ name: "编辑图片", target: { subject: { kind: type, id: String(id), version } } })
  }
  if (type === "scriptScene") {
    actions.push({ name: "修订剧本", target: { subject: { kind: type, id: String(id), version } } })
  }
  const enabled = actions.filter(({ target }) => host.catalog.some(item =>
    item.entries.includes("canvas") && item.subjects.includes(target.subject.kind)))
  if (!enabled.length) {
    return null
  }
  return (
    <div className="flex flex-wrap gap-1">
      {enabled.map(({ name, target }) => (
        <CanvasButton key={name} variant="secondary" disabled={blocked || host.busy ||
          version !== resource.header.version || !Number.isSafeInteger(id)}
          title={blocked ? "请先保存节点修改" : name}
          onClick={() => host.open({ ...target, entry: "canvas" })}>{name}</CanvasButton>
      ))}
    </div>
  )
}
