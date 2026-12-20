import type { Ref } from "./types"

export const editorNames: Record<string, string> = {
  "fusion.art": "图片编辑",
  "fusion.sequence": "时间线编排",
  "fusion.sound": "声音与混音",
  "fusion.previs": "场次预演",
  "fusion.cuts": "原片拉片",
  "fusion.writing": "剧本修订",
}

export function entryOf(subject: Ref, shotId?: string) {
  if (subject.kind === "assetItem") {
    return "asset"
  }
  if (subject.kind === "scriptScene") {
    return "script"
  }
  return shotId ? "shot" : "scene"
}
