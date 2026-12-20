import type { Desk, Dip, Still } from "./types"

export const directions = [
  { value: "none", label: "固定" },
  { value: "IN", label: "推近" },
  { value: "OUT", label: "拉远" },
  { value: "LEFT", label: "左移" },
  { value: "RIGHT", label: "右移" },
]

export function motionTitle({ move }: Still) {
  return move ? directions.find(item => item.value === move.direction)!.label + " · " + move.zoomPercent + "%" : "固定"
}

export function cameraStyle({ move, frames }: Still, frame: number) {
  if (!move) {
    return
  }
  const progress = frame / (frames - 1)
  const amount = move.zoomPercent / 100 - 1
  const value = move.direction === "IN" ? progress : move.direction === "OUT" ? 1 - progress : 1
  const pan = move.direction === "LEFT" ? progress - 0.5 : move.direction === "RIGHT" ? 0.5 - progress : 0
  return { transform: `translateX(${pan * amount * 100}%) scale(${1 + amount * value})` }
}

export type DipRow = { id: string; fromRegion: string; toRegion: string; frames: string }
export type Clips = Desk["sequence"]["clips"]

export function prepareDips(clips: Clips, rows: DipRow[]) {
  const indices = rows.map(row => clips.findIndex((clip, index) =>
    row.fromRegion === clip.regionId && row.toRegion === clips[index + 1]?.regionId))
  const errors = rows.map((row, index) => ({
    position: indices[index] < 0 || indices.indexOf(indices[index]) !== index,
    frames: !/^\d+$/.test(row.frames) || Number(row.frames) < 1 || Number(row.frames) > 120,
  }))
  const valid = !errors.some(error => error.frames || error.position)
  const value: Dip[] = rows.map(({ fromRegion, toRegion, frames }) => ({ fromRegion, toRegion, frames: Number(frames) }))
    .sort((a, b) => clips.findIndex(c => c.regionId === a.fromRegion) - clips.findIndex(c => c.regionId === b.fromRegion))
  return { valid, errors, value }
}

// 播放序号可以改变。任何一项引用发生变化，都需要剪辑明确重新载入选片。
export function sameClips(current: Clips, local: Clips) {
  const byRegion = new Map(current.map(item => [item.regionId, item]))
  return byRegion.size === current.length && local.length === current.length && local.every(item => {
    const saved = byRegion.get(item.regionId)
    byRegion.delete(item.regionId)
    return saved && saved.partOrder === item.partOrder && saved.selection.id === item.selection.id &&
      saved.selection.version === item.selection.version
  })
}

export function moveClip(clips: Clips, from: number, to: number) {
  const result = clips.slice()
  result.splice(to, 0, ...result.splice(from, 1))
  return result.map((item, index) => ({ ...item, order: index + 1 }))
}
