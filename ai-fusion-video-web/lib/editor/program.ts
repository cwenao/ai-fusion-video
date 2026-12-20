import type { Scene } from "./truman"
import type { Rehearsal } from "./rehearsal"

export type Cue = { camera: number; shot: number; start: number; end: number; label: string; note?: string }
export type Playback = { time: number; running: boolean; blackout: boolean }
export type Timeline = { start: number; end: number; cues: Cue[] }

// 同时覆盖时按 front、段起点和原机位顺序选片。区间左闭右开，空档保留黑场。
export function cameraProgram(scene: Scene, data: Rehearsal): Timeline | undefined {
  const entries = (scene.cameras ?? []).flatMap((camera, i) => {
    const director = data.directors[i]
    if (!director.enabled) {
      return []
    }
    return (camera.shots ?? []).map((item, j) => ({
      camera: i, shot: j, label: camera.name, start: item.start, end: item.end, note: item.note,
      front: director.shots[j].front,
    }))
  })
  if (!entries.length) {
    return
  }
  const end = Math.max(data.duration, ...entries.map(entry => entry.end))
  const times = [...new Set([0, end, ...entries.flatMap(e => [e.start, e.end])])].sort((a, b) => a - b)
  entries.sort((a, b) => b.front - a.front || b.start - a.start || a.camera - b.camera)
  const cues: Cue[] = []
  for (let i = 0; i < times.length - 1; i++) {
    const start = times[i]
    const selected = entries.find(e => start >= e.start && start < e.end)
    const camera = selected?.camera ?? -1
    const shot = selected?.shot ?? -1
    const previous = cues.at(-1)
    if (previous && previous.camera === camera && previous.shot === shot) {
      previous.end = times[i + 1]
    } else {
      cues.push({ camera, shot, start, end: times[i + 1], label: selected?.label ?? "黑场", note: selected?.note })
    }
  }
  return { start: 0, end, cues }
}

export function currentCue(timeline: Timeline, time: number) {
  let low = 0
  let high = timeline.cues.length
  while (low + 1 < high) {
    const mid = (low + high) >>> 1
    if (timeline.cues[mid].start <= time) {
      low = mid
    } else {
      high = mid
    }
  }
  return timeline.cues[low]
}
