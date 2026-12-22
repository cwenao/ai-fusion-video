"use client";

import { useCallback, useEffect, useState } from "react";
import {
  BookOpen,
  GitCommitVertical,
  RefreshCw,
  Search,
  ThumbsDown,
  ThumbsUp,
  TrendingUp,
} from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  supervisionPhase2bApi,
  type FlywheelMetricsView,
  type ShotRecipeView,
  type TargetTrajectoryDiffView,
  type TrajectoryStepView,
} from "@/lib/api/supervision-phase2b";
import { toastApiError } from "@/lib/api/toast-api-error";
import { summarizeFlywheelDelta } from "@/lib/supervision-phase2b-helpers";
import { formatDateTime, formatTargetLabel } from "./supervision-badges";

interface Props {
  projectId: number;
}

export function TrajectoryRecipeFlywheelPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(true);
  const [metrics, setMetrics] = useState<FlywheelMetricsView | null>(null);
  const [recentSteps, setRecentSteps] = useState<TrajectoryStepView[]>([]);
  const [recipes, setRecipes] = useState<ShotRecipeView[]>([]);
  const [trajectoryDiff, setTrajectoryDiff] = useState<TargetTrajectoryDiffView | null>(null);

  const [inspectTargetId, setInspectTargetId] = useState("");
  const [sceneCategoryQuery, setSceneCategoryQuery] = useState("");
  const [cameraMotionQuery, setCameraMotionQuery] = useState("");
  const [durationQuery, setDurationQuery] = useState("");
  const [searching, setSearching] = useState(false);

  const loadData = useCallback(async () => {
    try {
      setLoading(true);
      const [metricsData, stepsData, recipeList] = await Promise.all([
        supervisionPhase2bApi.getFlywheelMetrics(projectId),
        supervisionPhase2bApi.listRecentTrajectory(projectId, 30),
        supervisionPhase2bApi.recommendShotRecipes(projectId, { includeGlobal: true, topK: 8 }),
      ]);
      setMetrics(metricsData);
      setRecentSteps(stepsData);
      setRecipes(recipeList);
    } catch (error) {
      toastApiError(error, "加载创作轨迹与镜头配方飞轮数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handleInspectTrajectory = async (targetKind: string, targetId: number) => {
    try {
      const diff = await supervisionPhase2bApi.getTrajectoryDiff(projectId, targetKind, targetId);
      setTrajectoryDiff(diff);
    } catch (error) {
      toastApiError(error, "加载目标演化轨迹对比失败");
    }
  };

  const handleSearchRecipes = async () => {
    try {
      setSearching(true);
      const dur = durationQuery.trim() ? Number(durationQuery.trim()) : undefined;
      const result = await supervisionPhase2bApi.recommendShotRecipes(projectId, {
        sceneCategory: sceneCategoryQuery.trim() || undefined,
        cameraMotion: cameraMotionQuery.trim() || undefined,
        targetDurationSec: dur != null && !Number.isNaN(dur) ? dur : undefined,
        includeGlobal: true,
        topK: 10,
      });
      setRecipes(result);
    } catch (error) {
      toastApiError(error, "检索高胜率镜头配方失败");
    } finally {
      setSearching(false);
    }
  };

  const handleRecipeFeedback = async (recipeId: number, approved: boolean) => {
    try {
      await supervisionPhase2bApi.feedbackShotRecipe(projectId, {
        recipeId,
        approved,
        note: approved ? "工作台确认配方复用过审" : "工作台标记配方复用被打回",
      });
      toast.success(approved ? "已为配方加权提分" : "已记录打回并自动衰减配方权重");
      await loadData();
    } catch (error) {
      toastApiError(error, "更新配方胜率失败");
    }
  };

  const trendDelta = summarizeFlywheelDelta(metrics?.episodeTrend ?? []);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="space-y-1">
          <h2 className="text-lg font-semibold">创作轨迹透视与镜头配方飞轮</h2>
          <p className="text-xs text-muted-foreground">
            透视疑难镜头 v0 到 vN 的提示词与参数演化 Diff，检索复用高胜率 8 维 ShotRecipe 配方并追踪跨集复利曲线。
          </p>
        </div>
        <Button variant="outline" onClick={loadData} disabled={loading}>
          <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
          刷新
        </Button>
      </div>

      {/* 飞轮复利指标摘要卡片 */}
      {metrics && (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">全局一次过审率</div>
            <div className="mt-1 flex items-baseline gap-2">
              <span className="text-2xl font-semibold">
                {metrics.overallOneShotApprovalRatePct}%
              </span>
              {trendDelta.hasTrend && (
                <span className="text-xs text-muted-foreground">
                  趋势 {trendDelta.approvalGainPct >= 0 ? "+" : ""}
                  {trendDelta.approvalGainPct}%
                </span>
              )}
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">单已签收镜头平均算力</div>
            <div className="mt-1 flex items-baseline gap-2">
              <span className="text-2xl font-semibold">{metrics.avgCostPerApprovedShot}</span>
              <span className="text-xs text-muted-foreground">
                单元{trendDelta.hasTrend ? ` · 降本 ${trendDelta.costReductionPct}%` : ""}
              </span>
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">活跃镜头配方库</div>
            <div className="mt-1 flex items-baseline gap-2">
              <span className="text-2xl font-semibold">{metrics.activeRecipeCount}</span>
              <span className="text-xs text-muted-foreground">条高胜率配方</span>
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">L1 / L2 / L3 返修分布</div>
            <div className="mt-1 text-sm font-medium">
              L1 {metrics.repairLevelRatioPct.L1 ?? 0}% · L2 {metrics.repairLevelRatioPct.L2 ?? 0}% ·
              L3 {metrics.repairLevelRatioPct.L3 ?? 0}%
            </div>
          </div>
        </div>
      )}

      {/* 跨集一次过审率与单镜成本复利趋势表 */}
      {metrics && metrics.episodeTrend.length > 0 && (
        <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3">
          <div className="flex items-center gap-2">
            <TrendingUp className="size-4 text-primary" />
            <h3 className="text-base font-medium">跨集复利爬坡趋势</h3>
          </div>
          <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-4">
            {metrics.episodeTrend.map((point) => (
              <div
                key={point.episodeNumber}
                className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-1.5 text-xs"
              >
                <div className="flex items-center justify-between font-medium">
                  <span>第 {point.episodeNumber} 集</span>
                  <Badge variant="secondary">一次过审 {point.oneShotApprovalRatePct}%</Badge>
                </div>
                <div className="h-1.5 w-full overflow-hidden rounded-full bg-muted">
                  <div
                    className="h-full bg-primary"
                    style={{ width: `${Math.min(100, point.oneShotApprovalRatePct)}%` }}
                  />
                </div>
                <div className="text-muted-foreground">
                  已过审 {point.approvedTargets}/{point.totalTargets} · 均耗{" "}
                  {point.avgCostPerApprovedShot} 单元/镜
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* 疑难镜头 v0..vN 演化轨迹时间线 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-4">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div className="flex items-center gap-2">
            <GitCommitVertical className="size-4 text-primary" />
            <h3 className="text-base font-medium">疑难镜头 v0 → vN 演化对比时间线</h3>
          </div>
          <div className="flex items-end gap-2">
            <div className="flex min-w-0 flex-col gap-1">
              <Label htmlFor="trajectory-shot-id" className="text-xs">
                查看镜头 ID
              </Label>
              <Input
                id="trajectory-shot-id"
                placeholder="镜头数字 ID"
                value={inspectTargetId}
                onChange={(e) => setInspectTargetId(e.target.value)}
              />
            </div>
            <Button
              variant="outline"
              onClick={() => {
                const parsed = Number(inspectTargetId.trim());
                if (!parsed || Number.isNaN(parsed)) {
                  toast.error("请输入有效的镜头数字 ID");
                  return;
                }
                void handleInspectTrajectory("shot", parsed);
              }}
            >
              对比演化
            </Button>
          </div>
        </div>

        {trajectoryDiff ? (
          <div className="space-y-3">
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs space-y-1">
              <div className="flex flex-wrap items-center gap-2 font-medium">
                <span>
                  {formatTargetLabel(trajectoryDiff.targetKind, trajectoryDiff.targetId)}
                </span>
                <Badge variant="outline">{trajectoryDiff.totalVersions} 个版本</Badge>
                <Badge variant="secondary">累计 {trajectoryDiff.totalComputeUnitsCost} 单元</Badge>
                <Badge variant="default">{trajectoryDiff.latestVerdictStatus}</Badge>
              </div>
              <p className="text-muted-foreground">{trajectoryDiff.stuckDiagnosis}</p>
            </div>
            <div className="space-y-2">
              {trajectoryDiff.steps.map((step) => (
                <div
                  key={step.id}
                  className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs space-y-1"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <Badge variant="outline">v{step.versionNo}</Badge>
                      <Badge variant="secondary">{step.repairLevel}</Badge>
                      <Badge variant="default">{step.verdictStatus}</Badge>
                      <span className="text-muted-foreground">
                        时长 {step.durationSec ?? "—"}s · 节拍 {step.actionBeatCount ?? "—"} · 消耗{" "}
                        {step.computeUnitsCost} 单元
                      </span>
                    </div>
                    <span className="text-muted-foreground">{formatDateTime(step.createTime)}</span>
                  </div>
                  <p className="text-foreground/90">{step.promptDiffSummary ?? "—"}</p>
                </div>
              ))}
            </div>
          </div>
        ) : recentSteps.length > 0 ? (
          <div className="flex flex-wrap gap-2">
            {recentSteps.slice(0, 8).map((step) => (
              <Button
                key={step.id}
                size="sm"
                variant="outline"
                onClick={() => void handleInspectTrajectory(step.targetKind, step.targetId)}
              >
                {formatTargetLabel(step.targetKind, step.targetId)} (v{step.versionNo} ·{" "}
                {step.verdictStatus})
              </Button>
            ))}
          </div>
        ) : (
          <div className="rounded-lg border border-border/20 bg-background/70 p-4 text-sm text-muted-foreground">
            暂无轨迹步骤记录。
          </div>
        )}
      </div>

      {/* 高胜率 ShotRecipe 配方检索与胜率反馈 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-4">
        <div className="flex items-center gap-2">
          <BookOpen className="size-4 text-primary" />
          <h3 className="text-base font-medium">高胜率镜头配方库（ShotRecipe）</h3>
        </div>
        <div className="grid gap-3 md:grid-cols-4">
          <Input
            placeholder="场次类型（如 雨夜打斗 / 室内对白）"
            value={sceneCategoryQuery}
            onChange={(e) => setSceneCategoryQuery(e.target.value)}
          />
          <Input
            placeholder="运镜原语（如 缓慢推镜 / 跟拍）"
            value={cameraMotionQuery}
            onChange={(e) => setCameraMotionQuery(e.target.value)}
          />
          <Input
            placeholder="目标时长秒数（如 4.5）"
            value={durationQuery}
            onChange={(e) => setDurationQuery(e.target.value)}
          />
          <Button variant="outline" onClick={handleSearchRecipes} disabled={searching}>
            <Search className="size-4" />
            Top-K 召回配方
          </Button>
        </div>

        {recipes.length === 0 ? (
          <div className="rounded-lg border border-border/20 bg-background/70 p-4 text-sm text-muted-foreground">
            暂无匹配的高胜率镜头配方。一次过审镜头可通过 <code>fusion_shot_recipe_distill</code> 自动蒸馏入库。
          </div>
        ) : (
          <div className="grid gap-3 md:grid-cols-2">
            {recipes.map((recipe) => (
              <div
                key={recipe.id}
                className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-2"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-sm font-semibold">{recipe.title}</span>
                  <div className="flex items-center gap-1.5">
                    <Badge variant="default">
                      胜率 {Math.round(recipe.winRateScore * 1000) / 10}%
                    </Badge>
                    <Badge variant="outline">{recipe.scope}</Badge>
                  </div>
                </div>
                <div className="flex flex-wrap gap-1.5 text-xs">
                  <Badge variant="secondary">{recipe.genreStyleTag}</Badge>
                  <Badge variant="secondary">{recipe.sceneCategory}</Badge>
                  <Badge variant="outline">{recipe.framingScale}</Badge>
                  <Badge variant="outline">{recipe.cameraMotion}</Badge>
                  <Badge variant="outline">
                    黄金时长 {recipe.optimalDurationMinSec}~{recipe.optimalDurationMaxSec}s
                  </Badge>
                </div>
                <div className="text-xs text-muted-foreground">
                  参考图范式：{recipe.refBindingPattern.join(" + ") || "—"}
                </div>
                <div className="flex items-center justify-between pt-1 text-xs">
                  <span className="text-muted-foreground">
                    复用 {recipe.reuseCount} · 过审 {recipe.approvedCount} · 打回{" "}
                    {recipe.rejectedCount}
                  </span>
                  <div className="flex items-center gap-1.5">
                    <Button
                      size="xs"
                      variant="outline"
                      onClick={() => handleRecipeFeedback(recipe.id, true)}
                    >
                      <ThumbsUp className="size-3" />
                      过审+权
                    </Button>
                    <Button
                      size="xs"
                      variant="ghost"
                      onClick={() => handleRecipeFeedback(recipe.id, false)}
                    >
                      <ThumbsDown className="size-3" />
                      打回-权
                    </Button>
                  </div>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
