"use client";

import { useEffect, useRef, useState } from "react";
import { ChevronLeft, ChevronRight, Repeat2 } from "lucide-react";
import { ManagedVideo } from "@/components/media/managed-video";
import { Button } from "@/components/ui/button";
import { fps, type FrameIndex, type Source, type Span } from "./api";
import { FrameRange, validSpan } from "./controls";

export type View = "底片" | "候选" | "合成预览";

export function FrameViewer({
  index, base, target, work, candidate, preview, onTarget, onCut, view = "底片", onView, disabled,
}: {
  index: FrameIndex;
  base: Source;
  target: Span;
  work: Span;
  candidate?: { source: Source; inFrame: number };
  preview?: Source;
  disabled?: boolean;
  view?: View;
  onView?: (view: View) => void;
  onTarget: (span: Span) => void;
  onCut?: (frame: number) => void;
}) {
  const [playing, setPlaying] = useState(false);
  const [loop, setLoop] = useState(false);
  const [cursor, setCursor] = useState(work.start);
  const [playError, setPlayError] = useState(false);
  const video = useRef<HTMLVideoElement>(null);
  const scheduled = useRef<number | null>(null);
  const rate = fps(index);
  const valid = validSpan(target, work);
  const active = view === "候选" && candidate ? "候选" : view === "合成预览" && preview ? "合成预览" : "底片";
  const source = active === "候选" && candidate ? candidate.source : active === "合成预览" && preview ? preview : base;
  const offset = active === "候选" && candidate ? candidate.inFrame - target.start : active === "合成预览" ? -work.start : 0;
  const start = valid ? target.start : work.start;
  const end = valid ? target.end : work.end;
  const loopStart = active === "候选" ? start : Math.max(work.start, start - Math.round(rate / 2));
  const loopEnd = active === "候选" ? end : Math.min(work.end, end + Math.round(rate / 2));
  const left = active === "候选" ? start : work.start;
  const right = (active === "候选" ? end : work.end) - 1;
  const frame = Math.max(left, Math.min(right, cursor));

  function repeat(player: HTMLVideoElement) {
    player.currentTime = (loopStart + offset) / rate;
    void player.play().catch((failure: DOMException) => {
      if (failure.name !== "AbortError" && player === video.current) {
        setLoop(false);
        setPlayError(true);
      }
    });
  }

  function seek(next: number) {
    const player = video.current;
    if (!player) {
      return;
    }
    player.pause();
    setCursor(next);
    if (scheduled.current !== null) {
      cancelAnimationFrame(scheduled.current);
    }
    scheduled.current = requestAnimationFrame(() => {
      player.currentTime = (next + offset + 0.5) / rate;
      scheduled.current = null;
    });
  }

  useEffect(() => {
    const player = video.current;
    if (player && player.readyState >= 1 && Number.isFinite(offset)) {
      player.pause();
      player.currentTime = (start + offset + 0.5) / rate;
    }
    return () => {
      if (scheduled.current !== null) {
        cancelAnimationFrame(scheduled.current);
        scheduled.current = null;
      }
    };
  }, [offset, rate, start, source.mediaId]);

  useEffect(() => {
    const player = video.current;
    if (!player || player.paused || !playing || !loop || !valid) {
      return;
    }
    let raf: number;
    function follow() {
      if (player && !player.paused && (player.currentTime * rate - offset >= loopEnd
        || player.currentTime * rate - offset < loopStart - 0.1)) {
        player.currentTime = (loopStart + offset) / rate;
      }
      raf = requestAnimationFrame(follow);
    }
    follow();
    return () => cancelAnimationFrame(raf);
  }, [playing, loop, valid, offset, rate, loopStart, loopEnd, source.mediaId]);

  const views: View[] = ["底片", "候选", "合成预览"];
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2">
        {views.map((name) => (
          <Button key={name} variant={active === name ? "secondary" : "ghost"} aria-pressed={active === name}
            disabled={(name === "候选" && (!candidate || !valid)) || (name === "合成预览" && !preview)}
            onClick={() => onView?.(name)}>
            {name}
          </Button>
        ))}
        <Button className="ml-auto" variant={loop ? "secondary" : "ghost"} size="icon" title="循环播放接缝"
          aria-label="循环播放接缝" aria-pressed={loop} disabled={!valid}
          onClick={() => {
            setLoop(!loop);
            if (!loop && video.current) {
              repeat(video.current);
            }
          }}>
          <Repeat2 />
        </Button>
      </div>
      <ManagedVideo key={source.mediaId} ref={video} src={`media://${source.mediaId}`}
        aria-label={active} className="aspect-video max-h-72 w-full rounded-xl bg-black object-contain"
        playsInline controls preload="auto" muted={active === "候选"}
        onError={() => setPlayError(true)} onPlaying={() => {
          setPlaying(true);
          setPlayError(false);
        }}
        onPause={() => setPlaying(false)}
        onLoadedMetadata={(e) => {
          setPlaying(!e.currentTarget.paused);
          setPlayError(false);
          e.currentTarget.currentTime = (start + offset + 0.5) / rate;
        }}
        onTimeUpdate={(e) => setCursor(Math.floor(e.currentTarget.currentTime * rate) - offset)}
        onEnded={(e) => {
          if (loop && valid) {
            repeat(e.currentTarget);
          }
        }} />
      {playError && <p role="alert" className="text-destructive">视频播放失败，请检查文件或重新打开。</p>}
      <div className="flex items-center gap-2">
        <Button size="icon" variant="outline" aria-label="上一帧" disabled={frame <= left} onClick={() => seek(frame - 1)}>
          <ChevronLeft />
        </Button>
        <input className="h-9 min-w-0 flex-1 accent-primary" type="range" min={left} max={right} step="1"
          value={frame} aria-label="逐帧定位" onChange={(event) => seek(event.target.valueAsNumber)} />
        <Button size="icon" variant="outline" aria-label="下一帧" disabled={frame >= right} onClick={() => seek(frame + 1)}>
          <ChevronRight />
        </Button>
        <span className="text-xs tabular-nums">第 {frame + (active === "候选" ? offset : 0)} 帧</span>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" disabled={disabled || active !== "底片"} onClick={() => onTarget({ start: frame, end: Math.max(frame + 1, end) })}>
          设为入点
        </Button>
        <Button variant="outline" disabled={disabled || active !== "底片"} onClick={() => onTarget({ start: Math.min(start, frame), end: frame + 1 })}>
          设为末帧
        </Button>
        {onCut && (
          <Button variant="ghost" disabled={disabled || active !== "底片" || frame <= work.start} onClick={() => onCut(frame)}>
            标记切点
          </Button>
        )}
        <span className="ml-auto text-xs text-muted-foreground">
          {valid ? `${end - start} 帧 · ${((end - start) / rate).toFixed(2)} 秒` : "—"}
        </span>
      </div>
      <FrameRange value={target} work={work} onChange={onTarget} disabled={disabled} />
    </div>
  );
}
