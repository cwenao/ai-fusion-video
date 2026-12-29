"use client";

import { useRef, useState } from "react";
import { toast } from "sonner";
import { ManagedAudio } from "@/components/media/managed-audio";
import { ManagedVideo } from "@/components/media/managed-video";
import { Button } from "@/components/ui/button";
import { align, listen } from "@/lib/supervision-director";
import type { Comparison } from "@/lib/api/supervision-director";

export function SynchronizedTrial({ comparison, choose, disabled }: {
  comparison: Comparison; choose: (winner: number) => void; disabled: boolean;
}) {
  const [playing, setPlaying] = useState(false);
  const [time, setTime] = useState(0);
  const [solo, setSolo] = useState(-1);
  const [loaded, setLoaded] = useState(new Set<number>());
  const container = useRef<HTMLDivElement>(null);
  const { candidates } = comparison;
  const duration = Math.min(...candidates.map(c => c.durationMs)) / 1000;
  const expected = candidates.length + candidates.filter(c => c.audioUrl).length;
  const ready = loaded.size === expected;
  const players = () => Array.from(container.current!.querySelectorAll<HTMLMediaElement>("video,audio"));

  function audition(index: number) {
    const audible = Array.from(container.current!.querySelectorAll("figure")).map(figure =>
      figure.querySelector("audio") ?? figure.querySelector("video")!);
    listen(players(), -1);
    listen(audible, index);
  }

  function pause() {
    for (const video of players()) {
      video.pause();
    }
    setPlaying(false);
  }
  function seek(value: number) {
    setTime(value);
    align(players(), value);
  }
  async function play() {
    const videos = players();
    if (videos.length !== expected) {
      toast.error("候选视频尚未就绪");
      return;
    }
    seek(time >= duration - 0.05 ? 0 : time);
    audition(solo);
    setPlaying(true);
    try {
      await Promise.all(videos.map(video => video.play()));
    } catch {
      if (container.current) {
        pause();
        toast.error("联播中断，请检查候选片源后重试");
      }
    }
  }
  if (candidates.length < 2 || candidates.length > 4) {
    return <p role="status">{comparison.status === "RENDERING" ? "试制中，请稍后刷新" : "候选不足，请重新试制"}</p>;
  }
  return (
    <div ref={container} className="flex min-w-0 flex-col gap-4">
      <div className="flex flex-wrap items-center gap-2">
        <strong className="text-sm">{comparison.trialMode === "REAL_TRIAL" ? "真实小样" : "本地预演 · 0 点"}</strong>
        <Button variant="outline" disabled={!ready} onClick={playing ? pause : play}>
          {playing ? "同步暂停" : "同步播放"}
        </Button>
        <input type="range" min="0" max={duration} step="0.01" aria-label="主时间码" disabled={!ready}
          className="min-w-24 flex-1 accent-primary focus-visible:ring-2 focus-visible:ring-ring"
          value={time} onChange={event => seek(event.target.valueAsNumber)} />
        <output className="text-sm tabular-nums">{time.toFixed(2)} / {duration.toFixed(2)} 秒</output>
      </div>
      <div className="grid min-w-0 gap-4 sm:grid-cols-2">
        {candidates.map((c, index) => <figure className="flex min-w-0 flex-col gap-2" key={c.candidateId}>
          <ManagedVideo playsInline muted={!!c.audioUrl || solo !== index} preload="auto" aria-label={`候选 ${c.branchLabel}`}
            className="aspect-video w-full rounded-lg bg-muted object-contain"
            src={c.videoUrl.replace(/^\/api\/media-content\//, "media://")}
            onLoadedMetadata={() => setLoaded(prev => new Set(prev).add(index))}
            onEnded={() => {
              pause();
              seek(duration);
            }}
            onError={() => {
              pause();
              setLoaded(prev => new Set([...prev].filter(i => i !== index)));
            }}
            onTimeUpdate={({ currentTarget }) => {
              if (index === 0 && !currentTarget.paused) {
                setTime(currentTarget.currentTime);
                align(players().slice(1), currentTarget.currentTime, 0.08);
              }
            }} />
          {c.audioUrl && <ManagedAudio aria-label={`独立音轨 ${c.branchLabel}`} muted={solo !== index}
            src={c.audioUrl.replace(/^\/api\/media-content\//, "media://")} preload="auto"
            onLoadedMetadata={() => setLoaded(prev => new Set(prev).add(index + candidates.length))}
            onError={() => {
              pause();
              setLoaded(prev => new Set([...prev].filter(i => i !== index + candidates.length)));
            }} />}
          <figcaption className="flex flex-col gap-1 break-words text-sm">
            <strong>{c.branchLabel} · {c.model} / {c.dialect}</strong>
            <span className={c.evidenceGrade === "HEURISTIC_DEGRADED" ? "text-destructive" : "text-muted-foreground"}>
              {c.evidenceGrade} · 质检 {c.qualityScore ?? "—"} · {c.width} × {c.height}
            </span>
            <span>角色一致性 {c.characterConsistencyScore ?? "—"} · 动作形体 {c.motionAnatomyScore ?? "—"}</span>
            <span>实付 {c.actualUnits} / 上界 {c.quoteUpperBound} 单元</span>
            <span>提示词差异 · {c.promptDiff}</span>
          </figcaption>
          <div className="flex flex-wrap gap-2">
            <Button variant="secondary" aria-pressed={solo === index} disabled={!ready || !c.hasAudio}
              onClick={() => {
                const next = solo === index ? -1 : index;
                audition(next);
                setSolo(next);
              }}>{solo === index ? "取消独听" : "独听"} {c.branchLabel}</Button>
            {comparison.status === "READY" && <Button variant="outline" disabled={disabled || !ready}
              onClick={() => choose(c.candidateId)}>选定 {c.branchLabel}</Button>}
            {comparison.winnerCandidateId === c.candidateId && <strong>已选定</strong>}
          </div>
        </figure>)}
      </div>
    </div>
  );
}
