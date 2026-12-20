import type { AudioTrack, Desk, Media, Source } from "./types"

export function mediaKey(source: Source) {
  return [source.mediaId, source.mediaVersion, source.sha256].join("/")
}

export const fields = [
  "源入点", "源出点", "时间线起点", "音量（%）", "淡入长度", "淡出长度",
]
export type TrackDraft = {
  id: string
  key: string
  values: string[]
  points: { id: string; offset: string; volume: string }[]
}

export function readMix(latest?: Desk["timelines"][number]) {
  const tracks = latest ? latest.body.input.audioTracks.map((item, i) => {
    const envelope = item.envelope
    return {
      id: latest.id + "/" + i,
      key: mediaKey(item.media),
      points: envelope?.points?.map((point, j) => ({
        id: String(j), offset: String(point.offset), volume: String(point.volumePercent),
      })) ?? [],
      values: [
        item.srcInSample, item.srcOutSample, item.timelineStartSample,
        envelope ? envelope.volumePercent : 100, envelope ? envelope.fadeInSamples : 0, envelope ? envelope.fadeOutSamples : 0,
      ].map(String),
    }
  }) : []
  const subtitle = latest?.body.input.subtitles[0]
  const dips = latest?.body.input.dips?.map(dip => ({
    id: dip.fromRegion, fromRegion: dip.fromRegion, toRegion: dip.toRegion, frames: String(dip.frames),
  })) ?? []
  const anchors = latest?.body.input.subtitleSync?.map(({ sourceMs, targetMs }) => ({
    sourceMs: String(sourceMs), targetMs: String(targetMs),
  })) ?? []
  return { anchors, revision: latest?.sequence ?? 0, sub: subtitle ? mediaKey(subtitle) : "none", tracks, dips }
}

export function prepareTrack(item: TrackDraft, media: Media[]) {
  const selected = media.find(m => m.kind === "AUDIO" && mediaKey(m.source) === item.key)
  const numbers = item.values.map(Number)
  const [srcInSample, srcOutSample, timelineStartSample, volumePercent, fadeInSamples, fadeOutSamples] = numbers
  const invalid = item.values.map((v, i) => !/^\d+$/.test(v) || !Number.isSafeInteger(numbers[i]))
  let reason = ""
  if (invalid.some(Boolean)) {
    reason = "请填入非负整数"
  } else if (srcOutSample <= srcInSample) {
    invalid[1] = true
    reason = "源出点须晚于入点"
  } else if (volumePercent > 200) {
    invalid[3] = true
    reason = "音量范围为 0–200%"
  } else if (fadeInSamples + fadeOutSamples > srcOutSample - srcInSample) {
    invalid[4] = invalid[5] = true
    reason = "淡入与淡出总长不能超过音轨片段"
  }
  const points = item.points.map(point => ({ offset: Number(point.offset), volumePercent: Number(point.volume) }))
  const errors = item.points.map(({ offset, volume }, index) => ({
    time: !/^\d+$/.test(offset) || Number(offset) <= (index ? points[index - 1].offset : 0)
      || Number(offset) >= srcOutSample - srcInSample,
    level: !/^\d+$/.test(volume) || Number(volume) > 200,
  }))
  if (!reason && errors.some(e => e.time || e.level)) {
    reason = "关键点须在片段内按时间递增，音量范围为 0–200%"
  }
  if (!selected || reason) {
    return { valid: false, invalid, errors, reason: selected ? reason : item.key ? "音频已变化，请重新选择" : "请选择音频", selected } as const
  }
  const value: AudioTrack = {
    media: selected.source, srcInSample, srcOutSample, timelineStartSample, rate: 48000,
    envelope: { volumePercent, fadeInSamples, fadeOutSamples, ...points.length && { points } },
  }
  return { valid: true, invalid, errors, selected, value } as const
}
