"use client";

import { useState } from "react";
import {
  CheckCheck,
  GitBranch,
  GitCompare,
  RefreshCw,
  RotateCcw,
  XCircle,
} from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  supervisionApi,
  type DefectTagInfo,
  type GovernanceSnapshot,
  type LineageEdge,
  type MinimalRerunManifest,
  type TargetDiffView,
} from "@/lib/api/supervision";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  buildBatchApprovePayload,
  buildBatchRejectPayload,
} from "@/lib/supervision-helpers";
import {
  formatDateTime,
  formatTargetLabel,
  GovernanceStateBadge,
} from "./supervision-badges";

interface Props {
  projectId: number;
  targets: GovernanceSnapshot[];
  defectTags: DefectTagInfo[];
  edges: LineageEdge[];
  manifest: MinimalRerunManifest | null;
  onRefresh: () => Promise<void>;
}

export function SignOffLineagePanel({
  projectId,
  targets,
  defectTags,
  edges,
  manifest,
  onRefresh,
}: Props) {
  const [selected, setSelected] = useState<Record<string, TargetDiffView>>({});
  const [rejectTags, setRejectTags] = useState<string[]>([]);
  const [rejectTimecode, setRejectTimecode] = useState("");
  const [rejectNote, setRejectNote] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [syncingLineage, setSyncingLineage] = useState(false);
  const [diffView, setDiffView] = useState<TargetDiffView | null>(null);
  const [loadingDiff, setLoadingDiff] = useState(false);

  const keyOf = (item: GovernanceSnapshot) => `${item.targetKind}:${item.targetId}`;

  const toggleSelect = async (item: GovernanceSnapshot) => {
    const key = keyOf(item);
    if (selected[key]) {
      setSelected((prev) => {
        const next = { ...prev };
        delete next[key];
        return next;
      });
      return;
    }
    try {
      const review = await supervisionApi.getTargetDiff(projectId, item.targetKind, item.targetId);
      if (review.governance.version !== item.version) {
        toast.error("审片状态已变化，请刷新后重新选择");
        return;
      }
      setSelected((prev) => ({ ...prev, [key]: review }));
    } catch (error) {
      toastApiError(error, "获取审片依据失败");
    }
  };

  const toggleTag = (code: string) => {
    setRejectTags((prev) => {
      if (prev.includes(code)) {
        return prev.filter((item) => item !== code);
      }
      return [...prev, code];
    });
  };

  const selectedItems = targets.map((item) => selected[keyOf(item)]).filter(Boolean);

  const handleBatchApprove = async () => {
    if (selectedItems.length === 0) {
      toast.error("请先勾选要放行的合格目标");
      return;
    }
    try {
      setSubmitting(true);
      await supervisionApi.batchSignOff(
        projectId,
        buildBatchApprovePayload(selectedItems),
      );
      toast.success(`已批量放行并锁稿 ${selectedItems.length} 项`);
      setSelected({});
      await onRefresh();
    } catch (error) {
      toastApiError(error, "批量放行失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleBatchReject = async () => {
    if (selectedItems.length === 0) {
      toast.error("请先勾选需要打回的问题目标");
      return;
    }
    if (rejectTags.length === 0 && !rejectNote.trim()) {
      toast.error("请至少勾选一个结构化缺陷标签或填写整改批注");
      return;
    }
    try {
      setSubmitting(true);
      await supervisionApi.batchSignOff(
        projectId,
        buildBatchRejectPayload(selectedItems, rejectTags, rejectTimecode, rejectNote),
      );
      toast.success(`已打回 ${selectedItems.length} 项并回流缺陷约束至项目记忆库`);
      setSelected({});
      setRejectTags([]);
      setRejectTimecode("");
      setRejectNote("");
      await onRefresh();
    } catch (error) {
      toastApiError(error, "局部打回失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleSyncLineage = async () => {
    try {
      setSyncingLineage(true);
      const synced = await supervisionApi.syncLineage(projectId);
      toast.success(`已同步全链路血缘图（共 ${synced.length} 条依赖边）`);
      await onRefresh();
    } catch (error) {
      toastApiError(error, "同步血缘图失败");
    } finally {
      setSyncingLineage(false);
    }
  };

  const handleOpenDiff = async (targetKind: string, targetId: number) => {
    try {
      setLoadingDiff(true);
      const data = await supervisionApi.getTargetDiff(projectId, targetKind, targetId);
      setDiffView(data);
    } catch (error) {
      toastApiError(error, "加载候选修订 Diff 失败");
    } finally {
      setLoadingDiff(false);
    }
  };

  return (
    <div className="space-y-6">
      {/* 批量局部签收工具条 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h3 className="text-base font-semibold">镜头与资产局部签收</h3>
            <p className="text-xs text-muted-foreground">
              已选 {selectedItems.length} 项。可一键放行合格项并锁稿，或仅对问题项打回并挂载结构化缺陷标签。
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Button variant="outline" onClick={handleSyncLineage} disabled={syncingLineage}>
              <GitBranch className="size-4" />
              {syncingLineage ? "同步中..." : `同步血缘 (${edges.length} 边)`}
            </Button>
            <Button onClick={handleBatchApprove} disabled={submitting || selectedItems.length === 0}>
              <CheckCheck className="size-4" />
              一键放行并锁稿
            </Button>
          </div>
        </div>

        <div className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-3">
          <div className="text-xs font-medium text-muted-foreground">局部打回缺陷标签（支持多选）</div>
          <div className="flex flex-wrap gap-3 p-1">
            {defectTags.map((tag) => {
              const checked = rejectTags.includes(tag.code);
              return (
                <label
                  key={tag.code}
                  className="inline-flex items-center gap-2 text-xs cursor-pointer select-none"
                  title={tag.guidance}
                >
                  <Checkbox
                    checked={checked}
                    onCheckedChange={() => toggleTag(tag.code)}
                  />
                  <span>{tag.label}</span>
                </label>
              );
            })}
          </div>
          <div className="grid gap-3 md:grid-cols-4 p-1">
            <div className="flex flex-col gap-2 min-w-0">
              <Label htmlFor="reject-timecode">问题时间点</Label>
              <Input
                id="reject-timecode"
                value={rejectTimecode}
                onChange={(event) => setRejectTimecode(event.target.value)}
                placeholder="例如：00:02.4 - 00:03.8"
              />
            </div>
            <div className="flex flex-col gap-2 md:col-span-2 min-w-0">
              <Label htmlFor="reject-note">整改批注</Label>
              <Input
                id="reject-note"
                value={rejectNote}
                onChange={(event) => setRejectNote(event.target.value)}
                placeholder="描述具体需要局部补拍或修正的画面/对白细节"
              />
            </div>
            <div className="flex items-end">
              <Button
                variant="destructive"
                className="w-full"
                disabled={submitting || selectedItems.length === 0}
                onClick={handleBatchReject}
              >
                <XCircle className="size-4" />
                局部打回所选项
              </Button>
            </div>
          </div>
        </div>
      </div>

      {/* 目标治理状态与血缘影响列表 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 space-y-3 backdrop-blur-sm">
        <div className="flex items-center justify-between">
          <h4 className="text-sm font-semibold">创作目标状态与血缘标记（{targets.length}）</h4>
          <Button variant="ghost" size="sm" onClick={onRefresh}>
            <RefreshCw className="size-3.5" />
            刷新列表
          </Button>
        </div>
        {targets.length === 0 ? (
          <p className="py-6 text-center text-sm text-muted-foreground">
            暂无已登记治理状态的目标。执行预检、血缘同步或状态流转后将在此展示。
          </p>
        ) : (
          <div className="space-y-2">
            {targets.map((item) => {
              const itemKey = keyOf(item);
              const checked = Boolean(selected[itemKey]);
              return (
                <div
                  key={itemKey}
                  className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-border/20 bg-background/70 p-3"
                >
                  <div className="flex items-start gap-3 min-w-0">
                    <Checkbox
                      checked={checked}
                      onCheckedChange={() => toggleSelect(item)}
                      aria-label={`选择 ${formatTargetLabel(item.targetKind, item.targetId)}`}
                    />
                    <div className="space-y-1 min-w-0">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-medium text-sm">
                          {formatTargetLabel(item.targetKind, item.targetId)}
                        </span>
                        <GovernanceStateBadge state={item.state} />
                        <span className="text-xs text-muted-foreground">v{item.version}</span>
                        {item.consecutiveReworks > 0 && (
                          <Badge variant="outline">连续返修 {item.consecutiveReworks} 次</Badge>
                        )}
                      </div>
                      {item.dirtyReason && (
                        <p className="text-xs text-destructive">
                          上游血缘标脏：{item.dirtyReason}（源：{formatTargetLabel(item.dirtySourceKind, item.dirtySourceId)}）
                        </p>
                      )}
                      {item.lastDefectTags.length > 0 && (
                        <div className="flex flex-wrap gap-1">
                          {item.lastDefectTags.map((tag) => (
                            <Badge key={tag} variant="destructive">
                              {defectTags.find((t) => t.code === tag)?.label ?? tag}
                            </Badge>
                          ))}
                        </div>
                      )}
                      {item.lastReviewNote && (
                        <p className="text-xs text-muted-foreground">
                          批注：{item.lastReviewNote}
                          {item.lastReviewTimecode ? ` [${item.lastReviewTimecode}]` : ""}
                        </p>
                      )}
                    </div>
                  </div>
                  <Button
                    variant="outline"
                    size="sm"
                    disabled={loadingDiff}
                    onClick={() => handleOpenDiff(item.targetKind, item.targetId)}
                  >
                    <GitCompare className="size-3.5" />
                    修订 Diff
                  </Button>
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* 修订版与候选 Diff 对照面板 */}
      {diffView && (
        <div className="rounded-xl border border-border/40 bg-card p-5 space-y-4">
          <div className="flex items-center justify-between gap-2">
            <div>
              <h4 className="text-base font-semibold">修订版与候选 Diff：{diffView.title}</h4>
              <p className="text-xs text-muted-foreground">
                对比前后提示词、媒体产物版本与预检指标变化
              </p>
            </div>
            <Button variant="ghost" size="sm" onClick={() => setDiffView(null)}>
              关闭对照
            </Button>
          </div>
          <div className="grid gap-4 md:grid-cols-2">
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-1.5">
              <div className="text-xs font-medium text-muted-foreground">上一修订提示词</div>
              <p className="text-xs whitespace-pre-wrap">{diffView.previousPrompt || "—"}</p>
              <div className="text-xs font-medium text-muted-foreground pt-2">上一媒体版本</div>
              <p className="text-xs font-mono break-all">{diffView.previousMediaUrl || "—"}</p>
            </div>
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-1.5">
              <div className="text-xs font-medium text-muted-foreground">
                当前提示词 {diffView.promptChanged ? "（已变更）" : ""}
              </div>
              <p className="text-xs whitespace-pre-wrap">{diffView.currentPrompt || "—"}</p>
              <div className="text-xs font-medium text-muted-foreground pt-2">
                当前媒体版本 {diffView.mediaChanged ? "（已更新）" : ""}
              </div>
              <p className="text-xs font-mono break-all">{diffView.currentMediaUrl || "—"}</p>
            </div>
          </div>
          {diffView.revisions.length > 0 && (
            <div className="space-y-1.5">
              <div className="text-xs font-medium text-muted-foreground">审片与修订历史</div>
              {diffView.revisions.slice(0, 6).map((rev) => (
                <div
                  key={rev.eventId}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs"
                >
                  <span>
                    第 {rev.revisionNo} 轮 · {rev.decision} · {rev.note || "无备注"}
                  </span>
                  <span className="text-muted-foreground">{formatDateTime(rev.createTime)}</span>
                </div>
              ))}
            </div>
          )}
        </div>
      )}

      {/* 最小重跑清单预览 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 space-y-3 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <RotateCcw className="size-4 text-primary" />
            <h4 className="text-sm font-semibold">
              最小重跑清单（Minimal Re-run Manifest · {manifest?.totalRerunTargets ?? 0} 项）
            </h4>
          </div>
          <div className="flex items-center gap-2 text-xs text-muted-foreground">
            <span>打回：{manifest?.countByState?.REJECTED ?? 0}</span>
            <span>标脏：{manifest?.countByState?.DIRTY ?? 0}</span>
            <span>预检拦截：{manifest?.countByState?.PRECHECK_FAILED ?? 0}</span>
          </div>
        </div>
        {!manifest || manifest.items.length === 0 ? (
          <p className="py-4 text-center text-xs text-muted-foreground">
            当前无待局部补拍目标，所有已锁稿镜头均处于健康基线状态。
          </p>
        ) : (
          <div className="space-y-2">
            {manifest.items.map((item) => (
              <div
                key={`${item.targetKind}:${item.targetId}`}
                className="rounded-lg border border-border/20 bg-background/70 p-3 flex flex-wrap items-center justify-between gap-2 text-xs"
              >
                <div className="space-y-1">
                  <div className="flex items-center gap-2">
                    <span className="font-medium">
                      {formatTargetLabel(item.targetKind, item.targetId)}
                    </span>
                    <GovernanceStateBadge state={item.state} />
                    {item.timecode && <Badge variant="outline">{item.timecode}</Badge>}
                  </div>
                  <div className="text-muted-foreground">
                    {item.dirtyReason || item.reviewNote || "等待 Agent 按清单精准局部重跑"}
                  </div>
                </div>
                <div className="flex flex-wrap gap-1">
                  {item.defectTags.map((tag) => (
                    <Badge key={tag} variant="destructive">
                      {defectTags.find((t) => t.code === tag)?.label ?? tag}
                    </Badge>
                  ))}
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
