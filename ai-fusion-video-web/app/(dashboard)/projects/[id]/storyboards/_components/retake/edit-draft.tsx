"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { downloadMedia } from "@/lib/api/media";
import {
  baseKey, displaySpan, sameEdits, sameTarget, type Candidate, type Draft, type Edit, type Info,
  type Scope, type Span, type Write,
} from "./api";
import { FrameField, validSpan } from "./controls";
import { FrameViewer } from "./frame-viewer";
import { GenerateTake } from "./generate-take";
import { CandidateList, HistorySource } from "./sources";

type Props = {
  draft: Draft;
  info: Info;
  scope: Scope;
  busy: boolean;
  write: Write;
};

export function EditDraft({ draft, info, scope, busy, write }: Props) {
  const [generate, setGenerate] = useState(false);
  const [target, setTarget] = useState<Span>(draft.edits[0]?.target ?? draft.work);
  const [edits, setEdits] = useState<Edit[]>(draft.edits);
  const [candidateId, setCandidateId] = useState<string>();
  const [inFrame, setInFrame] = useState(0);
  const active = draft.candidates.find((c) => c.id === candidateId);
  const { work, index, cuts, preview } = draft;
  const length = target.end - target.start;
  const valid = validSpan(target, work);
  const blocked = busy || !!draft.conflict;
  const boundaries = [work.start, ...cuts, work.end];
  const actual = boundaries.slice(1).map((end, i) => ({ start: boundaries[i], end }));
  const planned = info.planned.filter((s) => validSpan(s, work));
  const crossing = cuts.filter((frame) => frame > target.start && frame < target.end);
  const same = sameEdits(edits, draft.edits);
  const pending = preview && ["QUEUED", "RUNNING", "WAITING"].includes(preview.status);
  const included = edits.find((edit) => sameTarget(edit.target, target));
  const changed = active && included && (included.candidateId !== active.id || included.inFrame !== inFrame);
  const verified = preview?.status === "SUCCEEDED" && same && !changed ? preview.results : null;
  const previewable = active?.source && Number.isInteger(inFrame) && inFrame >= 0 && valid;
  const maxInFrame = active?.index ? active.index.frames - length : null;
  const available = previewable && sameTarget(target, active.target)
    && (maxInFrame === null || inFrame <= maxInFrame);

  async function choose(item: Candidate) {
    if (!item.index) {
      const result = await write("MEASURE", { candidateId: item.id });
      if (!result) {
        return;
      }
    }
    const chosen = edits.find((edit) => edit.candidateId === item.id);
    setCandidateId(item.id);
    setTarget(chosen?.target ?? item.target);
    setInFrame(chosen?.inFrame ?? item.inFrame);
  }

  function selectTarget(value: Span) {
    setTarget(value);
    setCandidateId(undefined);
  }

  function add() {
    if (!active) {
      return;
    }
    const selected = edits.filter((item) => !sameTarget(item.target, target));
    setEdits([...selected, { candidateId: active.id, target, inFrame }].sort((a, b) => a.target.start - b.target.start));
  }

  async function undo(value: Span) {
    if (same) {
      const result = await write("UNDO", { target: value });
      if (result) {
        setEdits(result.edits);
      }
    } else {
      setEdits(edits.filter((edit) => !sameTarget(edit.target, value)));
    }
  }

  function mark(frame: number) {
    const next = cuts.includes(frame) ? cuts.filter((cut) => cut !== frame) : [...cuts, frame].sort((a, b) => a - b);
    void write("MARK", { cuts: next });
  }

  const overlap = edits.some((edit) => !sameTarget(edit.target, target) && edit.target.start < target.end
    && edit.target.end > target.start);
  return (
    <div className="grid min-w-0 gap-6 lg:grid-cols-[minmax(0,1.45fr)_minmax(0,1fr)]">
      <div className="flex min-w-0 flex-col gap-4">
        <FrameViewer index={index} base={draft.base} target={target} work={work}
          candidate={available && active?.source ? { source: active.source, inFrame } : undefined}
          preview={verified?.preview} onTarget={selectTarget} onCut={blocked ? undefined : mark} />
        <section className="flex min-w-0 flex-col gap-2">
          <FrameTrack title="计划" segments={planned} work={work} target={target} onSelect={selectTarget} />
          <FrameTrack title="实测" segments={actual} work={work} target={target} onSelect={selectTarget} />
          {!cuts.length && planned.length > 1 && planned[0].start === work.start && planned.at(-1)?.end === work.end && (
            <Button variant="outline" className="self-start" disabled={blocked}
              onClick={() => void write("MARK", { cuts: planned.slice(1).map((span) => span.start) })}>
              按计划标记切点
            </Button>
          )}
          {cuts.length > 0 && (
            <div className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
              切点
              {cuts.map((frame) => (
                <Button key={frame} size="xs" variant="ghost" disabled={blocked}
                  aria-label={`移除切点 ${frame}`} onClick={() => mark(frame)}>{frame} ×</Button>
              ))}
            </div>
          )}
          {crossing.length > 0 && (
            <p className="text-xs text-muted-foreground">将按切点 {crossing.join("、")} 拆成 {crossing.length + 1} 段。</p>
          )}
        </section>
        <section className="flex min-w-0 flex-col gap-3 rounded-xl border border-border/30 bg-card p-4">
          <h3 className="font-medium">试剪 · {index.audio ? "保留底片原声" : "无声"}</h3>
          {changed && <p className="text-xs text-muted-foreground">候选或入点有变化，请更新选段后再次试剪。</p>}
          {edits.map((item) => (
            <div className="flex flex-wrap items-center gap-2" key={item.target.start}>
              <Button variant="ghost" onClick={() => choose(draft.candidates.find((c) => c.id === item.candidateId)!)}>
                {displaySpan(item.target)} ← 候选 {draft.candidates.findIndex((c) => c.id === item.candidateId) + 1} · 第 {item.inFrame} 帧
              </Button>
              <Button variant="ghost" className="ml-auto" disabled={blocked || pending} onClick={() => void undo(item.target)}>
                撤回
              </Button>
            </div>
          ))}
          {!edits.length && <p className="text-xs text-muted-foreground">未选中修订区间</p>}
          {preview?.error && <p role="alert" className="text-destructive">{preview.error}</p>}
          {pending ? (
            <div className="flex items-center gap-2">
              <span role="status">{preview.cancelRequested ? "正在取消…" : "正在试剪并核验…"}</span>
              <Button variant="outline" disabled={busy || preview.cancelRequested}
                onClick={() => void write("CANCEL", { taskId: preview.id })}>取消试剪</Button>
            </div>
          ) : (
            <div className="flex flex-wrap items-center gap-2">
              <Button variant="outline" disabled={blocked || !!changed || (!edits.length && !draft.appliedId)}
                onClick={() => void write("PREVIEW", { edits })}>
                {preview?.status === "FAILED" ? "重试合成" : "开始试剪"}
              </Button>
              {verified && (
                <Button variant="ghost" onClick={() => void downloadMedia(`media://${verified.master.mediaId}`, "无损母版.mp4")}>
                  下载无损母版
                </Button>
              )}
            </div>
          )}
          {verified && (
            <>
              <p className="text-xs text-muted-foreground">
                {verified.frames} 帧已核验 · {verified.audioPackets ? `原声 ${verified.audioPackets} 包` : "无声"} ·
                请播放合成预览，复核接缝和口型。
              </p>
              {draft.appliedId === draft.previewId ? <p>已应用到分镜</p> : (
                <Button disabled={blocked} onClick={() => void write("APPLY", { ...baseKey(draft), previewId: draft.previewId })}>
                  应用到分镜
                </Button>
              )}
            </>
          )}
        </section>
      </div>
      <div className="flex min-w-0 flex-col gap-4">
        <div className="flex gap-2">
          <Button variant={!generate ? "secondary" : "ghost"} aria-pressed={!generate} onClick={() => setGenerate(false)}>
            历史选段
          </Button>
          <Button variant={generate ? "secondary" : "ghost"} aria-pressed={generate} onClick={() => setGenerate(true)}>
            局部补拍
          </Button>
        </div>
        {generate ? (
          <GenerateTake draft={draft} models={info.models} scope={scope} target={target} disabled={blocked || !valid || overlap}
            write={write} />
        ) : (
          <HistorySource info={info} projectId={Number(scope.projectId)} target={target} disabled={blocked || !valid || overlap}
            onBind={async (source, start) => {
              const result = await write("BIND", { target, inFrame: start, mediaId: source.mediaId, mediaVersion: source.version });
              if (result) {
                choose(result.candidates[draft.candidates.length]);
              }
            }} />
        )}
        {overlap && <p role="alert" className="text-destructive">选区与已有修订重叠，请调整边界。</p>}
        <CandidateList draft={draft} active={active} onSelect={choose} write={write} disabled={busy} />
        {active?.source && valid && (
          <div className="flex min-w-0 flex-col gap-3">
            <FrameField label={`候选入点 · 连续取 ${length} 帧`} value={inFrame} min={0} max={maxInFrame ?? 2147483647}
              disabled={blocked} onChange={setInFrame} />
            {maxInFrame !== null && maxInFrame > 0 && (
              <input type="range" min={0} max={maxInFrame} value={Number.isFinite(inFrame) ? inFrame : 0}
                aria-label="拖动候选入点" className="w-full accent-primary" step="1"
                onChange={(event) => setInFrame(event.target.valueAsNumber)} />
            )}
            {!available && <p role="alert" className="text-destructive">请检查选区和候选剩余帧数。</p>}
            <Button variant="secondary" disabled={!available || blocked || !!crossing.length || overlap} onClick={add}>
              {included ? "更新选段" : "加入试剪"}
            </Button>
          </div>
        )}
        <p className="text-xs leading-5 text-muted-foreground">
          累计提交 {draft.submittedSeconds} 秒 · 生成 {(draft.generationMillis / 1000).toFixed(1)} 秒 ·
          合成 {(draft.composeMillis / 1000).toFixed(1)} 秒 · 已采用 {draft.adoptedFrames} 帧
        </p>
      </div>
    </div>
  );
}

function FrameTrack({ title, segments, work, target, onSelect }: {
  title: "计划" | "实测";
  segments: Span[];
  work: Span;
  target: Span;
  onSelect: (span: Span) => void;
}) {
  const scale = 100 / (work.end - work.start);
  return (
    <div className="grid min-w-0 grid-cols-[auto_minmax(0,1fr)] items-start gap-3">
      <span className="text-xs leading-6 text-muted-foreground">{title}</span>
      {segments.length ? (
        <div className="flex min-w-0 flex-col gap-2">
          <div className="relative flex h-6 items-center" aria-hidden="true">
            {segments.map((span, i) => (
              <span key={i} className={`absolute h-3 rounded-sm border border-background ${
                title === "实测" ? "bg-primary/40" : "bg-muted-foreground/30"
              }`} style={{ left: `${(span.start - work.start) * scale}%`, width: `${(span.end - span.start) * scale}%` }} />
            ))}
            {validSpan(target, work) && (
              <span className="absolute h-4 rounded-sm border border-primary bg-primary/20"
                style={{ left: `${(target.start - work.start) * scale}%`, width: `${(target.end - target.start) * scale}%` }} />
            )}
          </div>
          <div className="flex flex-wrap gap-2">
            {segments.map((span, i) => (
              <Button size="xs" variant={sameTarget(span, target) ? "secondary" : "ghost"} key={i}
                aria-pressed={sameTarget(span, target)} onClick={() => onSelect(span)}>
                {displaySpan(span)}
              </Button>
            ))}
          </div>
        </div>
      ) : <span className="text-xs leading-6 text-muted-foreground">无可用帧区间</span>}
    </div>
  );
}
