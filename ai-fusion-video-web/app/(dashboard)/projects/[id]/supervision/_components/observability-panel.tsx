"use client";

import { useEffect, useState } from "react";
import {
  Activity,
  Copy,
  Plus,
  Sparkles,
  Trash2,
  Wallet,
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
import { Switch } from "@/components/ui/switch";
import { Textarea } from "@/components/ui/textarea";
import {
  supervisionApi,
  type AestheticContext,
  type AestheticMemoryRule,
  type PipelineFunnel,
} from "@/lib/api/supervision";
import { toastApiError } from "@/lib/api/toast-api-error";
import { formatDateTime } from "./supervision-badges";

interface Props {
  projectId: number;
  funnel: PipelineFunnel | null;
  aestheticRules: AestheticMemoryRule[];
  aestheticContext: AestheticContext | null;
  onRefresh: () => Promise<void>;
}

const RULE_TYPE_OPTIONS = [
  { value: "DIRECTIVE", label: "人类审美指令" },
  { value: "EXEMPLAR", label: "正向锁稿标杆" },
  { value: "DEFECT_AVOIDANCE", label: "高频缺陷规避" },
];

export function ObservabilityPanel({
  projectId,
  funnel,
  aestheticRules,
  aestheticContext,
  onRefresh,
}: Props) {
  const budget = funnel?.budget ?? null;
  const [maxUnits, setMaxUnits] = useState(String(budget?.maxComputeUnits ?? 1000));
  const [warnPct, setWarnPct] = useState(String(budget?.warningThresholdPct ?? 80));
  const [imageCost, setImageCost] = useState(String(budget?.imageUnitCost ?? 10));
  const [videoCost, setVideoCost] = useState(String(budget?.videoUnitCost ?? 50));
  const [hardStop, setHardStop] = useState(budget?.hardStopEnabled ?? true);
  const [savingBudget, setSavingBudget] = useState(false);

  useEffect(() => {
    if (!budget) {
      return;
    }
    setMaxUnits(String(budget.maxComputeUnits));
    setWarnPct(String(budget.warningThresholdPct));
    setImageCost(String(budget.imageUnitCost));
    setVideoCost(String(budget.videoUnitCost));
    setHardStop(budget.hardStopEnabled);
  }, [budget]);

  const [ruleType, setRuleType] = useState<"DIRECTIVE" | "EXEMPLAR" | "DEFECT_AVOIDANCE">("DIRECTIVE");
  const [ruleTitle, setRuleTitle] = useState("");
  const [ruleContent, setRuleContent] = useState("");
  const [creatingRule, setCreatingRule] = useState(false);

  const handleSaveBudget = async () => {
    try {
      setSavingBudget(true);
      await supervisionApi.updateBudget(projectId, {
        maxComputeUnits: Number(maxUnits),
        warningThresholdPct: Number(warnPct),
        imageUnitCost: Number(imageCost),
        videoUnitCost: Number(videoCost),
        hardStopEnabled: hardStop,
      });
      toast.success("算力预算护栏配置已更新");
      await onRefresh();
    } catch (error) {
      toastApiError(error, "更新预算配置失败");
    } finally {
      setSavingBudget(false);
    }
  };

  const handleAddRule = async () => {
    if (!ruleTitle.trim() || !ruleContent.trim()) {
      toast.error("请填写审美约束标题与正文");
      return;
    }
    try {
      setCreatingRule(true);
      await supervisionApi.createAestheticRule(projectId, {
        ruleType,
        title: ruleTitle.trim(),
        content: ruleContent.trim(),
      });
      toast.success("已沉淀至项目审美与连续性约束记忆库");
      setRuleTitle("");
      setRuleContent("");
      await onRefresh();
    } catch (error) {
      toastApiError(error, "保存审美约束失败");
    } finally {
      setCreatingRule(false);
    }
  };

  const handleDeleteRule = async (ruleId: number) => {
    try {
      await supervisionApi.deleteAestheticRule(projectId, ruleId);
      toast.success("已删除审美约束规则");
      await onRefresh();
    } catch (error) {
      toastApiError(error, "删除规则失败");
    }
  };

  const handleCopyPromptBlock = async () => {
    if (!aestheticContext?.promptConstraintBlock) {
      return;
    }
    try {
      await navigator.clipboard.writeText(aestheticContext.promptConstraintBlock);
      toast.success("已复制 Agent 连续性约束注入块");
    } catch {
      toast.error("复制失败，请手动选中复制");
    }
  };

  const usagePct = Math.min(100, budget?.usagePct ?? 0);

  return (
    <div className="space-y-6">
      {/* 工序漏斗与缺陷热点 */}
      <div className="grid gap-4 lg:grid-cols-2">
        <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
          <div className="flex items-center justify-between">
            <h3 className="text-base font-semibold flex items-center gap-2">
              <Activity className="size-4 text-primary" />
              工序进度漏斗与返修分布
            </h3>
            <Badge variant="outline">
              Gate 一次通过率：{funnel ? `${funnel.gateFirstPassRatePct}%` : "—"}
            </Badge>
          </div>
          <div className="grid grid-cols-2 sm:grid-cols-5 gap-2">
            {[
              { key: "scriptScenes", label: "剧本场次" },
              { key: "assets", label: "主资产" },
              { key: "assetItems", label: "子资产" },
              { key: "shots", label: "分镜镜头" },
              { key: "videosReady", label: "已出片" },
            ].map((stage) => (
              <div
                key={stage.key}
                className="rounded-lg border border-border/20 bg-background/70 p-3 text-center"
              >
                <div className="text-lg font-semibold">
                  {funnel?.stageTotals?.[stage.key] ?? 0}
                </div>
                <div className="text-xs text-muted-foreground">{stage.label}</div>
              </div>
            ))}
          </div>
          <div className="space-y-1.5">
            <div className="text-xs font-medium text-muted-foreground">连续返修轮次分布</div>
            <div className="flex flex-wrap gap-2">
              {Object.entries(funnel?.reworkDistribution ?? {}).map(([bucket, count]) => (
                <Badge key={bucket} variant={bucket === ">5" && count > 0 ? "destructive" : "outline"}>
                  {bucket} 轮：{count}
                </Badge>
              ))}
            </div>
          </div>
        </div>

        <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
          <h3 className="text-base font-semibold">高频缺陷标签排行</h3>
          {!funnel || funnel.topDefects.length === 0 ? (
            <p className="py-6 text-center text-xs text-muted-foreground">
              暂无缺陷热点统计。执行预检或局部打回后将自动聚合高频缺陷。
            </p>
          ) : (
            <div className="space-y-2">
              {funnel.topDefects.slice(0, 6).map((item) => (
                <div
                  key={item.tag}
                  className="flex items-center justify-between rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs"
                >
                  <span className="font-medium">
                    {item.label} <span className="text-muted-foreground font-mono">({item.tag})</span>
                  </span>
                  <Badge variant="destructive">{item.count} 次</Badge>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>

      {/* 算力预算护栏 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="text-base font-semibold flex items-center gap-2">
            <Wallet className="size-4 text-primary" />
            算力预算护栏（Budget Gate）
          </h3>
          <div className="flex items-center gap-2">
            {budget?.budgetExceeded && <Badge variant="destructive">已触达预算硬上限</Badge>}
            {!budget?.budgetExceeded && budget?.warningTriggered && (
              <Badge variant="secondary">已触发预警线</Badge>
            )}
            <span className="text-xs text-muted-foreground">
              生图 {budget?.imageRuns ?? 0} 次 · 视频 {budget?.videoRuns ?? 0} 次
            </span>
          </div>
        </div>

        <div className="space-y-1.5">
          <div className="flex justify-between text-xs">
            <span>
              已消耗 <strong>{budget?.consumedUnits ?? 0}</strong> / {budget?.maxComputeUnits ?? 1000} 单元
            </span>
            <span>剩余 {budget?.remainingUnits ?? 0} 单元（{budget?.usagePct ?? 0}%）</span>
          </div>
          <div className="h-2.5 w-full overflow-hidden rounded-full bg-muted">
            <div
              className={
                budget?.budgetExceeded
                  ? "h-full bg-destructive transition-transform"
                  : budget?.warningTriggered
                    ? "h-full bg-amber-500 transition-transform"
                    : "h-full bg-primary transition-transform"
              }
              style={{ width: `${usagePct}%` }}
            />
          </div>
        </div>

        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-5 p-1">
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="budget-max">预算硬上限（单元）</Label>
            <Input
              id="budget-max"
              type="number"
              value={maxUnits}
              onChange={(event) => setMaxUnits(event.target.value)}
            />
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="budget-warn">预警阈值（%）</Label>
            <Input
              id="budget-warn"
              type="number"
              value={warnPct}
              onChange={(event) => setWarnPct(event.target.value)}
            />
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="budget-img-cost">生图单价</Label>
            <Input
              id="budget-img-cost"
              type="number"
              value={imageCost}
              onChange={(event) => setImageCost(event.target.value)}
            />
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="budget-vid-cost">视频单价</Label>
            <Input
              id="budget-vid-cost"
              type="number"
              value={videoCost}
              onChange={(event) => setVideoCost(event.target.value)}
            />
          </div>
          <div className="flex flex-col justify-between gap-2 min-w-0">
            <Label htmlFor="budget-hard-stop">超上限自动拦截</Label>
            <div className="flex items-center justify-between gap-2 h-9">
              <Switch
                id="budget-hard-stop"
                checked={hardStop}
                onCheckedChange={(checked) => setHardStop(Boolean(checked))}
              />
              <Button onClick={handleSaveBudget} disabled={savingBudget}>
                {savingBudget ? "保存中..." : "保存护栏"}
              </Button>
            </div>
          </div>
        </div>

        {budget && budget.recentLedger.length > 0 && (
          <div className="space-y-1.5 pt-2 border-t border-border/20">
            <div className="text-xs font-medium text-muted-foreground">最近算力账本流水</div>
            <div className="space-y-1">
              {budget.recentLedger.slice(0, 6).map((row) => (
                <div
                  key={row.id}
                  className="flex items-center justify-between text-xs rounded-lg border border-border/20 bg-background/70 px-3 py-1.5"
                >
                  <span>
                    {row.operationType} · {row.note || "算力变更"}（目标数 {row.targetCount}）
                  </span>
                  <span className="font-mono">
                    {row.operationType === "BUDGET_TOPUP" ? `+${row.unitsDelta}` : `-${row.unitsDelta}`} 单元 ·{" "}
                    {formatDateTime(row.createTime)}
                  </span>
                </div>
              ))}
            </div>
          </div>
        )}
      </div>

      {/* 人类审美与连续性约束回流库 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="text-base font-semibold flex items-center gap-2">
            <Sparkles className="size-4 text-primary" />
            项目审美与连续性约束记忆库（{aestheticRules.length} 条）
          </h3>
          {aestheticContext?.promptConstraintBlock && (
            <Button variant="outline" size="sm" onClick={handleCopyPromptBlock}>
              <Copy className="size-3.5" />
              复制 Agent 注入上下文
            </Button>
          )}
        </div>

        {aestheticContext?.promptConstraintBlock && (
          <pre className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs whitespace-pre-wrap font-mono overflow-x-auto">
            {aestheticContext.promptConstraintBlock}
          </pre>
        )}

        <div className="rounded-lg border border-border/20 bg-background/70 p-4 space-y-3">
          <div className="text-xs font-medium">新增审美 / 连续性约束</div>
          <div className="grid gap-3 md:grid-cols-3 p-1">
            <div className="flex flex-col gap-2 min-w-0">
              <Label>规则类型</Label>
              <Select
                value={ruleType}
                items={RULE_TYPE_OPTIONS}
                onValueChange={(value) => {
                  if (value === "DIRECTIVE" || value === "EXEMPLAR" || value === "DEFECT_AVOIDANCE") {
                    setRuleType(value);
                  }
                }}
              >
                <SelectTrigger className="w-full">
                  <SelectValue placeholder="选择类型" />
                </SelectTrigger>
                <SelectContent>
                  <SelectGroup>
                    {RULE_TYPE_OPTIONS.map((option) => (
                      <SelectItem key={option.value} value={option.value}>
                        {option.label}
                      </SelectItem>
                    ))}
                  </SelectGroup>
                </SelectContent>
              </Select>
            </div>
            <div className="flex flex-col gap-2 md:col-span-2 min-w-0">
              <Label htmlFor="aesthetic-title">约束标题</Label>
              <Input
                id="aesthetic-title"
                value={ruleTitle}
                onChange={(event) => setRuleTitle(event.target.value)}
                placeholder="例如：夜景雨滴高光统一偏冷蓝青色调"
              />
            </div>
          </div>
          <div className="flex flex-col gap-2 p-1">
            <Label htmlFor="aesthetic-content">约束内容</Label>
            <Textarea
              id="aesthetic-content"
              rows={2}
              value={ruleContent}
              onChange={(event) => setRuleContent(event.target.value)}
              placeholder="明确描述需在后续分集和返修轮次自动注入的视觉/角色/镜头连续性要求"
            />
          </div>
          <div className="flex justify-end">
            <Button onClick={handleAddRule} disabled={creatingRule}>
              <Plus className="size-4" />
              {creatingRule ? "保存中..." : "添加审美约束"}
            </Button>
          </div>
        </div>

        <div className="space-y-2">
          {aestheticRules.map((rule) => (
            <div
              key={rule.id}
              className="rounded-lg border border-border/20 bg-background/70 p-3 flex items-start justify-between gap-3 text-xs"
            >
              <div className="space-y-1 min-w-0">
                <div className="flex flex-wrap items-center gap-2">
                  <Badge variant={rule.ruleType === "DEFECT_AVOIDANCE" ? "destructive" : "outline"}>
                    {rule.ruleType}
                  </Badge>
                  <span className="font-medium text-sm">{rule.title}</span>
                  <span className="text-muted-foreground">命中 {rule.hitCount} 次 · 来源 {rule.source}</span>
                </div>
                <p className="text-muted-foreground">{rule.content}</p>
              </div>
              <Button
                variant="destructive-ghost"
                size="icon-sm"
                aria-label={`删除规则 ${rule.title}`}
                onClick={() => handleDeleteRule(rule.id)}
              >
                <Trash2 className="size-4" />
              </Button>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
