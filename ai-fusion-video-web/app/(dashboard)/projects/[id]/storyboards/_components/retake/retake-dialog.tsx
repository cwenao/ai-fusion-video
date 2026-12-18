"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DialogScrollBody } from "@/components/shared/dialog-scroll-body";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import type { StoryboardItem } from "@/lib/api/storyboard";
import { baseKey, call, displaySpan, draftKey, errorText, fps, type Draft, type FrameIndex, type Info,
  type Span, type Write } from "./api";
import { validSpan } from "./controls";
import { EditDraft, type DraftEditor } from "./edit-draft";
import { FrameViewer } from "./frame-viewer";

export function RetakeDialog({ item, projectId, onClose }: {
  item: StoryboardItem;
  projectId: number;
  onClose: () => void;
}) {
  const scope = useMemo(() => ({
    projectId: String(projectId), sceneId: String(item.storyboardSceneId), shotId: String(item.id),
  }), [projectId, item.storyboardSceneId, item.id]);
  const [info, setInfo] = useState<Info>();
  const [draft, setDraft] = useState<Draft>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [retry, setRetry] = useState(0);
  const editor = useRef<DraftEditor>(null);
  const { confirm } = useConfirm();
  const request = useRef<{ key: string; id: string } | null>(null);
  const locked = useRef(false);

  useEffect(() => {
    const controller = new AbortController();
    void call<Info>(scope, "INSPECT", {}, controller.signal).then(setInfo).catch((e) => {
      if (!controller.signal.aborted) {
        setError(errorText(e));
      }
    });
    return () => controller.abort();
  }, [scope, retry]);

  const composing = !!draft?.preview && ["QUEUED", "WAITING", "RUNNING"].includes(draft.preview.status);
  const running = draft?.candidates.filter((item) => ["QUEUED", "RUNNING"].includes(item.state)).length ?? 0;
  const [pollError, setPollError] = useState("");

  const refresh = useCallback(async (draftId: string, signal?: AbortSignal) => {
    const next = await call<Draft>(scope, "STATUS", { draftId }, signal);
    if (!signal?.aborted) {
      setPollError("");
      setDraft((previous) => previous?.draftId === next.draftId && previous.draftVersion > next.draftVersion ? previous : next);
    }
  }, [scope]);

  const draftId = draft?.draftId;
  useEffect(() => {
    if (!draftId || (!running && !composing) || busy) {
      return;
    }
    let timer: ReturnType<typeof setTimeout>;
    let controller: AbortController | undefined;
    let delay = 2000;

    async function poll(id: string) {
      const current = new AbortController();
      controller = current;
      try {
        await refresh(id, current.signal);
      } catch (e) {
        if (!current.signal.aborted) {
          setPollError(errorText(e));
        }
      }
      if (!current.signal.aborted) {
        delay = composing ? 2000 : Math.min(12000, delay * 2);
        timer = setTimeout(() => void poll(id), delay);
      }
    }

    function stop() {
      clearTimeout(timer);
      controller?.abort();
    }

    function visibility() {
      stop();
      if (!document.hidden && draftId) {
        delay = 2000;
        void poll(draftId);
      }
    }

    if (!document.hidden) {
      timer = setTimeout(() => void poll(draftId), delay);
    }
    document.addEventListener("visibilitychange", visibility);
    return () => {
      stop();
      document.removeEventListener("visibilitychange", visibility);
    };
  }, [busy, draftId, composing, running, refresh]);

  async function leave(apply = false) {
    if (!editor.current?.hasUnsavedChanges) {
      return true;
    }
    return confirm({
      title: apply ? "应用当前试剪并离开？" : "放弃未提交的修改？",
      description: "未提交的补拍清单、动作和未试剪的选段将丢失。已提交的任务和候选会保留。",
      confirmText: apply ? "应用并离开" : "放弃修改",
      cancelText: "继续编辑",
      variant: "warning",
    });
  }

  async function submit(operation: string, data: Record<string, unknown>) {
    if (locked.current) {
      return;
    }
    locked.current = true;
    setBusy(true);
    setPollError("");
    setError("");
    setNotice("");
    try {
      if (operation === "STATUS") {
        await refresh(String(data.draftId));
        return;
      }
      const key = JSON.stringify([operation, data]);
      if (request.current?.key !== key) {
        request.current = { key, id: crypto.randomUUID() };
      }
      const next = await call<Draft>(scope, operation, { ...data, requestId: request.current.id });
      request.current = null;
      if (operation === "RESTORE" || operation === "APPLY") {
        setNotice(operation === "RESTORE" ? "已恢复历史视频和封面" : "已应用无损母版和封面");
        setDraft(undefined);
        setInfo(undefined);
        setRetry((n) => n + 1);
      } else {
        setDraft(next);
      }
      return next;
    } catch (e) {
      setError(errorText(e));
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

  const write: Write = async (op, data) => {
    if (op === "APPLY" && !await leave(true)) {
      return;
    }
    return submit(op, { ...draftKey(draft!), ...data });
  };
  const title = item.shotNumber || item.autoShotNumber;
  return (
    <Dialog open onOpenChange={async (next) => {
      if (!next && await leave()) {
        onClose();
      }
    }}>
      <DialogContent className="flex max-h-[calc(100vh-2rem)] flex-col gap-4 overflow-hidden p-4 sm:max-w-6xl sm:p-6"
        onClick={(e) => e.stopPropagation()}>
        <DialogHeader className="shrink-0 pr-8">
          <DialogTitle>局部修订{title ? ` · 镜头 ${title}` : ""}</DialogTitle>
          <DialogDescription>
            {draft ? `草稿 v${draft.draftVersion} · 工作区间 ${displaySpan(draft.work)}` : "按底片帧号选段，核对接缝后应用"}
          </DialogDescription>
        </DialogHeader>
        {(error || pollError) && (
          <div className="flex shrink-0 items-center gap-2">
            <p role="alert" className="min-w-0 break-words text-sm text-destructive">{error || pollError}</p>
            <Button variant="outline" disabled={busy} onClick={() => {
              setError("");
              if (draft) {
                void submit("STATUS", { draftId: draft.draftId });
              } else {
                setRetry((n) => n + 1);
              }
            }}>刷新</Button>
          </div>
        )}
        {notice && <p role="status" className="shrink-0">{notice}</p>}
        {draft?.conflict && <p role="alert" className="text-destructive">底片或分镜已更换，草稿已保留。</p>}
        <DialogScrollBody className="flex flex-col gap-4 [&>*]:shrink-0">
          {!info && !error && <p role="status">正在读取原件帧率和音轨…</p>}
          {info && (
            <>
              <div className="flex min-w-0 flex-wrap items-center justify-between gap-2">
                <Facts index={draft?.index ?? info.index} />
                {draft && (
                  <div className="flex gap-2">
                    <Button variant="ghost" disabled={busy} onClick={async () => {
                      if (!await leave()) {
                        return;
                      }
                      setDraft(undefined);
                      setInfo(undefined);
                      setError("");
                      setRetry((n) => n + 1);
                    }}>返回版本</Button>
                    <Button variant="ghost" disabled={busy} onClick={() => void submit("STATUS", { draftId: draft.draftId })}>
                      刷新状态
                    </Button>
                  </div>
                )}
              </div>
              {draft ? (
                <EditDraft ref={editor} key={draft.draftId} scope={scope} info={info} draft={draft} write={write} busy={busy} />
              ) : (
                <VersionPicker info={info} item={item} submit={submit} busy={busy} />
              )}
            </>
          )}
        </DialogScrollBody>
        {busy && <span className="shrink-0 text-xs text-muted-foreground" role="status">处理中…</span>}
      </DialogContent>
    </Dialog>
  );
}

function Facts({ index }: { index: FrameIndex }) {
  const { format, audio, frames } = index;
  return (
    <div className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-muted-foreground">
      <span>{format.width} × {format.height} · 像素比 {format.aspect ?? "—"}</span>
      <span>{format.rate.numerator}/{format.rate.denominator} 帧/秒 · {frames} 帧</span>
      <span>{format.pixels} · {[format.range, format.space, format.primaries, format.transfer].filter(Boolean).join(" / ") || "色彩未标记"}</span>
      <span>{audio ? `${audio.codec.toUpperCase()} · 起点 ${audio.start / audio.timescale} 秒 · 可用 ${audio.duration / audio.timescale} 秒` : "无声"}</span>
    </div>
  );
}

function VersionPicker({ info, item, submit, busy }: {
  info: Info;
  item: StoryboardItem;
  submit: (operation: string, args: Record<string, unknown>) => Promise<Draft | undefined>;
  busy: boolean;
}) {
  const full = { start: 0, end: info.index.frames };
  const [work, setWork] = useState<Span>(full);
  const [confirm, setConfirm] = useState<number>();
  const planned = item.duration ? Math.round(item.duration * fps(info.index)) : null;
  return (
    <div className="grid min-w-0 gap-6 lg:grid-cols-[minmax(0,1.45fr)_minmax(0,1fr)]">
      <FrameViewer base={info.base} index={info.index} target={work} work={full} onTarget={setWork} disabled={busy} />
      <div className="flex min-w-0 flex-col gap-4">
        <h3 className="font-medium">底片 · 分镜版本 {info.expectedVersion}</h3>
        {planned !== null && planned !== full.end && (
          <div className="flex flex-col gap-2">
            <p>计划 {planned} 帧，原件 {full.end} 帧，请确认工作区间。原件会保留在历史中。</p>
            {planned > 0 && planned < full.end && (
              <Button variant="outline" onClick={() => setWork({ start: 0, end: planned })}>
                选前 {planned} 帧
              </Button>
            )}
          </div>
        )}
        <Button disabled={busy || !validSpan(work, full)} onClick={() => void submit("OPEN", {
          ...baseKey(info), work, cuts: [],
        })}>确认工作区间</Button>
        {info.draftIds.length > 0 && (
          <section className="flex min-w-0 flex-col gap-2">
            <h3 className="text-xs text-muted-foreground">我的草稿</h3>
            {info.draftIds.map((draftId, i) => (
              <Button key={draftId} variant="outline" disabled={busy} onClick={() => void submit("STATUS", { draftId })}>
                继续草稿 {info.draftIds.length - i}{i === 0 ? " · 最近创建" : ""}
              </Button>
            ))}
          </section>
        )}
        {!!info.history.length && (
          <section className="flex min-w-0 flex-col gap-2">
            <h3 className="text-xs text-muted-foreground">整版恢复</h3>
            {info.history.map((row) => (
              <div key={row.version} className="flex flex-wrap items-center gap-2">
                <span>版本 {row.version}</span>
                {row.source ? (
                  confirm === row.version ? (
                    <>
                      <Button variant="outline" disabled={busy} onClick={() => void submit("RESTORE", {
                        ...baseKey(info), historyVersion: row.version,
                      })}>确认恢复视频和封面</Button>
                      <Button variant="ghost" onClick={() => setConfirm(undefined)}>取消</Button>
                    </>
                  ) : <Button variant="ghost" disabled={busy} onClick={() => setConfirm(row.version)}>恢复</Button>
                ) : <span className="text-muted-foreground">不可用</span>}
              </div>
            ))}
          </section>
        )}
      </div>
    </div>
  );
}
