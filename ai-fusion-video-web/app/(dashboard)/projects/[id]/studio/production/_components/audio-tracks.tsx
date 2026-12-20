import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { ManagedAudio } from "@/components/media/managed-audio"
import { Picker } from "./picker"
import { fields, mediaKey, prepareTrack, type TrackDraft } from "./audio-model"
import { sourceName, type Desk, type Media, type Source } from "./types"

export function AudioTracks({ media, tracks, busy, update }: {
  media: Media[]; tracks: TrackDraft[]; busy: boolean; update: (value: TrackDraft[]) => void
}) {
  const options = media.filter(m => m.kind === "AUDIO").map(m => ({ label: m.name, value: mediaKey(m.source) }))
  function replace(item: TrackDraft) {
    update(tracks.map(track => item.id === track.id ? item : track))
  }
  return (
    <section className="flex min-w-0 flex-col gap-4">
      <div className="flex flex-wrap items-center gap-2">
        <h4 className="font-medium">独立音轨 · {tracks.length} / 64</h4>
        <Button className="ml-auto" variant="outline" disabled={busy || !options.length || tracks.length >= 64}
          onClick={() => update([...tracks, {
            id: crypto.randomUUID(), key: "", points: [], values: ["0", "", "0", "100", "0", "0"],
          }])}>添加音轨</Button>
      </div>
      {!options.length && <p className="text-sm text-muted-foreground">请先上传音频到项目素材库</p>}
      {tracks.length > 0 && <p className="text-sm text-muted-foreground">时间单位为采样点，每秒 48,000 点。下方播放器试听原音频。</p>}
      {tracks.map((item, i) => {
        const track = prepareTrack(item, media)
        return (
          <section key={item.id} className="flex min-w-0 flex-col gap-3 border-t border-border/20 pt-4">
            <div className="flex items-center gap-2">
              <span className="shrink-0 text-sm">音轨 {i + 1}</span>
              <div className="min-w-0 grow">
                <Picker label={`音轨 ${i + 1} 选择音频`} options={options} value={track.selected ? item.key : ""}
                  disabled={busy} change={key => replace({ ...item, key })} />
              </div>
              <Button variant="destructive-ghost" disabled={busy} aria-label={`移除音轨 ${i + 1}`}
                onClick={() => update(tracks.filter(row => row !== item))}>移除</Button>
            </div>
            {track.selected && <ManagedAudio controls preload="none" className="w-full"
              src={sourceName(track.selected.source)} />}
            <div className="grid min-w-0 grid-cols-2 gap-3 sm:grid-cols-3">
              {fields.map((field, j) => (
                <label key={field} className="flex min-w-0 flex-col gap-2 text-sm">{field}
                  <Input type="number" min={0} max={j === 3 ? 200 : undefined} step={1} value={item.values[j]}
                    disabled={busy} aria-invalid={track.invalid[j]} aria-label={`音轨 ${i + 1} ${field}`}
                    onChange={e => replace({ ...item, values: item.values.map((v, k) => k === j ? e.target.value : v) })} />
                </label>
              ))}
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-sm text-muted-foreground">音量关键点 · 相对片段入点，线性变化</span>
              <Button variant="outline" disabled={busy || item.points.length >= 16} onClick={() => replace({
                ...item, points: [...item.points, { id: crypto.randomUUID(), offset: "", volume: item.values[3] }],
              })}>添加关键点</Button>
            </div>
            {item.points.map((point, index) => (
              <div key={point.id} className="grid min-w-0 grid-cols-[1fr_1fr_auto] items-end gap-2">
                {(["offset", "volume"] as const).map(field => (
                  <label className="flex min-w-0 flex-col gap-2 text-sm" key={field}>
                    {field === "offset" ? "采样位置" : "音量（%）"}
                    <Input type="number" value={point[field]} disabled={busy}
                      min={field === "offset" ? 1 : 0} max={field === "volume" ? 200 : undefined}
                      aria-invalid={field === "offset" ? track.errors[index].time : track.errors[index].level}
                      onChange={event => replace({
                        ...item, points: item.points.map(row => row === point ? { ...row, [field]: event.target.value } : row),
                      })} />
                  </label>
                ))}
                <Button variant="destructive-ghost" aria-label={`移除关键点 ${index + 1}`} disabled={busy}
                  onClick={() => replace({ ...item, points: item.points.filter(row => row !== point) })}>移除</Button>
              </div>
            ))}
            {!track.valid && <p role="alert" className="text-sm text-destructive">{track.reason}</p>}
          </section>
        )
      })}
    </section>
  )
}

export function TrackSummary({ input, media }: {
  input: Desk["timelines"][number]["body"]["input"]; media: Media[]
}) {
  const title = (source: Source) => media.find(item => item.source.mediaId === source.mediaId &&
    item.source.sha256 === source.sha256)?.name ?? "素材 " + source.mediaId
  return (
    <div className="flex min-w-0 flex-col gap-2 text-sm wrap-anywhere">
      <p>独立音轨 {input.audioTracks.length} 条 · 字幕 {input.subtitles.length ? title(input.subtitles[0]) : "无"}</p>
      {input.audioTracks.map((track, i) => (
        <p key={i} title={track.media.sha256}>
          {i + 1} · {title(track.media)} · 采样点 {track.srcInSample} – {track.srcOutSample} · 起点 {track.timelineStartSample}
          {track.envelope && ` · 音量 ${track.envelope.volumePercent}% · 淡入 ${track.envelope.fadeInSamples} · 淡出 ${track.envelope.fadeOutSamples}`}
          {track.envelope?.points?.map(point => (
            <span key={point.offset}> · 第 {point.offset} 点 {point.volumePercent}%</span>
          ))}
        </p>
      ))}
    </div>
  )
}
