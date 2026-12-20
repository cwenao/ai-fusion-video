"use client"

import { useLayoutEffect, useState } from "react"
import type { useEditorHost } from "@/components/editor-host/editor-host"
import { toast } from "sonner"
import { ManagedAudio } from "@/components/media/managed-audio"
import { ManagedVideo } from "@/components/media/managed-video"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { downloadMedia } from "@/lib/api/media"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { SequencePreview } from "./sequence-preview"
import { Audition } from "./audition"
import { AudioTracks } from "./audio-tracks"
import { EarlierRecords, DecisionNote, ManifestSummary, CompareTimeline } from "./delivery-history"
import { useMembers } from "./selection-stage"
import { mediaKey, readMix, prepareTrack } from "./audio-model"
import { Transitions } from "./transitions"
import { SubtitleTrack, timing } from "./subtitle-track"
import { SequenceOrder } from "./sequence-order"
import { prepareDips, sameClips } from "./video-model"
import { Picker } from "./picker"
import { panel, sourceName, stateName, type Props } from "./types"

const exportsList = [
  { value: "MASTER", label: "母版" }, { value: "VIEW", label: "审阅版" }, { value: "EDL", label: "剪辑清单 JSON" },
  { value: "WAV_MIX", label: "完整混音 WAV" }, { value: "WAV_ORIGINAL", label: "视频原声 WAV" },
  { value: "CMX_SOURCE", label: "CMX 3600 · 原片套剪" }, { value: "CMX_MASTER", label: "CMX 3600 · 签收母版套剪" },
]

export type DeliveryDraft = {
  mix: ReturnType<typeof readMix>
  order: Props["data"]["sequence"]["clips"]
  epoch: number
  episodeVersion: number
}
type EditHost = Pick<NonNullable<ReturnType<typeof useEditorHost>>, "timelines" | "catalog">

export function DeliveryDesk({ api, data, media, edit, manager, busy, send, active, host, epoch }: Props & {
  active: boolean; host: EditHost; epoch: number
}) {
  const { members, error } = useMembers()
  const name = (id: string) => members.find(m => String(m.person.userId) === id)?.person.name ?? "成员 " + id
  const episode = data.scene.episode
  const sequenceEnabled = host.catalog.some(row => row.editorId === "fusion.sequence")
  const soundEnabled = host.catalog.some(row => row.editorId === "fusion.sound")
  const author = edit && sequenceEnabled
  const [local, remember] = useState(() => author ? host.timelines.get(episode.id) : undefined)
  const [mix, updateMix] = useState(() => local?.mix ?? readMix(data.timelines[0]))
  const [reason, write] = useState("")
  const [format, selectFormat] = useState("MASTER")
  const { sequence, scene, timelines } = data
  const latest = timelines[0]
  const tracks = mix.tracks.map(item => prepareTrack(item, media))
  const original = latest?.body.spans.some(span => span.keepAudio)
  const formats = exportsList.filter(item => {
    if (item.value === "WAV_ORIGINAL") {
      return soundEnabled && original
    }
    if (item.value === "WAV_MIX") {
      return soundEnabled && (original || !!latest?.body.input.audioTracks.length)
    }
    return true
  })
  const titleFile = media.find(m => m.kind === "TEXT" && mediaKey(m.source) === mix.sub)
  const stale = mix.revision !== (latest?.sequence ?? 0) ||
    !!local && (local.epoch !== epoch || local.episodeVersion !== episode.version)
  const params = latest && { timeline: { id: latest.id, version: latest.sequence }, manifestDigest: latest.digest }
  const options = (kind: string) => [{ value: "none", label: "无" }, ...media.filter(m => m.kind === kind)
    .map(m => ({ label: m.name, value: mediaKey(m.source) }))]
  const [arranged, updateOrder] = useState(() => local?.order ?? latest?.body.input.videoSequence)
  const order = arranged ?? sequence.clips
  const changed = !sameClips(sequence.clips, order)
  const needsSound = mix.tracks.length > 0 || !!latest?.body.input.audioTracks.length
  const locked = busy || stale || !soundEnabled && needsSound

  // 宿主按当前账号、团队和项目隔离。首次编辑时同时固定顺序，避免后台刷新换掉原选片。
  function changeComposition(next: DeliveryDraft["mix"], clips: DeliveryDraft["order"]) {
    updateMix(next)
    updateOrder(clips)
    remember({ mix: next, order: clips, epoch, episodeVersion: episode.version })
  }
  function setMix(next: DeliveryDraft["mix"]) {
    changeComposition(next, order)
  }
  function resetComposition() {
    remember(undefined)
    screen(undefined)
    updateMix(readMix(latest))
    updateOrder(latest?.body.input.videoSequence)
    host.timelines.delete(episode.id)
  }
  useLayoutEffect(() => {
    if (local && author) {
      host.timelines.set(episode.id, local)
    }
  }, [author, episode.id, host.timelines, local])
  const dips = prepareDips(order, mix.dips)
  const subtitle = timing(mix.anchors)
  const ok = subtitle.valid && !changed && dips.valid && !stale && tracks.every(track => track.valid) && (mix.sub === "none" || !!titleFile)
  const complete = ok && !sequence.missing && sequence.clips.length > 0
  const input = {
    storyboardEpisode: scene.episode, expectedRevision: mix.revision, videoSequence: order, editorEpoch: epoch,
    dips: dips.value.length ? dips.value : undefined, audioTracks: tracks.map(track => track.value),
    subtitles: titleFile ? [titleFile.source] : [], subtitleSync: subtitle.sync, profile: "H264_720P_48K",
  }
  const [screenKey, screen] = useState<string>()
  const signature = JSON.stringify(input)
  const screening = screenKey === signature
  function save() {
    void send<{ timeline: { version: number } }>("/timelines", input, result => {
      write("")
      if (host.timelines.get(episode.id) === local) {
        host.timelines.delete(episode.id)
      }
      remember(undefined)
      updateOrder(order)
      updateMix({ ...mix, revision: result.timeline.version })
    })
  }
  const showDelivery = (row: Props["data"]["exports"][number]) => (
    <Delivery key={row.id} row={row} send={send} busy={busy} manager={manager}
      name={name} current={latest?.id === row.body.request.timeline.id} />
  )
  return (
    <div className="flex min-w-0 flex-col gap-6">
      <section className={panel}>
        <h3 className="text-lg font-medium">整集时间线</h3>
        <p className="text-sm">共 {sequence.total} 镜 · {sequence.clips.length} 个采用片段 · 1280 × 720 · 48 kHz</p>
        {!!sequence.missing && <p className="text-sm text-muted-foreground">还有 {sequence.missing} 镜待审定</p>}
        {edit && !sequenceEnabled && <p>时间线编排未启用，请联系项目负责人。</p>}
        {author && (
          <>
            {(stale || local) && <div className="flex flex-wrap items-center gap-2">
              <p role="status">{stale ? "分集、安装或时间线已变化。" : "本页有尚未冻结的编排。"}
                重新载入将替换片段顺序、速度、转场、音轨和字幕设置。</p>
              <Button variant="outline" disabled={busy} onClick={resetComposition}>载入最新设置</Button>
            </div>}
            <SequenceOrder sequence={sequence} order={order} set={clips => changeComposition(mix, clips)}
              busy={locked} changed={changed} />
            <Transitions clips={order} rows={mix.dips} busy={locked} errors={dips.errors}
              update={dips => setMix({ ...mix, dips })} />
            {soundEnabled ? <AudioTracks media={media} tracks={mix.tracks} busy={locked}
              update={tracks => setMix({ ...mix, tracks })} /> :
              <p>声音与混音未启用。{needsSound && "本集含独立音轨，请联系负责人启用后再冻结。"}</p>}
            {!screening && soundEnabled && active && !stale && tracks.length > 0 && tracks.every(track => track.valid) && (
              <Audition key={JSON.stringify(mix.tracks)} api={api} tracks={tracks} busy={busy} />
            )}
            <label className="flex min-w-0 flex-col gap-2 text-sm">纯文本字幕 · SRT 或 WebVTT
              <Picker label="选择字幕文本" disabled={locked} value={titleFile || mix.sub === "none" ? mix.sub : ""}
                change={sub => setMix({ ...mix, sub, anchors: [] })} options={options("TEXT")} />
              {mix.sub !== "none" && !titleFile && <span role="alert">请重新选择字幕</span>}
            </label>
            {titleFile && <SubtitleTrack key={mix.sub + "/" + mix.revision} api={api} busy={locked} source={titleFile.source}
              points={mix.anchors} update={anchors => setMix({ ...mix, anchors })} />}
            {active && complete && screening && tracks.every(track => track.valid) && (soundEnabled || !needsSound) &&
              <SequencePreview key={signature} api={api} input={input} tracks={tracks} />}
            <div className="flex flex-wrap gap-2">
              <Button variant="outline" disabled={!screening && (!complete || locked)}
                aria-pressed={screening} onClick={() => screen(screening ? undefined : signature)}>
                {screening ? "关闭试播" : "试播当前编排"}
              </Button>
              <Button variant="outline" disabled={!complete || locked} onClick={save}>
                冻结时间线
              </Button>
            </div>
          </>
        )}
      </section>
      {latest && (
        <section className="flex min-w-0 flex-col gap-3">
          <h3 className="font-medium">第 {latest.sequence} 版交付清单 · {stateName(latest.state)}</h3>
          <ManifestSummary row={latest} media={media} name={name} />
          {manager && latest.state === "PENDING" && (
            <div className="flex flex-wrap items-center gap-2">
              <Input className="min-w-0 grow basis-52" aria-label="清单意见" placeholder="填写清单意见"
                value={reason} onChange={e => write(e.target.value)} />
              {["APPROVE", "RETURN"].map(decision => (
                <Button key={decision} variant={decision === "APPROVE" ? "default" : "outline"}
                  disabled={busy || !reason.trim()} onClick={() => send("/timeline-decisions",
                    { ...params, decision, reason }, () => write(""))}>{decision === "APPROVE" ? "签署清单" : "退回"}</Button>
              ))}
            </div>
          )}
          {manager && latest.state === "SIGNED" && (
            <div className="flex flex-wrap items-center gap-2">
              <div className="min-w-0 grow basis-52">
                <Picker label="导出格式" options={formats}
                  value={formats.some(item => item.value === format) ? format : ""} change={selectFormat} />
              </div>
              {format.startsWith("WAV_") && (
                <p className="basis-full text-sm text-muted-foreground">
                  48 kHz 双声道 · {format === "WAV_MIX" ? "保留视频原声并混合独立音轨" : "仅含清单保留的原声，其他片段留静音"}
                </p>
              )}
              {format.startsWith("CMX_") && (
                <p className="basis-full text-sm text-muted-foreground">
                  仅含画面切点，源时码从零开始，记录时码从一小时开始。支持整数 24、25、30 帧。
                  {format === "CMX_MASTER" ? "请先签收此版母版。" : "含静帧或转场时请使用签收母版套剪。"}
                </p>
              )}
              <Button disabled={busy || !formats.some(item => item.value === format)} onClick={() => send("/exports", { ...params, format })}>导出</Button>
            </div>
          )}
        </section>
      )}
      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
      {timelines.length > 1 && (
        <section className="flex min-w-0 flex-col gap-3">
          <h3 className="font-medium">历史清单</h3>
          <EarlierRecords key={latest.id} api={api} episode={scene.episode} kind="TIMELINE" rows={timelines.slice(1)}
            render={row => <CompareTimeline key={row.id} row={row} latest={latest} media={media} name={name} />} />
        </section>
      )}
      <EarlierRecords key={data.exports.map(row => row.id + row.revision).join(",")}
        api={api} episode={scene.episode} kind="EXPORT" rows={data.exports} render={showDelivery} />
    </div>
  )
}

function Delivery({ row, busy, manager, send, current, name }: Pick<Props, "busy" | "manager" | "send"> & {
  row: Props["data"]["exports"][number]; current: boolean; name: (id: string) => string
}) {
  const [reason, write] = useState("")
  const { format, timeline, manifestDigest } = row.body.request
  const media = row.output && sourceName(row.output)
  return (
    <section className="flex min-w-0 flex-col gap-3 border-t border-border/20 pt-4">
      <h3>清单第 {timeline.version} 版 · {exportsList.find(item => item.value === format)!.label} · {stateName(row.state)}</h3>
      <p className="break-all font-mono text-xs text-muted-foreground">清单摘要 {manifestDigest}</p>
      <DecisionNote decision={row.decision} name={name} />
      {media && (
        <>
          {row.body.listing && (
            <details className="min-w-0 text-sm">
              <summary className="cursor-pointer">套剪素材 · {row.body.listing.rate} 帧 · {row.body.listing.events.length} 个片段</summary>
              {Array.from(new Map(row.body.listing.events.map(event => [event.media.mediaId, event.media]))).map(([id, source]) => (
                <p className="break-all py-1" key={id}>{id} · 版本 {source.mediaVersion} · {source.sha256}</p>
              ))}
            </details>
          )}
          {format.startsWith("WAV_") && <ManagedAudio controls preload="none" className="w-full" src={media} />}
          {["MASTER", "VIEW"].includes(format) && <ManagedVideo controls preload="none" className="aspect-video w-full max-w-2xl rounded-xl bg-muted" src={media} />}
          <div className="flex flex-wrap items-center gap-2">
            <Button variant="outline" onClick={() => downloadMedia(media).catch(e => toast.error(getApiErrorMessage(e)))}>下载</Button>
            <p className="break-all font-mono text-xs text-muted-foreground">文件摘要 {row.output!.sha256}</p>
          </div>
          {manager && row.state === "READY" && format === "MASTER" && (
            <div className="flex flex-wrap items-center gap-2">
              <Input className="min-w-0 grow basis-52" aria-label="验收意见" placeholder="填写验收意见"
                value={reason} onChange={e => write(e.target.value)} />
              {["ACCEPT", "RETURN"].map(decision => (
                <Button key={decision} variant="outline" disabled={busy || !reason.trim() || (!current && decision === "ACCEPT")}
                  onClick={() => send(`/exports/${row.id}/acceptance`, {
                    revision: row.revision, outputHash: row.output!.sha256, manifestDigest, decision, reason,
                  })}>{decision === "ACCEPT" ? "签收母版" : "退回"}</Button>
              ))}
            </div>
          )}
        </>
      )}
    </section>
  )
}
