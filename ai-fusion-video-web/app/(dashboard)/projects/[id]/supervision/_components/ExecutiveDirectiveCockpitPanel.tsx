"use client";

import { useCallback, useEffect, useState } from "react";
import { Check, Loader2, RefreshCw, Sparkles, Terminal, Zap } from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { DecisionView } from "@/lib/api/supervision";
import {
  supervisionPhase4bApi,
  type BriefOptionCode,
  type DirectiveView,
  type ExecutiveBriefView,
} from "@/lib/api/supervision-phase4b";
import { toastApiError } from "@/lib/api/toast-api-error";
import { formatDurationDeltaMs } from "@/lib/supervision-phase4b-helpers";

interface Props {
  projectId: number;
  decisions?: DecisionView[];
  onRefreshParent?: () => Promise<void> | void;
}

export function ExecutiveDirectiveCockpitPanel({ projectId, decisions = [], onRefreshParent }: Props) {
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [briefs, setBriefs] = useState<ExecutiveBriefView[]>([]);
  const [directives, setDirectives] = useState<DirectiveView[]>([]);
  const [decisionIdInput, setDecisionIdInput] = useState("");
  const [activeBrief, setActiveBrief] = useState<ExecutiveBriefView | null>(null);
  const [directiveText, setDirectiveText] = useState("第1集时长上限3.5秒；追加负向词:extra fingers, blur");
  const [directiveCode, setDirectiveCode] = useState("");
  const [confirmBreakLocks, setConfirmBreakLocks] = useState(false);
  const [propagateDirty, setPropagateDirty] = useState(false);
  const [latestDryRun, setLatestDryRun] = useState<DirectiveView | null>(null);

  const loadAll = useCallback(async () => {
    try {
      setLoading(true);
      const [briefList, directiveList] = await Promise.all([
        supervisionPhase4bApi.listBriefs(projectId),
        supervisionPhase4bApi.listDirectives(projectId),
      ]);
      setBriefs(briefList);
      setDirectives(directiveList);
      setActiveBrief((prev) => {
        if (!prev) {
          return briefList[0] ?? null;
        }
        return briefList.find((item) => item.id === prev.id) ?? briefList[0] ?? null;
      });
    } catch (error) {
      toastApiError(error, "加载拍板简报与导演手令失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const pendingDecisions = decisions.filter((item) => item.status === "PENDING");

  const handleGenerateBrief = async (targetDecisionId?: number) => {
    const id = targetDecisionId ?? Number(decisionIdInput);
    if (!Number.isInteger(id) || id <= 0) {
      toast.error("请输入有效的决策事项编号 decisionId");
      return;
    }
    try {
      setSubmitting(true);
      const brief = await supervisionPhase4bApi.generateOrGetBrief(projectId, id, true);
      setActiveBrief(brief);
      toast.success(`已生成决策 #${id} 十秒拍板简报`);
      await loadAll();
    } catch (error) {
      toastApiError(error, "生成拍板简报失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleChooseOption = async (optionCode: BriefOptionCode) => {
    if (!activeBrief) {
      return;
    }
    try {
      setSubmitting(true);
      const res = await supervisionPhase4bApi.chooseBriefOption(projectId, activeBrief.decisionId, {
        selectedOptionCode: optionCode,
        note: `总导演在简报舱拍板选定 ${optionCode}`,
      });
      setActiveBrief(res.brief);
      toast.success(`已拍板选定 ${optionCode}${res.createdPrescriptionId ? `（生成处方 #${res.createdPrescriptionId}）` : ""}`);
      await loadAll();
      if (onRefreshParent) {
        await onRefreshParent();
      }
    } catch (error) {
      toastApiError(error, "执行拍板方案失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleDryRun = async () => {
    if (!directiveText.trim()) {
      toast.error("请输入导演手令内容");
      return;
    }
    try {
      setSubmitting(true);
      const res = await supervisionPhase4bApi.dryRunDirective(projectId, {
        directiveCode: directiveCode.trim() || undefined,
        rawDirectiveText: directiveText.trim(),
      });
      setLatestDryRun(res);
      setDirectiveCode(res.directiveCode);
      setConfirmBreakLocks(false);
      toast.success(`Dry-Run 完成：命中 ${res.matchedTargets.length} 个镜头，撞锁 ${res.lockedTargetBreakCount} 个`);
      await loadAll();
    } catch (error) {
      toastApiError(error, "导演手令 Dry-Run 编译失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleExecuteDirective = async (code: string) => {
    try {
      setSubmitting(true);
      if (latestDryRun && !latestDryRun.id && latestDryRun.directiveCode === code) {
        await supervisionPhase4bApi.saveDirective(projectId, { directiveCode: code, rawDirectiveText: latestDryRun.rawDirectiveText }, latestDryRun.previewDigest);
      }
      const res = await supervisionPhase4bApi.executeDirective(projectId, {
        directiveCode: code,
        confirmBreakLocks,
        propagateDirty,
        executionNote: "总导演手令控制台原子批量执行",
      });
      setLatestDryRun(res);
      toast.success(`手令 ${res.directiveCode} 已批量执行`);
      await loadAll();
      if (onRefreshParent) {
        await onRefreshParent();
      }
    } catch (error) {
      toastApiError(error, "执行导演手令失败");
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="space-y-6">
      <section className="rounded-xl border border-border/30 bg-card/50 p-5 backdrop-blur-sm">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-1">
            <h2 className="flex items-center gap-2 text-lg font-semibold">
              <Sparkles className="size-5 text-primary" />
              十秒拍板简报舱
            </h2>
            <p className="text-xs text-muted-foreground">
              聚合返修历史、死胡同避坑记忆、预算余量与模型真实胜率，输出三选一量化权衡卡。
            </p>
          </div>
          <Button variant="outline" onClick={loadAll} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新
          </Button>
        </div>

        <div className="mt-4 flex flex-wrap items-end gap-3 p-1">
          <div className="flex min-w-[200px] flex-col gap-2">
            <Label htmlFor="brief-decision-id">决策事项 ID</Label>
            <Input
              id="brief-decision-id"
              value={decisionIdInput}
              onChange={(e) => setDecisionIdInput(e.target.value)}
              placeholder="输入 decisionId"
            />
          </div>
          <Button onClick={() => handleGenerateBrief()} disabled={submitting}>
            {submitting && <Loader2 className="size-4 animate-spin" />}
            生成拍板简报
          </Button>
          {pendingDecisions.slice(0, 3).map((d) => (
            <Button key={d.id} variant="secondary" onClick={() => handleGenerateBrief(d.id)} disabled={submitting}>
              #{d.id} {d.title.slice(0, 12)}
            </Button>
          ))}
        </div>

        {activeBrief ? (
          <div className="mt-4 space-y-4">
            <div className="rounded-lg border border-border/20 bg-background/70 p-4">
              <div className="flex flex-wrap items-center gap-2">
                <Badge variant="outline">{activeBrief.targetKey}</Badge>
                <Badge variant="secondary">决策 #{activeBrief.decisionId}</Badge>
                {activeBrief.selectedOptionCode && (
                  <Badge>已裁定：{activeBrief.selectedOptionCode}</Badge>
                )}
              </div>
              <h3 className="mt-2 text-base font-semibold">{activeBrief.headlineConflict}</h3>
              <p className="mt-1 text-xs text-muted-foreground">{activeBrief.attemptsRootCause}</p>
            </div>

            <div className="grid gap-3 md:grid-cols-3">
              {activeBrief.optionCards.map((card) => {
                const isSelected = activeBrief.selectedOptionCode === card.optionCode;
                return (
                  <div
                    key={card.optionCode}
                    className={
                      card.recommended || isSelected
                        ? "flex flex-col justify-between gap-3 rounded-xl border border-primary/50 bg-background/70 p-4"
                        : "flex flex-col justify-between gap-3 rounded-xl border border-border/30 bg-background/70 p-4"
                    }
                  >
                    <div className="space-y-2">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="text-sm font-semibold">{card.title}</span>
                        {card.recommended && <Badge variant="secondary">推荐</Badge>}
                        {isSelected && (
                          <Badge>
                            <Check className="size-3" />
                            已选
                          </Badge>
                        )}
                      </div>
                      <p className="text-xs text-muted-foreground">{card.summary}</p>
                      <div className="flex flex-wrap gap-2 text-xs">
                        <Badge variant="outline">预估积分 {card.estimatedCreditsCost}</Badge>
                        {card.historicalWinRatePct != null && (
                          <Badge variant="outline">历史胜率 {card.historicalWinRatePct}%</Badge>
                        )}
                        <Badge variant="outline">风险 {card.riskLevel}</Badge>
                      </div>
                    </div>
                    <Button
                      variant={card.recommended ? "default" : "outline"}
                      disabled={submitting || activeBrief.selectedOptionCode != null}
                      onClick={() => handleChooseOption(card.optionCode)}
                    >
                      选定此方案
                    </Button>
                  </div>
                );
              })}
            </div>
          </div>
        ) : (
          <div className="mt-4 rounded-lg border border-border/20 bg-background/70 p-4 text-sm text-muted-foreground">
            选择一条待决事项或输入 decisionId 生成十秒拍板简报。
          </div>
        )}

        {briefs.length > 1 && (
          <div className="mt-4 flex flex-wrap gap-2">
            {briefs.slice(0, 6).map((b) => (
              <Button
                key={b.id}
                variant={activeBrief?.id === b.id ? "secondary" : "ghost"}
                onClick={() => setActiveBrief(b)}
              >
                决策 #{b.decisionId}
              </Button>
            ))}
          </div>
        )}
      </section>

      <section className="rounded-xl border border-border/30 bg-card/50 p-5 backdrop-blur-sm">
        <div className="space-y-1">
          <h2 className="flex items-center gap-2 text-lg font-semibold">
            <Terminal className="size-5 text-primary" />
            全局导演手令编译与沙盒执行
          </h2>
          <p className="text-xs text-muted-foreground">
            支持按集/分级/场次/情绪/角色筛选并批量调整时长、负向词、BGM 闪避 dB 与 LUT/动效预设。
          </p>
        </div>

        <div className="mt-4 flex flex-col gap-3 p-1">
          <div className="flex flex-col gap-2">
            <Label htmlFor="dir-text">受控中文手令</Label>
            <Textarea
              id="dir-text"
              rows={2}
              value={directiveText}
              onChange={(e) => setDirectiveText(e.target.value)}
              placeholder="示例：第1-2集S级时长上限3.5秒；追加负向词:extra fingers；BGM闪避-6dB"
            />
          </div>
          <div className="flex flex-wrap items-center gap-4">
            <label className="flex items-center gap-2 text-xs">
              <Checkbox checked={confirmBreakLocks} onCheckedChange={(v) => setConfirmBreakLocks(Boolean(v))} />
              确认批量破锁（撞锁时必选）
            </label>
            <label className="flex items-center gap-2 text-xs">
              <Checkbox checked={propagateDirty} onCheckedChange={(v) => setPropagateDirty(Boolean(v))} />
              按血缘级联标脏下游
            </label>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" onClick={handleDryRun} disabled={submitting}>
              零副作用 Dry-Run 预览
            </Button>
            {latestDryRun && latestDryRun.status === "DRY_RUN_READY" && (
              <Button onClick={() => handleExecuteDirective(latestDryRun.directiveCode)} disabled={submitting}>
                <Zap className="size-4" />
                单事务执行 {latestDryRun.directiveCode}
              </Button>
            )}
          </div>
        </div>

        {latestDryRun && (
          <div className="mt-4 rounded-lg border border-border/20 bg-background/70 p-4">
            <div className="flex flex-wrap items-center gap-2 text-sm font-medium">
              <span>{latestDryRun.directiveCode}</span>
              <Badge variant={latestDryRun.status === "EXECUTED" ? "default" : "secondary"}>
                {latestDryRun.status}
              </Badge>
              <Badge variant="outline">命中 {latestDryRun.matchedTargets.length} 镜</Badge>
              <Badge variant={latestDryRun.lockedTargetBreakCount > 0 ? "destructive" : "outline"}>
                撞锁 {latestDryRun.lockedTargetBreakCount}
              </Badge>
              <Badge variant="outline">预估积分 {latestDryRun.estimatedCreditsCost}</Badge>
              <Badge variant="outline">时长变化 {formatDurationDeltaMs(latestDryRun.estimatedDurationDeltaMs)}</Badge>
            </div>
            {latestDryRun.batchOverrideGrantId && (
              <div className="mt-2 font-mono text-xs text-muted-foreground">
                覆写授权编号 {latestDryRun.batchOverrideGrantId}
              </div>
            )}
          </div>
        )}

        <div className="mt-4 space-y-2">
          {directives.slice(0, 6).map((d) => (
            <div
              key={d.id}
              className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs"
            >
              <div className="min-w-0 space-y-0.5">
                <div className="font-medium">
                  {d.directiveCode} · {d.rawDirectiveText}
                </div>
                <div className="text-muted-foreground">
                  命中 {d.matchedTargets.length} 镜 · 撞锁 {d.lockedTargetBreakCount} · {formatDurationDeltaMs(d.estimatedDurationDeltaMs)}
                </div>
              </div>
              <Badge variant={d.status === "EXECUTED" ? "default" : "outline"}>{d.status}</Badge>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}
