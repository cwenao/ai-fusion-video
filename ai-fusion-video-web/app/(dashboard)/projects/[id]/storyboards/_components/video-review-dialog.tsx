"use client";

import { useEffect, useState } from "react";
import { Lock, LockOpen } from "lucide-react";
import { Input } from "@/components/ui/input";
import { useEditorHost } from "@/components/editor-host/editor-host";
import { ManagedVideo } from "@/components/media/managed-video";
import { DialogContent } from "@/components/shared/dialog-content";
import { DialogScrollBody } from "@/components/shared/dialog-scroll-body";
import { Button } from "@/components/ui/button";
import { Dialog, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { storyboardApi, type ShotVideoChange, type StoryboardItem } from "@/lib/api/storyboard";
import { toastApiError } from "@/lib/api/toast-api-error";
import type { VideoUpdateHandler } from "../storyboard-types";
import { actorLabels, describeChange, reviewLabels, reviewOptions } from "./video-review";

export function VideoReviewDialog({ item, source, onUpdate, onClose }: {
  item: StoryboardItem;
  source: string;
  onUpdate: VideoUpdateHandler;
  onClose: () => void;
}) {
  const [saving, setSaving] = useState(false);
  const [retry, setRetry] = useState(0);

  const policy = useEditorHost()?.policy;
  const managed = policy?.mode === "STUDIO";
  const blocked = policy?.mode === "FROZEN" || (managed && !policy.canManage);
  const [reason, setReason] = useState("");

  async function save(change: Partial<Pick<StoryboardItem, "videoReviewStatus" | "videoLocked">>) {
    setSaving(true);
    try {
      const videoLockReason = managed && change.videoLocked !== undefined ? reason.trim() : undefined;
      await onUpdate({ id: item.id, version: item.version, ...change, videoLockReason });
      if (videoLockReason) {
        setReason("");
      }
    } catch (error) {
      toastApiError(error, "视频状态更新失败");
    } finally {
      setSaving(false);
    }
  }

  return (
    <Dialog open onOpenChange={(next) => {
      if (!next) {
        onClose();
      }
    }}>
      <DialogContent
        className="flex max-h-[calc(100vh-2rem)] flex-col overflow-hidden"
        onClick={(event) => event.stopPropagation()}
      >
        <DialogHeader className="shrink-0 pr-8">
          <DialogTitle>视频审核 · 镜头 {item.shotNumber || item.autoShotNumber || item.id}</DialogTitle>
          <DialogDescription className="sr-only">预览当前视频，更新审核状态和锁定设置，查看操作记录。</DialogDescription>
        </DialogHeader>
        <DialogScrollBody className="flex flex-col gap-4">
          <ManagedVideo key={source} src={source} controls playsInline preload="metadata"
            className="aspect-video max-h-56 w-full shrink-0 rounded-lg bg-black object-contain" />
          <section className="flex flex-col gap-2">
            <h3 className="text-sm font-medium">审核状态</h3>
            <div className="flex flex-wrap items-center gap-2" role="group" aria-label="审核状态">
              {reviewOptions.map((status) => {
                const selected = item.videoReviewStatus === status;
                return (
                  <Button
                    key={status}
                    variant={selected ? "default" : "outline"}
                    className="flex-1"
                    aria-pressed={selected}
                    disabled={saving || blocked || (managed && item.videoLocked)}
                    onClick={() => {
                      if (!selected) {
                        void save({ videoReviewStatus: status });
                      }
                    }}
                  >
                    {reviewLabels[status]}
                  </Button>
                );
              })}
            </div>
          </section>
          <section className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex min-w-0 flex-1 flex-col gap-1">
              <h3 className="text-sm font-medium" aria-live="polite">{item.videoLocked ? "已锁定" : "未锁定"}</h3>
              <p className="text-xs text-muted-foreground">锁定后无法补拍、剪辑、合成、替换或删除视频。</p>
            </div>
            <Button
              variant="outline"
              disabled={saving || blocked || (managed && !reason.trim())}
              onClick={() => void save({ videoLocked: !item.videoLocked })}
            >
              {item.videoLocked ? <LockOpen /> : <Lock />}
              {item.videoLocked ? "解锁视频" : "锁定视频"}
            </Button>
          </section>
          {blocked ? (
            <p role="status" className="text-sm text-muted-foreground">
              {policy?.mode === "FROZEN" ? "项目制作已暂停" : "请联系项目负责人审核或调整锁定状态"}
            </p>
          ) : managed && (
            <label className="flex min-w-0 flex-col gap-2 text-sm">
              {item.videoLocked ? "解锁原因" : "锁定原因"}
              <Input value={reason} maxLength={500} required disabled={saving}
                aria-invalid={reason.length > 0 && !reason.trim()}
                onChange={(event) => setReason(event.target.value)} />
            </label>
          )}
          <section className="flex flex-col gap-2 border-t border-border/20 pt-4">
            <h3 className="text-sm font-medium">操作记录</h3>
            <VideoHistory key={`${item.id}:${item.version}:${retry}`} shotId={item.id}
              onRetry={() => setRetry((value) => value + 1)} />
          </section>
        </DialogScrollBody>
      </DialogContent>
    </Dialog>
  );
}

function VideoHistory({ shotId, onRetry }: { shotId: number; onRetry: () => void }) {
  const [events, setEvents] = useState<ShotVideoChange[] | "failed" | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    storyboardApi.videoHistory(shotId, controller.signal).then(setEvents).catch(() => {
      if (!controller.signal.aborted) {
        setEvents("failed");
      }
    });
    return () => controller.abort();
  }, [shotId]);

  if (events === "failed") {
    return (
      <div className="flex items-center justify-between gap-2 text-sm" role="alert">
        操作记录加载失败
        <Button variant="outline" onClick={onRetry}>重试</Button>
      </div>
    );
  }
  if (!events?.length) {
    return <p className="text-sm text-muted-foreground" role="status">{events ? "暂无操作记录" : "正在加载…"}</p>;
  }
  return (
    <ol className="flex flex-col gap-3">
      {events.map((change) => (
        <li key={change.version} className="flex flex-col gap-1 text-sm">
          {describeChange(change)}
          {change.videoLockReason && (
            <p className="whitespace-pre-wrap break-words">{change.videoLockReason}</p>
          )}
          <div className="flex flex-wrap gap-2 text-xs text-muted-foreground">
            <span>{actorLabels[change.origin]} #{change.actorUserId}</span>
            <time dateTime={change.changedAt}>{new Date(change.changedAt).toLocaleString("zh-CN")}</time>
          </div>
        </li>
      ))}
    </ol>
  );
}
