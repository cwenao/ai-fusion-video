"use client";

import { useCallback, useEffect, useState } from "react";
import Image from "next/image";
import {
  AlertTriangle,
  Eye,
  Grid2x2,
  Link2,
  RefreshCw,
  ShieldAlert,
} from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { resolveMediaUrl } from "@/lib/api/client";
import { accessMedia } from "@/lib/api/media";
import {
  supervisionPhase2aApi,
  type VlmCriticReportView,
} from "@/lib/api/supervision-phase2a";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  extractVlmDimensionBars,
  VLM_VERDICT_META,
} from "@/lib/supervision-phase2a-helpers";
import { formatDateTime, formatTargetLabel } from "./supervision-badges";

interface Props {
  projectId: number;
}

const TARGET_KINDS = [
  { value: "shot", label: "分镜镜头 (shot)" },
  { value: "assetItem", label: "子资产图 (assetItem)" },
];

const GRID_LAYOUTS = [
  { value: "2x2", label: "2x2 四帧宫格" },
  { value: "3x2", label: "3x2 六帧宫格" },
];

export function VlmContinuityCriticPanel({ projectId }: Props) {
  const [reports, setReports] = useState<VlmCriticReportView[]>([]);
  const [selected, setSelected] = useState<VlmCriticReportView | null>(null);
  const [loading, setLoading] = useState(false);
  const [evaluating, setEvaluating] = useState(false);
  const [sheetPreviewUrl, setSheetPreviewUrl] = useState<string | null>(null);
  const [tailPreviewUrl, setTailPreviewUrl] = useState<string | null>(null);

  const [targetKind, setTargetKind] = useState("shot");
  const [targetId, setTargetId] = useState("");
  const [mediaResourceId, setMediaResourceId] = useState("");
  const [gridLayout, setGridLayout] = useState<"2x2" | "3x2">("2x2");
  const [maxSelfHeal, setMaxSelfHeal] = useState("3");

  const loadReports = useCallback(async () => {
    try {
      setLoading(true);
      const list = await supervisionPhase2aApi.listVlmCriticReports(projectId, 30);
      setReports(list);
      setSelected((prev) => {
        if (prev) {
          return list.find((item) => item.id === prev.id) ?? list[0] ?? null;
        }
        return list[0] ?? null;
      });
    } catch (error) {
      toastApiError(error, "加载视觉连续性预审记录失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadReports();
  }, [loadReports]);

  useEffect(() => {
    let cancelled = false;
    const resolvePreviews = async () => {
      setSheetPreviewUrl(null);
      setTailPreviewUrl(null);
      if (!selected) {
        return;
      }
      try {
        if (selected.contactSheetMediaId) {
          const access = await accessMedia(selected.contactSheetMediaId);
          if (!cancelled) {
            setSheetPreviewUrl(resolveMediaUrl(access.url) ?? null);
          }
        }
        if (selected.tailFrameMediaId) {
          const tailAccess = await accessMedia(selected.tailFrameMediaId);
          if (!cancelled) {
            setTailPreviewUrl(resolveMediaUrl(tailAccess.url) ?? null);
          }
        }
      } catch {
        // 媒体预览签发失败时保留托管 ID 展示，不阻塞详情浏览
      }
    };
    void resolvePreviews();
    return () => {
      cancelled = true;
    };
  }, [selected]);

  const handleEvaluate = async () => {
    const parsedTargetId = Number(targetId);
    if (!parsedTargetId || !mediaResourceId.trim()) {
      toast.warning("请填写目标 ID 与项目托管 mediaResourceId");
      return;
    }
    try {
      setEvaluating(true);
      const created = await supervisionPhase2aApi.evaluateVlmCritic(projectId, {
        targetKind,
        targetId: parsedTargetId,
        mediaResourceId: mediaResourceId.trim(),
        gridLayout,
        maxSelfHealAttempts: Math.max(1, Math.min(5, Number(maxSelfHeal) || 3)),
      });
      setSelected(created);
      if (created.verdict === "PASS") {
        toast.success(`视觉连续性预审通过（${created.overallScore} 分），尾帧接力锚点已就绪`);
      } else if (created.verdict === "SELF_HEAL_REQUIRED") {
        toast.warning(`第 ${created.consecutiveFailures}/${created.maxSelfHealAttempts} 轮预审打回，已输出 Agent 自愈处方`);
      } else {
        toast.error(`连续预审超限，已自动升级至人类决策台 #${created.decisionId ?? ""}`);
      }
      await loadReports();
    } catch (error) {
      toastApiError(error, "执行视觉连续性预审失败");
    } finally {
      setEvaluating(false);
    }
  };

  return (
    <div className="space-y-6">
      {/* 发起视觉连续性预审 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h3 className="text-base font-semibold flex items-center gap-2">
              <Eye className="size-4 text-primary" />
              多模态视觉连续性预审官（VLM Critic）
            </h3>
            <p className="text-xs text-muted-foreground">
              仅处理当前项目托管媒体：自动抽取宫格接触表与尾帧锚点，5 维打分并在超限时自动升级人类决策台。
            </p>
          </div>
          <Button variant="outline" onClick={loadReports} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新流水
          </Button>
        </div>

        <div className="grid gap-3 md:grid-cols-5">
          <div className="flex flex-col gap-2 min-w-0">
            <Label>目标类型</Label>
            <Select
              items={TARGET_KINDS}
              value={targetKind}
              onValueChange={(value) => {
                if (value) {
                  setTargetKind(value);
                }
              }}
            >
              <SelectTrigger>
                <SelectValue placeholder="目标类型" />
              </SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {TARGET_KINDS.map((item) => (
                    <SelectItem key={item.value} value={item.value}>
                      {item.label}
                    </SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="vlm-target-id">目标 ID</Label>
            <Input id="vlm-target-id" value={targetId} onChange={(e) => setTargetId(e.target.value)} placeholder="如 301" />
          </div>
          <div className="flex flex-col gap-2 min-w-0 md:col-span-2">
            <Label htmlFor="vlm-media-id">托管媒体 ID (UUID)</Label>
            <Input
              id="vlm-media-id"
              value={mediaResourceId}
              onChange={(e) => setMediaResourceId(e.target.value)}
              placeholder="同项目托管 mediaResourceId"
            />
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label>宫格布局</Label>
            <Select
              items={GRID_LAYOUTS}
              value={gridLayout}
              onValueChange={(value) => {
                if (value === "2x2" || value === "3x2") {
                  setGridLayout(value);
                }
              }}
            >
              <SelectTrigger>
                <SelectValue placeholder="宫格" />
              </SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {GRID_LAYOUTS.map((item) => (
                    <SelectItem key={item.value} value={item.value}>
                      {item.label}
                    </SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
        </div>

        <div className="flex flex-wrap items-end justify-between gap-3">
          <div className="flex flex-col gap-2 w-44">
            <Label htmlFor="vlm-self-heal">自愈上限轮次 (1–5)</Label>
            <Input id="vlm-self-heal" type="number" min={1} max={5} value={maxSelfHeal} onChange={(e) => setMaxSelfHeal(e.target.value)} />
          </div>
          <Button onClick={handleEvaluate} disabled={evaluating}>
            <Grid2x2 className="size-4" />
            {evaluating ? "抽帧预审中..." : "执行视觉连续性预审"}
          </Button>
        </div>
      </div>

      {/* 主详情区 + 历史自愈列表 */}
      <div className="grid gap-4 lg:grid-cols-3">
        <div className="rounded-xl border border-border/30 bg-card/50 p-4 space-y-2 backdrop-blur-sm">
          <div className="text-sm font-medium">预审与前置自愈轮次（{reports.length}）</div>
          {reports.length === 0 ? (
            <p className="py-8 text-center text-xs text-muted-foreground">暂无视觉连续性预审记录。</p>
          ) : (
            <div className="space-y-2 max-h-[520px] overflow-y-auto p-1">
              {reports.map((item) => {
                const verdictMeta = VLM_VERDICT_META[item.verdict];
                const isSelected = selected?.id === item.id;
                return (
                  <button
                    key={item.id}
                    type="button"
                    onClick={() => setSelected(item)}
                    className={`w-full text-left rounded-lg border p-3 text-xs transition-colors space-y-1 ${
                      isSelected
                        ? "border-primary bg-background/90 shadow-sm"
                        : "border-border/20 bg-background/70 hover:border-border/50"
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-medium">
                        {formatTargetLabel(item.targetKind, item.targetId)} · 第 {item.attemptNo} 轮
                      </span>
                      <Badge variant={verdictMeta.variant}>{verdictMeta.label}</Badge>
                    </div>
                    <div className="flex items-center justify-between text-muted-foreground">
                      <span>综合分 {item.overallScore}/100 · 连败 {item.consecutiveFailures}/{item.maxSelfHealAttempts}</span>
                      <span>{formatDateTime(item.createTime)}</span>
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </div>

        <div className="lg:col-span-2 rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
          {!selected ? (
            <p className="py-12 text-center text-xs text-muted-foreground">选择一条预审记录以查看宫格抽帧、5 维评分与自愈处方。</p>
          ) : (
            <>
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div>
                  <div className="text-sm font-semibold">
                    {formatTargetLabel(selected.targetKind, selected.targetId)} · 综合评分 {selected.overallScore}/100
                  </div>
                  <div className="text-xs text-muted-foreground">
                    模式：{selected.providerMode} · 第 {selected.attemptNo} 轮 · 连续未通过 {selected.consecutiveFailures}/{selected.maxSelfHealAttempts}
                  </div>
                </div>
                <div className="flex items-center gap-2">
                  <Badge variant={VLM_VERDICT_META[selected.verdict].variant}>
                    {VLM_VERDICT_META[selected.verdict].label}
                  </Badge>
                  {selected.decisionId != null && (
                    <Badge variant="destructive">
                      <ShieldAlert className="size-3 mr-1" />
                      决策单 #{selected.decisionId}
                    </Badge>
                  )}
                </div>
              </div>

              {/* 5 维得分条 */}
              <div className="grid gap-2 sm:grid-cols-5">
                {extractVlmDimensionBars(selected).map((dim) => (
                  <div key={dim.key} className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-1.5">
                    <div className="text-xs text-muted-foreground">{dim.label}</div>
                    <div className={`text-lg font-semibold ${dim.score < 70 ? "text-destructive" : ""}`}>
                      {dim.score}
                    </div>
                    <div className="h-1.5 w-full rounded-full bg-muted overflow-hidden">
                      <div
                        className={`h-full rounded-full ${dim.score < 70 ? "bg-destructive" : "bg-primary"}`}
                        style={{ width: `${Math.max(0, Math.min(100, dim.score))}%` }}
                      />
                    </div>
                  </div>
                ))}
              </div>

              {/* 宫格抽帧图与尾帧接力锚点 */}
              <div className="grid gap-3 md:grid-cols-3">
                <div className="md:col-span-2 rounded-lg border border-border/20 bg-background/70 p-3 space-y-2">
                  <div className="flex items-center justify-between text-xs">
                    <span className="font-medium">抽帧宫格接触表</span>
                    <span className="font-mono text-muted-foreground">{selected.contactSheetMediaId ?? "—"}</span>
                  </div>
                  {sheetPreviewUrl ? (
                    <Image
                      src={sheetPreviewUrl}
                      alt="抽帧宫格接触表预览"
                      width={640}
                      height={360}
                      unoptimized
                      className="w-full h-auto rounded-lg border border-border/20 object-contain max-h-64"
                    />
                  ) : (
                    <div className="py-10 text-center text-xs text-muted-foreground">
                      托管宫格媒体：{selected.contactSheetMediaId ?? "未生成"}
                    </div>
                  )}
                </div>

                <div className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-2">
                  <div className="flex items-center gap-1.5 text-xs font-medium">
                    <Link2 className="size-3.5 text-primary" />
                    尾帧接力锚点
                  </div>
                  {tailPreviewUrl ? (
                    <Image
                      src={tailPreviewUrl}
                      alt="尾帧接力锚点预览"
                      width={320}
                      height={180}
                      unoptimized
                      className="w-full h-auto rounded-lg border border-border/20 object-contain max-h-40"
                    />
                  ) : (
                    <div className="py-6 text-center text-xs text-muted-foreground">
                      {selected.tailFrameMediaId ? "尾帧锚点已入库" : "无尾帧"}
                    </div>
                  )}
                  <div className="font-mono text-[11px] text-muted-foreground break-all">
                    {selected.tailFrameMediaId ?? "—"}
                  </div>
                  <Badge variant={selected.verdict === "PASS" && selected.tailFrameMediaId ? "default" : "outline"}>
                    {selected.verdict === "PASS" && selected.tailFrameMediaId ? "已自动回填下一镜" : "待通过后接力"}
                  </Badge>
                </div>
              </div>

              {/* 缺陷帧与 8 维槽位自愈处方 */}
              {(selected.defectFrames.length > 0 || selected.slotRepairSuggestions.length > 0) && (
                <div className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-2 text-xs">
                  <div className="font-medium flex items-center gap-1.5">
                    <AlertTriangle className="size-3.5 text-destructive" />
                    问题帧与 8 维槽位自愈处方
                  </div>
                  {selected.defectFrames.map((df, i) => (
                    <div key={i} className="text-muted-foreground">
                      [{df.timestampSec}s · #{df.frameIndex + 1}] {df.code}：{df.detail}
                    </div>
                  ))}
                  {selected.slotRepairSuggestions.map((rep, i) => (
                    <div key={i} className="text-foreground">
                      • 修正槽位 <span className="font-mono">{rep.slotName}</span>（{rep.dimension}）：{rep.instruction}
                    </div>
                  ))}
                </div>
              )}
            </>
          )}
        </div>
      </div>
    </div>
  );
}
