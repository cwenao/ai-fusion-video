"use client";

import { useImperativeHandle, useMemo, useRef, useState, type Ref } from "react";
import { Button } from "@/components/ui/button";
import { downloadMedia } from "@/lib/api/media";
import {
  baseKey, displaySpan, sameEdits, sameTarget, type Candidate, type Draft, type Edit, type Info,
  type Scope, type Span, type Take, type Write,
} from "./api";
import { FrameField, validSpan } from "./controls";
import { FrameViewer, type View } from "./frame-viewer";
import { FrameTrack } from "./frame-track";
import { availableEdits, selectionConflict, type TakeInput } from "./take-list";
import { GenerateTake } from "./generate-take";
import { CandidateList, HistorySource } from "./sources";

export type DraftEditor = { hasUnsavedChanges: boolean };

type Props = {
  ref: Ref<DraftEditor>;
  draft: Draft;
  info: Info;
  scope: Scope;
  busy: boolean;
  write: Write;
};

export function EditDraft({ ref, draft, info, scope, busy, write }: Props) {
  const player = useRef<HTMLDivElement>(null);
  const [panel, setPanel] = useState(draft.candidates.length ? "候选" : "历史选段");
  const [modelId, setModelId] = useState(info.models.find((item) => item.defaultModel)?.id ?? null);
  const [recipe, setRecipe] = useState<{ take: Take; revision: number }>();
  const [queue, setQueue] = useState<TakeInput[]>([]);
  const [prompt, setPrompt] = useState("");
  const [view, setView] = useState<View>("底片");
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
  const toAdd = useMemo(() => availableEdits(draft.candidates, edits, cuts), [draft.candidates, edits, cuts]);
  const running = draft.candidates.filter((item) => ["RUNNING", "QUEUED"].includes(item.state)).length;
  const same = sameEdits(edits, draft.edits);
  const pending = preview && ["QUEUED", "RUNNING", "WAITING"].includes(preview.status);
  const included = edits.find((edit) => sameTarget(edit.target, target));
  const changed = active && included && (included.candidateId !== active.id || included.inFrame !== inFrame);
  const verified = preview?.status === "SUCCEEDED" && same && !changed ? preview.results : null;
  const previewable = active?.source && Number.isInteger(inFrame) && inFrame >= 0 && valid;
  const maxInFrame = active?.index ? active.index.frames - length : null;
  const available = previewable && sameTarget(target, active.target)
    && (maxInFrame === null || inFrame <= maxInFrame);

  const hasUnsavedChanges = !!prompt.trim() || queue.length > 0 || !same || !!changed;
  useImperativeHandle(ref, () => ({ hasUnsavedChanges }), [hasUnsavedChanges]);

  function showPlayer() {
    player.current?.scrollIntoView({ block: "start" });
  }

  async function choose(item: Candidate) {
    if (!item.index) {
      const result = await write("MEASURE", { candidateId: item.id });
      if (!result) {
        return;
      }
    }
    const chosen = edits.find((edit) => edit.candidateId === item.id);
    setPanel("候选");
    setView("候选");
    setCandidateId(item.id);
    setTarget(chosen?.target ?? item.target);
    setInFrame(chosen?.inFrame ?? item.inFrame);
    showPlayer();
  }

  function selectTarget(value: Span) {
    setView("底片");
    setTarget(value);
    setCandidateId(undefined);
  }

  function useAll() {
    setEdits([...edits, ...toAdd].sort((a, b) => a.target.start - b.target.start));
    selectTarget(toAdd[0].target);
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

  const overlap = selectionConflict(target, edits, cuts);
  const needsUpdate = !!changed || !!active && !included && active.inFrame !== inFrame;
  return (
    <div className="grid min-w-0 items-start gap-6 lg:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
      <div ref={player} className="flex min-w-0 scroll-mt-1 flex-col gap-3 lg:sticky lg:top-1">
        <FrameViewer index={index} base={draft.base} target={target} work={work} view={view} onView={setView}
          candidate={available && active?.source ? { source: active.source, inFrame } : undefined}
          preview={verified?.preview} onTarget={selectTarget} onCut={mark} disabled={blocked} />
        <section className="flex min-w-0 flex-col gap-2">
          <FrameTrack title="计划" segments={planned} work={work} target={target} onSelect={selectTarget} />
          <FrameTrack title="实测" segments={actual} work={work} target={target} onSelect={selectTarget} />
          {queue.length > 0 && (
            <FrameTrack title="待拍" segments={queue.map((item) => item.target)} work={work} target={target} onSelect={selectTarget} />
          )}
          {edits.length > 0 && (
            <FrameTrack title="试剪" segments={edits.map((item) => item.target)} work={work} target={target}
              onSelect={(span) => {
                selectTarget(span);
                if (verified) {
                  setView("合成预览");
                }
              }} />
          )}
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
      </div>
      <div className="flex min-w-0 flex-col gap-4">
        <div className="flex flex-wrap items-center gap-2">
          {["历史选段", "局部补拍", "候选"].map((name) => (
            <Button key={name} variant={panel === name ? "secondary" : "ghost"} aria-pressed={panel === name}
              aria-label={name === "候选" ? "候选列表" : name} onClick={() => setPanel(name)}>
              {name}{name === "候选" && ` ${draft.candidates.length}`}{name === "局部补拍" && !!queue.length && ` ${queue.length}`}
            </Button>
          ))}
        </div>
        <div hidden={panel !== "局部补拍"}>
          <GenerateTake draft={draft} models={info.models} scope={scope} target={target} disabled={blocked}
            showPlayer={showPlayer} modelId={modelId} recipe={recipe} onModel={(id) => {
              setRecipe(undefined);
              setModelId(id);
            }}
            edits={edits} queue={queue} setQueue={setQueue} prompt={prompt} setPrompt={setPrompt}
            visible={panel === "局部补拍"} select={selectTarget} write={write} onSubmitted={(next) => {
              setPanel("候选");
              setRecipe(undefined);
              const first = next.candidates[draft.candidates.length];
              if (first) {
                selectTarget(first.target);
              }
            }} />
        </div>
        {panel === "历史选段" && (
          <HistorySource info={info} projectId={Number(scope.projectId)} target={target} disabled={blocked || !valid || overlap}
            onBind={async (source, start) => {
              const result = await write("BIND", { target, inFrame: start, mediaId: source.mediaId, mediaVersion: source.version });
              if (result) {
                await choose(result.candidates[draft.candidates.length]);
              }
            }} />
        )}
        {panel !== "局部补拍" && overlap && <p role="alert" className="text-destructive">选区与已有修订重叠，请调整边界。</p>}
        {panel === "候选" && active?.source && valid && (
          <div className="flex min-w-0 flex-col gap-3">
            <FrameField label={`候选入点 · 连续取 ${length} 帧`} value={inFrame} min={0} max={maxInFrame ?? 2147483647}
              disabled={blocked} onChange={setInFrame} />
            {maxInFrame !== null && maxInFrame > 0 && (
              <input type="range" min={0} max={maxInFrame} value={Number.isFinite(inFrame) ? inFrame : 0}
                aria-label="拖动候选入点" className="w-full accent-primary" step="1"
                onChange={(event) => setInFrame(event.target.valueAsNumber)} />
            )}
            {!available && <p role="alert" className="text-destructive">请检查选区和候选剩余帧数。</p>}
            <Button variant="secondary" disabled={!available || blocked || !!crossing.length || overlap || !!included && !changed} onClick={add}>
              {included ? "更新选段" : "加入试剪"}
            </Button>
          </div>
        )}
        {panel === "候选" && (
          <>
            {toAdd.length > 1 && (
              <div className="flex flex-col gap-2">
                <Button variant="outline" disabled={blocked || needsUpdate || pending} onClick={useAll}>
                  将 {toAdd.length} 段加入试剪
                </Button>
                <p className="text-xs text-muted-foreground">
                  仅选入每段唯一可用的候选 · {toAdd.map((item) => displaySpan(item.target)).join("、")}
                </p>
              </div>
            )}
            <CandidateList draft={draft} active={active} onSelect={choose} write={write} disabled={busy}
              canRetry={!blocked && !prompt.trim() && !queue.length} onRetry={(take) => {
                selectTarget(take.target);
                setModelId(String(take.modelId));
                setRecipe((previous) => ({ take, revision: (previous?.revision ?? 0) + 1 }));
                setPrompt(take.action);
                setPanel("局部补拍");
              }} />
          </>
        )}
        {running > 0 && <p role="status" className="text-xs text-muted-foreground">{running} 条候选正在排队或生成</p>}
        <section className="flex min-w-0 flex-col gap-3 rounded-xl border border-border/30 bg-card p-4">
          <h3 className="font-medium">试剪 · {edits.length} 段 · {index.audio ? "保留底片原声" : "无声"}</h3>
          {changed && <p className="text-xs text-muted-foreground">候选或入点有变化，请更新选段后再次试剪。</p>}
          {edits.map((item) => (
            <div className="flex flex-wrap items-center gap-2" key={item.target.start}>
              <Button variant="ghost" disabled={busy} onClick={() => choose(draft.candidates.find((c) => c.id === item.candidateId)!)}>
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
              <Button variant="outline" disabled={blocked || !!changed || !!verified || (!edits.length && !draft.appliedId)}
                onClick={async () => {
                  if (await write("PREVIEW", { edits })) {
                    setView("合成预览");
                  }
                }}>
                {preview?.status === "FAILED" ? "重试合成" : "开始试剪"}
              </Button>
              {verified && (
                <Button variant="secondary" onClick={() => {
                  setView("合成预览");
                  showPlayer();
                }}>查看合成</Button>
              )}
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
        <p className="text-xs leading-5 text-muted-foreground">
          累计提交 {draft.submittedSeconds} 秒 · 生成 {(draft.generationMillis / 1000).toFixed(1)} 秒 ·
          合成 {(draft.composeMillis / 1000).toFixed(1)} 秒 · 已采用 {draft.adoptedFrames} 帧
        </p>
      </div>
    </div>
  );
}
