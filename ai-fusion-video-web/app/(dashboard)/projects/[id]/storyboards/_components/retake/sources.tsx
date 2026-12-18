"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { uploadMedia } from "@/lib/api/media";
import { SafeImage } from "@/components/media/managed-image";
import { ManagedVideo } from "@/components/media/managed-video";
import { displaySpan, errorText, type Candidate, type Draft, type Take, type Info, type Source, type Span, type Write } from "./api";
import { Choice, FrameField } from "./controls";

export function HistorySource({ info, projectId, target, onBind, disabled }: {
  info: Info;
  projectId: number;
  target: Span;
  onBind: (source: Source, inFrame: number) => void;
  disabled: boolean;
}) {
  const [version, setVersion] = useState<string | null>(null);
  const [inFrame, setInFrame] = useState(0);
  const [error, setError] = useState("");
  const [uploading, setUploading] = useState(false);
  const [upload, setUpload] = useState<Source>();
  const source = upload ?? info.history.find((item) => String(item.version) === version)?.source;
  async function importVideo(file: File) {
    setUploading(true);
    setError("");
    setVersion(null);
    setUpload(undefined);
    try {
      const item = await uploadMedia(file, { projectId, requestId: crypto.randomUUID() });
      setUpload({ mediaId: item.id, version: item.version });
      setInFrame(0);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setUploading(false);
    }
  }

  return (
    <div className="flex min-w-0 flex-col gap-3">
      {info.history.length ? (
        <Choice label="同分镜历史" items={info.history.map((row) => ({
          value: String(row.version), label: `版本 ${row.version}${row.source ? "" : " · 不可用"}`,
        }))} value={version} disabled={uploading} onChange={(value) => {
          setVersion(value);
          setUpload(undefined);
          setInFrame(0);
          setError("");
        }} />
      ) : <span className="text-xs text-muted-foreground">还没有旧版，可导入已对齐的片段。</span>}
      <label className="flex min-w-0 flex-col gap-2 text-xs text-muted-foreground">
        导入对齐片段
        <Input type="file" accept="video/*" disabled={uploading || disabled} onChange={(e) => {
          const file = e.target.files?.[0];
          if (file) {
            void importVideo(file);
          }
          e.target.value = "";
        }} />
      </label>
      {uploading && <span role="status">正在导入…</span>}
      {error && <p role="alert" className="text-destructive">{error}</p>}
      {source && (
        <>
          <ManagedVideo controls playsInline muted className="max-h-40 w-full rounded-lg bg-black"
            aria-label="历史素材" src={`media://${source.mediaId}`} />
          <FrameField label="素材入点" value={inFrame} min={0} max={2147483647} onChange={setInFrame} />
          <Button variant="outline" disabled={disabled || !Number.isInteger(inFrame) || inFrame < 0}
            onClick={() => onBind(source, inFrame)}>
            加入候选{target.end > target.start ? ` · ${target.end - target.start} 帧` : ""}
          </Button>
        </>
      )}
    </div>
  );
}

const states: Record<string, string> = {
  READY: "可选", QUEUED: "排队中", RUNNING: "生成中", FAILED: "生成失败",
  CANCELLED: "已取消", UNAVAILABLE: "原件不可用", NEEDS_REVIEW: "待核对", UNKNOWN_SUBMISSION: "远端结果未知",
};

export function CandidateList({ draft, active, onSelect, write, disabled, canRetry, onRetry }: {
  draft: Draft;
  active?: Candidate;
  onSelect: (item: Candidate) => void;
  canRetry: boolean;
  onRetry: (take: Take) => void;
  write: Write;
  disabled: boolean;
}) {
  return (
    <section className="flex min-w-0 flex-col gap-2">
      <h3 className="font-medium">候选 · {draft.candidates.filter((item) => item.state === "READY").length} 条可选</h3>
      {draft.candidates.length === 0 && <p className="text-xs text-muted-foreground">选取历史片段或提交补拍。</p>}
      {draft.candidates.map((item, n) => ({ item, n }))
        .sort((a, b) => a.item.target.start - b.item.target.start || b.n - a.n).map(({ item, n }) => (
        <div key={item.id} className="flex min-w-0 flex-wrap items-center gap-2">
          <Button className="min-w-0 flex-1 justify-start" aria-pressed={item.id === active?.id}
            variant={item.id === active?.id ? "secondary" : "ghost"} disabled={!item.source || disabled}
            onClick={() => onSelect(item)}>
            <span className="truncate">{n + 1} · {item.plan ? "补拍" : "选段"} {displaySpan(item.target)} · {states[item.state]}</span>
          </Button>
          {item.taskId && ["QUEUED", "RUNNING"].includes(item.state) && (
            <Button variant="ghost" disabled={disabled} onClick={() => void write("CANCEL", { taskId: item.taskId })}>
              取消
            </Button>
          )}
          {item.plan?.action && ["READY", "FAILED", "CANCELLED", "UNAVAILABLE"].includes(item.state) && (
            <Button variant="ghost" disabled={!canRetry} onClick={() => onRetry(item.plan!)}
              title={canRetry ? "沿用这段的动作、参考图和模型设置" : "请先处理补拍清单和当前动作"}
              aria-label={`重拍 ${displaySpan(item.target)} 候选 ${n + 1}`}>
              重拍这段
            </Button>
          )}
          {item.plan && <CandidateDetails item={item} plan={item.plan} />}
        </div>
      ))}
    </section>
  );
}

function CandidateDetails({ item, plan }: { item: Candidate; plan: Take }) {
  const [open, setOpen] = useState(false);
  return (
    <details className="w-full min-w-0 break-words text-xs leading-5 text-muted-foreground"
      onToggle={(event) => setOpen(event.currentTarget.open)}>
      <summary className="cursor-pointer">
        {plan.model} · 已提交 {item.submittedSeconds} 秒 · 耗时 {(item.generationMillis / 1000).toFixed(1)} 秒
      </summary>
      {open && (
        <>
          <p>任务 {item.taskId}</p>
          <p>工作流 {plan.workflowVersionId ?? "—"} · {plan.resolution ?? "—"} · 种子 {plan.seed ?? "模型默认"}</p>
          <p className="whitespace-pre-wrap">{plan.prompt}</p>
          <p>同镜衔接帧 {plan.guides.join("、") || "无"}</p>
          <div className="flex flex-wrap gap-2">
            {plan.orderedImages?.map((url, i) => (
              <figure key={i} className="w-16">
                <SafeImage src={url} className="aspect-square w-full rounded-lg object-cover" alt={`图 ${i + 1}`} />
                <figcaption>图 {i + 1}</figcaption>
              </figure>
            ))}
          </div>
        </>
      )}
    </details>
  );
}
