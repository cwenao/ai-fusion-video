import type { Speed, Source, Still } from "./types"

export type PreviewSpan = {
  start: number
  end: number
  fpsNum: number
  fpsDen: number
  audioIn: number
  audioOut: number
  keepAudio: boolean
  speed?: Speed
  source: Source
  still?: Still
}
export type Preview = {
  digest: string
  spans: PreviewSpan[]
  fades: { cutFrame: number; frames: number }[]
  cues: { startMs: number; endMs: number; text: string }[]
}

// 时间线位置按交付采样点累计，转场独立按输出帧数定位。原声入点已包含文件的画面起始偏移。
export function playback(preview: Preview) {
  let frames = 0
  let length = 0
  const parts = preview.spans.map(span => {
    const speed = span.speed === "DOUBLE" ? 2 : span.speed === "HALF" ? 0.5 : 1
    const count = Math.ceil((span.end - span.start) / speed)
    const fps = span.fpsNum / span.fpsDen
    const samples = span.speed ? Math.round(48000 * count / fps) : span.audioOut - span.audioIn
    const part = { span, speed, count, fps, first: frames, start: length, end: length + samples }
    frames += count
    length += samples
    return part
  })
  return { ...preview, parts, length, frames }
}

export function frameAt(plan: ReturnType<typeof playback>, sample: number) {
  const part = plan.parts.find(item => sample < item.end)!
  const local = Math.min(part.count - 1, Math.floor((sample - part.start) * part.fps / 48000))
  const frame = part.first + local
  const fade = plan.fades.find(row => frame >= row.cutFrame - row.frames && frame < row.cutFrame + row.frames)
  const opacity = fade ? Math.abs(frame - fade.cutFrame) / fade.frames : 1
  let left = 0
  let right = plan.cues.length
  while (left < right) {
    const mid = (left + right) >> 1
    if (plan.cues[mid].endMs * 48 <= sample) {
      left = mid + 1
    } else {
      right = mid
    }
  }
  const cue = plan.cues[left]
  return { part, local, frame, opacity, text: cue && cue.startMs * 48 <= sample ? cue.text : "" }
}
