import type { Props } from "./types"
import type { prepareTrack } from "./audio-model"

export type Prepared = Extract<ReturnType<typeof prepareTrack>, { valid: true }>
const rate = 48000

// Toonflow audioWaveform.ts。保留真实峰值以提示过载，左右声道分别取绝对值。
export function waveform(channels: Float32Array[], bars: number) {
  if (!Number.isInteger(bars) || bars <= 0 || !channels.length || !channels[0].length) {
    throw new Error("音轨没有可用采样点")
  }
  const count = channels[0].length
  if (channels.some(samples => samples.length !== count)) {
    throw new Error("声道采样长度不一致")
  }
  const peaks = Array<number>(bars).fill(0)
  for (let i = 0; i < bars; i++) {
    const start = Math.floor(count * i / bars)
    const end = Math.max(start + 1, Math.floor(count * (i + 1) / bars))
    for (const samples of channels) {
      for (let j = start; j < end; j++) {
        peaks[i] = Math.max(peaks[i], Math.abs(samples[j]))
      }
    }
  }
  return peaks
}

function schedule(ctx: OfflineAudioContext, buffer: AudioBuffer, track: Prepared["value"]) {
  if (track.srcOutSample > buffer.length) {
    throw new Error("音轨出点超出解码长度，请核对源出点")
  }
  const input = ctx.createBufferSource()
  input.buffer = buffer
  const volume = ctx.createGain()
  const fade = ctx.createGain()
  input.connect(volume).connect(fade).connect(ctx.destination)
  const start = track.timelineStartSample / rate
  const duration = (track.srcOutSample - track.srcInSample) / rate
  const envelope = track.envelope!
  volume.gain.setValueAtTime(envelope.volumePercent / 100, start)
  for (const point of envelope.points ?? []) {
    volume.gain.linearRampToValueAtTime(point.volumePercent / 100, start + point.offset / rate)
  }
  if (envelope.fadeInSamples) {
    fade.gain.setValueAtTime(0, start)
    fade.gain.linearRampToValueAtTime(1, start + envelope.fadeInSamples / rate)
  }
  if (envelope.fadeOutSamples) {
    fade.gain.setValueAtTime(1, start + duration - envelope.fadeOutSamples / rate)
    fade.gain.linearRampToValueAtTime(0, start + duration)
  }
  input.start(start, track.srcInSample / rate, duration)
}

export async function mixPreview(api: Props["api"], tracks: Prepared[], signal: AbortSignal) {
  const files = new Map(tracks.map(item => [item.selected.source.mediaId, item.selected]))
  if (!files.size) {
    throw new Error("请先选择音轨")
  }
  const duration = Math.max(...tracks.map(({ value }) =>
    value.timelineStartSample + value.srcOutSample - value.srcInSample))
  const total = Array.from(files.values()).reduce((n, file) => n + (file.durationMs ?? Infinity), 0)
  if (duration > rate * 180 || total > 360000 ||
      Array.from(files.values()).reduce((sum, item) => sum + item.bytes, 0) > 64 * 1024 * 1024) {
    throw new Error("本地试听支持 3 分钟混音，源文件合计不超过 6 分钟和 64 MiB")
  }
  const ctx = new OfflineAudioContext(2, duration, rate)
  for (const [key, file] of files) {
    signal.throwIfAborted()
    const data = await api.mediaFile(file.source, signal)
    const buffer = await ctx.decodeAudioData(data.buffer)
    signal.throwIfAborted()
    for (const item of tracks) {
      if (item.selected.source.mediaId === key) {
        schedule(ctx, buffer, item.value)
      }
    }
  }
  const audio = await ctx.startRendering()
  signal.throwIfAborted()
  const peaks = waveform([audio.getChannelData(0), audio.getChannelData(1)], 600)
  return { audio, peaks }
}
