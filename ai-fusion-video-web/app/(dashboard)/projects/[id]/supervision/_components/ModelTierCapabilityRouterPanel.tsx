"use client";

import { useCallback, useEffect, useState } from "react";
import { Cpu, Loader2, RefreshCw, Sparkles, Wand2 } from "lucide-react";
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
import {
  supervisionPhase3bApi,
  type Motion25dPreset,
  type RouteOutcomeCode,
  type RoutingPlanView,
  type RoutingSummaryView,
  type ShotTier,
} from "@/lib/api/supervision-phase3b";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  computeLaplaceWinRatePct,
  DIALECT_FAMILY_LABELS,
  SHOT_TIER_META,
} from "@/lib/supervision-phase3b-helpers";

interface Props {
  projectId: number;
}

const TIER_ITEMS = [
  { value: "AUTO", label: "自动推导" },
  { value: "S_HERO", label: "S 级旗舰（探索赛马）" },
  { value: "A_CORE", label: "A 级主干" },
  { value: "B_TRANSITION", label: "B 级过渡（轻量/2.5D）" },
];

const MOTION_PRESET_ITEMS = [
  { value: "SLOW_PUSH_IN", label: "慢推镜（SLOW_PUSH_IN）" },
  { value: "SLOW_PULL_OUT", label: "慢拉镜（SLOW_PULL_OUT）" },
  { value: "PAN_LEFT_TO_RIGHT", label: "左向右平摇" },
  { value: "PAN_RIGHT_TO_LEFT", label: "右向左平摇" },
];

const OUTCOME_ITEMS = [
  { value: "FIRST_PASS_APPROVED", label: "一次过审" },
  { value: "TIMEOUT", label: "超时降级" },
  { value: "SAFETY_FALSE_POSITIVE", label: "误杀降级" },
  { value: "MOTION_COLLAPSE", label: "动作崩坏降级" },
];

export function ModelTierCapabilityRouterPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(true);
  const [summary, setSummary] = useState<RoutingSummaryView | null>(null);
  const [plans, setPlans] = useState<RoutingPlanView[]>([]);
  const [selectedPlan, setSelectedPlan] = useState<RoutingPlanView | null>(null);

  const [shotIdInput, setShotIdInput] = useState("");
  const [explicitTier, setExplicitTier] = useState("AUTO");
  const [stillMediaId, setStillMediaId] = useState("");
  const [motionPreset, setMotionPreset] = useState<Motion25dPreset>("SLOW_PUSH_IN");
  const [outcomeCode, setOutcomeCode] = useState<RouteOutcomeCode>("FIRST_PASS_APPROVED");
  const [submitting, setSubmitting] = useState(false);

  const loadData = useCallback(async () => {
    try {
      setLoading(true);
      const [summaryData, planList] = await Promise.all([
        supervisionPhase3bApi.getRoutingSummary(projectId),
        supervisionPhase3bApi.listRoutingPlans(projectId),
      ]);
      setSummary(summaryData);
      setPlans(planList);
      setSelectedPlan((prev) => {
        if (!prev) {
          return planList[0] ?? null;
        }
        return planList.find((item) => item.id === prev.id) ?? planList[0] ?? null;
      });
    } catch (error) {
      toastApiError(error, "加载算力分级与多模型路由数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handleClassifyAndRoute = async () => {
    const shotId = Number(shotIdInput);
    if (!Number.isInteger(shotId) || shotId <= 0) {
      toast.error("请输入有效的镜头编号 shotId");
      return;
    }
    try {
      setSubmitting(true);
      const plan = await supervisionPhase3bApi.classifyAndRouteShot(projectId, {
        shotId,
        explicitTier: explicitTier === "AUTO" ? undefined : (explicitTier as ShotTier),
        preferZeroGpu25d: explicitTier === "B_TRANSITION",
      });
      setSelectedPlan(plan);
      toast.success(`镜头 #${shotId} 已路由至 ${plan.selectedModelCode}`);
      await loadData();
    } catch (error) {
      toastApiError(error, "镜头算力分级与路由失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleReportOutcome = async () => {
    if (!selectedPlan) {
      toast.error("请先在左侧选择一条路由计划");
      return;
    }
    try {
      setSubmitting(true);
      const res = await supervisionPhase3bApi.reportRouteOutcome(projectId, {
        shotId: selectedPlan.shotId,
        outcomeCode,
      });
      setSelectedPlan(res.plan);
      if (res.exhaustedEscalated) {
        toast.warning("降级链已耗尽，已自动上报监督决策台");
      } else if (res.fellBack) {
        toast.info(`已自动降级至 ${res.plan.selectedModelCode} 并重编译方言`);
      } else {
        toast.success("已更新模型拉普拉斯平滑胜率");
      }
      await loadData();
    } catch (error) {
      toastApiError(error, "回填路由结果失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleRender25d = async () => {
    if (!selectedPlan) {
      toast.error("请先选择需要合成的镜头路由计划");
      return;
    }
    if (!stillMediaId.trim()) {
      toast.error("请输入同项目静态图托管媒体编号");
      return;
    }
    try {
      setSubmitting(true);
      const res = await supervisionPhase3bApi.renderBTier25d(projectId, {
        shotId: selectedPlan.shotId,
        stillImageMediaId: stillMediaId.trim(),
        motionPreset,
        durationSec: 3.0,
        writeBackToShot: true,
      });
      setSelectedPlan(res.plan);
      toast.success(`2.5D 微动已合成：${res.renderedMediaId}`);
      await loadData();
    } catch (error) {
      toastApiError(error, "B 级 2.5D 静帧微动渲染失败");
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="space-y-1">
          <h2 className="text-lg font-semibold">镜头 S/A/B 分级与异构多模型路由台</h2>
          <p className="text-xs text-muted-foreground">
            S 级旗舰探索赛马、A 级高胜率主力路由、B 级轻量与零 GPU 2.5D 微动合成及多模型方言编译。
          </p>
        </div>
        <Button variant="outline" onClick={loadData} disabled={loading}>
          <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
          刷新
        </Button>
      </div>

      {summary && (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">已分级路由镜头</div>
            <div className="mt-1 text-2xl font-semibold">{summary.totalRoutedShots}</div>
            <div className="mt-1 text-xs text-muted-foreground">
              S {summary.sTierCount} · A {summary.aTierCount} · B {summary.bTierCount}
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">当前估算算力消耗</div>
            <div className="mt-1 text-2xl font-semibold">{summary.totalEstimatedUnits}</div>
            <div className="mt-1 text-xs text-muted-foreground">
              全旗舰基线 {summary.baselineAllFlagshipUnits} 单元
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">预计节省算力</div>
            <div className="mt-1 text-2xl font-semibold">{summary.estimatedSavingsPct}%</div>
            <div className="mt-1 text-xs text-muted-foreground">
              节约 {summary.estimatedSavingsUnits} 单元
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">生效模型能力画像</div>
            <div className="mt-1 text-2xl font-semibold">{summary.profiles.length}</div>
            <div className="mt-1 text-xs text-muted-foreground">含拉普拉斯平滑胜率反馈</div>
          </div>
        </div>
      )}

      {/* 镜头分级与路由发起表单 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <div className="grid gap-3 p-1 md:grid-cols-[1fr_1fr_auto] md:items-end">
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="router-shot-id">镜头 ID（shotId）</Label>
            <Input
              id="router-shot-id"
              placeholder="输入当前项目分镜镜头 ID"
              value={shotIdInput}
              onChange={(e) => setShotIdInput(e.target.value)}
            />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="router-tier-select">算力等级策略</Label>
            <Select items={TIER_ITEMS} value={explicitTier} onValueChange={(v) => setExplicitTier(v ?? "AUTO")}>
              <SelectTrigger id="router-tier-select" className="w-full">
                <SelectValue placeholder="选择算力等级" />
              </SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {TIER_ITEMS.map((item) => (
                    <SelectItem key={item.value} value={item.value}>
                      {item.label}
                    </SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
          <Button onClick={handleClassifyAndRoute} disabled={submitting}>
            {submitting ? <Loader2 className="size-4 animate-spin" /> : <Sparkles className="size-4" />}
            分级并编译方言
          </Button>
        </div>
      </div>

      <div className="grid gap-4 lg:grid-cols-2">
        {/* 模型能力画像胜率矩阵 */}
        <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3">
          <div className="flex items-center gap-2 text-sm font-medium">
            <Cpu className="size-4 text-primary" />
            模型能力画像与平滑胜率矩阵
          </div>
          {loading && !summary ? (
            <div className="flex justify-center py-8">
              <Loader2 className="size-5 animate-spin text-muted-foreground" />
            </div>
          ) : (
            <div className="space-y-2">
              {(summary?.profiles ?? []).map((p) => {
                const winPct = computeLaplaceWinRatePct(
                  p.priorAlpha,
                  p.priorBeta,
                  p.attemptCount,
                  p.firstPassCount,
                );
                return (
                  <div
                    key={`${p.projectId}-${p.modelCode}-${p.generationMode}`}
                    className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-1.5"
                  >
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="flex items-center gap-2 min-w-0">
                        <span className="font-medium text-sm truncate">{p.modelCode}</span>
                        <Badge variant="outline">{p.generationMode}</Badge>
                        {!p.isPlatformDefault && <Badge variant="secondary">项目定制</Badge>}
                      </div>
                      <Badge variant={winPct >= 75 ? "default" : "secondary"}>胜率 {winPct}%</Badge>
                    </div>
                    <div className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground">
                      <span>方言：{DIALECT_FAMILY_LABELS[p.dialectFamily] ?? p.dialectFamily}</span>
                      <span>单价：{p.costUnitsPerSec}/s</span>
                      <span>样本：{p.firstPassCount}/{p.attemptCount}</span>
                      <span>降级：{p.fallbackModelCode ?? "—"}</span>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>

        {/* 路由计划与方言编译预览 + B 级 2.5D 微动合成 */}
        <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3">
          <div className="flex items-center gap-2 text-sm font-medium">
            <Wand2 className="size-4 text-primary" />
            方言编译预览与故障降级 / 2.5D 合成
          </div>
          {plans.length === 0 ? (
            <div className="rounded-lg border border-dashed border-border/40 bg-background/70 p-6 text-center text-sm text-muted-foreground">
              暂无镜头路由计划，请在上方输入 shotId 生成首条分级路由。
            </div>
          ) : (
            <div className="space-y-3">
              <div className="flex flex-wrap gap-2">
                {plans.slice(0, 8).map((plan) => {
                  const meta = SHOT_TIER_META[plan.shotTier] ?? SHOT_TIER_META.A_CORE;
                  const active = selectedPlan?.id === plan.id;
                  return (
                    <button
                      key={plan.id}
                      type="button"
                      onClick={() => setSelectedPlan(plan)}
                      className={
                        active
                          ? "inline-flex h-8 items-center gap-1.5 rounded-lg border border-primary bg-primary/10 px-2.5 text-xs font-medium text-primary transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                          : "inline-flex h-8 items-center gap-1.5 rounded-lg border border-border/30 bg-background/70 px-2.5 text-xs text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                      }
                    >
                      <Badge variant={meta.variant}>{meta.shortLabel}</Badge>
                      <span>#{plan.shotId}</span>
                      <span className="hidden sm:inline">{plan.selectedModelCode}</span>
                    </button>
                  );
                })}
              </div>

              {selectedPlan && (
                <div className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-3">
                  <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                    <div className="flex flex-wrap items-center gap-2">
                      <Badge variant={SHOT_TIER_META[selectedPlan.shotTier]?.variant ?? "secondary"}>
                        {SHOT_TIER_META[selectedPlan.shotTier]?.label ?? selectedPlan.shotTier}
                      </Badge>
                      <span className="font-medium">{selectedPlan.selectedModelCode}</span>
                      <Badge variant="outline">{selectedPlan.status}</Badge>
                    </div>
                    <span className="text-muted-foreground">
                      估算 {selectedPlan.estimatedComputeUnits} 单元 · 降级链 {selectedPlan.fallbackChain.join(" → ")}
                    </span>
                  </div>

                  <pre className="max-h-36 overflow-auto whitespace-pre-wrap rounded-md border border-border/20 bg-muted/40 p-2.5 text-xs leading-relaxed">
                    {selectedPlan.compiledDialectPrompt ?? "—"}
                  </pre>

                  <div className="grid gap-2 p-1 sm:grid-cols-[1fr_auto] sm:items-end">
                    <div className="flex min-w-0 flex-col gap-2">
                      <Label htmlFor="router-outcome">回填执行结果</Label>
                      <Select
                        items={OUTCOME_ITEMS}
                        value={outcomeCode}
                        onValueChange={(v) => setOutcomeCode((v ?? "FIRST_PASS_APPROVED") as RouteOutcomeCode)}
                      >
                        <SelectTrigger id="router-outcome" className="w-full">
                          <SelectValue placeholder="选择结果" />
                        </SelectTrigger>
                        <SelectContent>
                          <SelectGroup>
                            {OUTCOME_ITEMS.map((item) => (
                              <SelectItem key={item.value} value={item.value}>
                                {item.label}
                              </SelectItem>
                            ))}
                          </SelectGroup>
                        </SelectContent>
                      </Select>
                    </div>
                    <Button variant="secondary" onClick={handleReportOutcome} disabled={submitting}>
                      回填并更新胜率
                    </Button>
                  </div>

                  <div className="grid gap-2 border-t border-border/20 p-1 pt-3 sm:grid-cols-[1fr_1fr_auto] sm:items-end">
                    <div className="flex min-w-0 flex-col gap-2">
                      <Label htmlFor="router-still-media">静态图 mediaId</Label>
                      <Input
                        id="router-still-media"
                        placeholder="同项目托管图片 UUID"
                        value={stillMediaId}
                        onChange={(e) => setStillMediaId(e.target.value)}
                      />
                    </div>
                    <div className="flex min-w-0 flex-col gap-2">
                      <Label htmlFor="router-motion-preset">2.5D 运镜预设</Label>
                      <Select
                        items={MOTION_PRESET_ITEMS}
                        value={motionPreset}
                        onValueChange={(v) => setMotionPreset((v ?? "SLOW_PUSH_IN") as Motion25dPreset)}
                      >
                        <SelectTrigger id="router-motion-preset" className="w-full">
                          <SelectValue placeholder="选择运镜" />
                        </SelectTrigger>
                        <SelectContent>
                          <SelectGroup>
                            {MOTION_PRESET_ITEMS.map((item) => (
                              <SelectItem key={item.value} value={item.value}>
                                {item.label}
                              </SelectItem>
                            ))}
                          </SelectGroup>
                        </SelectContent>
                      </Select>
                    </div>
                    <Button variant="video" onClick={handleRender25d} disabled={submitting}>
                      合成 2.5D
                    </Button>
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
