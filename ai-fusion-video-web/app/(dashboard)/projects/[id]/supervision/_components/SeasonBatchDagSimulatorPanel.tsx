"use client";

import { useCallback, useEffect, useState } from "react";
import { AlertTriangle, GitFork, Loader2, Play, RefreshCw, ShieldCheck } from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  supervisionPhase3bApi,
  type DryRunReportView,
  type SeasonBatchView,
} from "@/lib/api/supervision-phase3b";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  DAG_NODE_STATUS_META,
  DAG_STAGE_LABELS,
  parseEpisodeNumbersInput,
  summarizeDagNodeMatrix,
} from "@/lib/supervision-phase3b-helpers";

interface Props {
  projectId: number;
}

export function SeasonBatchDagSimulatorPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(true);
  const [dryRuns, setDryRuns] = useState<DryRunReportView[]>([]);
  const [batches, setBatches] = useState<SeasonBatchView[]>([]);
  const [selectedBatchId, setSelectedBatchId] = useState<number | null>(null);

  const [episodesInput, setEpisodesInput] = useState("1-3");
  const [batchCodeInput, setBatchCodeInput] = useState("S1-BATCH-01");
  const [maxParallelInput, setMaxParallelInput] = useState("3");
  const [dirtyAssetIdInput, setDirtyAssetIdInput] = useState("");
  const [submitting, setSubmitting] = useState(false);

  const loadData = useCallback(async () => {
    try {
      setLoading(true);
      const [dryRunList, batchList] = await Promise.all([
        supervisionPhase3bApi.listDryRuns(projectId, 5),
        supervisionPhase3bApi.listBatches(projectId),
      ]);
      setDryRuns(dryRunList);
      setBatches(batchList);
      setSelectedBatchId((prev) => {
        if (prev && batchList.some((b) => b.id === prev)) {
          return prev;
        }
        return batchList[0]?.id ?? null;
      });
    } catch (error) {
      toastApiError(error, "加载整季并行 DAG 与试算沙盒数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const activeBatch = batches.find((b) => b.id === selectedBatchId) ?? batches[0] ?? null;
  const latestDryRun = dryRuns[0] ?? null;
  const matrix = activeBatch ? summarizeDagNodeMatrix(activeBatch.nodes) : null;

  const handleDryRun = async () => {
    const eps = parseEpisodeNumbersInput(episodesInput);
    if (eps.length === 0) {
      toast.error("请输入有效的分集范围，例如 1-5 或 1,2,3");
      return;
    }
    try {
      setSubmitting(true);
      await supervisionPhase3bApi.simulateDryRun(projectId, { episodeNumbers: eps });
      toast.success("零算力试算沙盒推演完成");
      await loadData();
    } catch (error) {
      toastApiError(error, "执行试算沙盒失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleCreateBatch = async () => {
    const eps = parseEpisodeNumbersInput(episodesInput);
    if (eps.length === 0 || !batchCodeInput.trim()) {
      toast.error("请填写批次编码与有效集数范围");
      return;
    }
    try {
      setSubmitting(true);
      const created = await supervisionPhase3bApi.createAndStartBatch(projectId, {
        batchCode: batchCodeInput.trim(),
        episodeNumbers: eps,
        maxParallelEpisodes: Math.max(1, Number(maxParallelInput) || 3),
      });
      setSelectedBatchId(created.id);
      toast.success(`已创建整季并行批次 ${created.batchCode}`);
      await loadData();
    } catch (error) {
      toastApiError(error, "创建整季并行批次失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleTripCircuit = async () => {
    if (!activeBatch) {
      toast.error("请先选择一个整季批次");
      return;
    }
    const assetId = Number(dirtyAssetIdInput);
    if (!Number.isInteger(assetId) || assetId <= 0) {
      toast.error("请输入有效的共享脏资产 ID");
      return;
    }
    try {
      setSubmitting(true);
      const ev = await supervisionPhase3bApi.tripCircuitBreaker(projectId, activeBatch.id, {
        sourceEpisodeNumber: activeBatch.episodeNumbers[0] ?? 1,
        dirtyTargetKind: "asset",
        dirtyTargetId: assetId,
        reason: "工作台手动触发跨集血缘熔断保护",
      });
      toast.warning(`已冻结 ${ev.frozenNodeIds.length} 个跨集节点，避免浪费 ${ev.preventedWasteUnits} 单元`);
      await loadData();
    } catch (error) {
      toastApiError(error, "触发跨集熔断失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleRecoverCircuit = async (eventId: number) => {
    if (!activeBatch) {
      return;
    }
    try {
      setSubmitting(true);
      await supervisionPhase3bApi.recoverCircuitBreaker(projectId, activeBatch.id, {
        circuitEventId: eventId,
        reason: "上游资产恢复清洁后一键解冻",
      });
      toast.success("跨集熔断节点已按依赖拓扑精准解冻");
      await loadData();
    } catch (error) {
      toastApiError(error, "解冻跨集熔断失败");
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="space-y-1">
          <h2 className="text-lg font-semibold">整季多集并行 DAG 与跨集熔断沙盒台</h2>
          <p className="text-xs text-muted-foreground">
            开工前零算力试算推演、跨集依赖并行 DAG 矩阵及脏资产毫秒级实时熔断与解冻恢复。
          </p>
        </div>
        <Button variant="outline" onClick={loadData} disabled={loading}>
          <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
          刷新
        </Button>
      </div>

      {/* 试算与建批控制栏 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <div className="grid gap-3 p-1 md:grid-cols-[1fr_1fr_120px_auto_auto] md:items-end">
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="season-episodes">分集范围</Label>
            <Input
              id="season-episodes"
              placeholder="如 1-5 或 1,2,3"
              value={episodesInput}
              onChange={(e) => setEpisodesInput(e.target.value)}
            />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="season-batch-code">批次编码</Label>
            <Input
              id="season-batch-code"
              value={batchCodeInput}
              onChange={(e) => setBatchCodeInput(e.target.value)}
            />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="season-max-parallel">并行上限</Label>
            <Input
              id="season-max-parallel"
              type="number"
              min={1}
              max={10}
              value={maxParallelInput}
              onChange={(e) => setMaxParallelInput(e.target.value)}
            />
          </div>
          <Button variant="secondary" onClick={handleDryRun} disabled={submitting}>
            零算力试算
          </Button>
          <Button onClick={handleCreateBatch} disabled={submitting}>
            {submitting ? <Loader2 className="size-4 animate-spin" /> : <Play className="size-4" />}
            启动并行批次
          </Button>
        </div>
      </div>

      {/* 最新 Dry-Run 试算结果卡 */}
      {latestDryRun && (
        <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2 text-sm font-medium">
              <GitFork className="size-4 text-primary" />
              最新零算力试算报告（{latestDryRun.totalEpisodes} 集 · {latestDryRun.totalShots} 镜）
            </div>
            <Badge variant={latestDryRun.budgetSufficient ? "default" : "destructive"}>
              {latestDryRun.budgetSufficient ? "预算充足" : "预算缺口告警"}
            </Badge>
          </div>
          <div className="grid gap-3 sm:grid-cols-4 text-xs">
            <div className="rounded-lg border border-border/20 bg-background/70 p-3">
              <div className="text-muted-foreground">S / A / B 镜头分布</div>
              <div className="mt-1 text-base font-semibold">
                {latestDryRun.sTierShots} / {latestDryRun.aTierShots} / {latestDryRun.bTierShots}
              </div>
            </div>
            <div className="rounded-lg border border-border/20 bg-background/70 p-3">
              <div className="text-muted-foreground">预估消耗区间</div>
              <div className="mt-1 text-base font-semibold">
                {latestDryRun.estimatedUnitsMin} ~ {latestDryRun.estimatedUnitsMax}
              </div>
            </div>
            <div className="rounded-lg border border-border/20 bg-background/70 p-3">
              <div className="text-muted-foreground">期望算力 / 可用余额</div>
              <div className="mt-1 text-base font-semibold">
                {latestDryRun.estimatedUnitsExpected} / {latestDryRun.availableBudgetUnits}
              </div>
            </div>
            <div className="rounded-lg border border-border/20 bg-background/70 p-3">
              <div className="text-muted-foreground">人类必审停靠点</div>
              <div className="mt-1 text-base font-semibold">{latestDryRun.humanStopPoints.length} 个</div>
            </div>
          </div>
          {latestDryRun.readinessWarnings.length > 0 && (
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs text-muted-foreground space-y-1">
              {latestDryRun.readinessWarnings.map((warning, idx) => (
                <div key={idx}>• {warning}</div>
              ))}
            </div>
          )}
        </div>
      )}

      {/* 跨集 DAG 并行矩阵与熔断控制台 */}
      {activeBatch && matrix && (
        <div className="grid gap-4 lg:grid-cols-[2fr_1fr]">
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 text-sm font-medium">
                <span>批次 {activeBatch.batchCode}</span>
                <Badge variant={activeBatch.status === "CIRCUIT_BROKEN" ? "destructive" : "default"}>
                  {activeBatch.status}
                </Badge>
              </div>
              <div className="text-xs text-muted-foreground">
                就绪 {matrix.readyCount} · 运行 {matrix.runningCount} · 熔断 {matrix.frozenCount} · 完成 {matrix.succeededCount}
              </div>
            </div>
            <div className="space-y-2">
              {matrix.episodeNumbers.map((epNum) => {
                const epNodes = matrix.byEpisode.get(epNum) ?? [];
                return (
                  <div
                    key={epNum}
                    className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-2"
                  >
                    <div className="text-xs font-medium">
                      {epNum === 0 ? "全季根节点" : `第 ${epNum} 集`}
                    </div>
                    <div className="flex flex-wrap gap-2">
                      {epNodes.map((node) => {
                        const meta = DAG_NODE_STATUS_META[node.status] ?? {
                          label: node.status,
                          variant: "outline" as const,
                        };
                        return (
                          <div
                            key={node.id}
                            className="inline-flex items-center gap-1.5 rounded-md border border-border/20 bg-muted/40 px-2 py-1 text-xs"
                          >
                            <span>{DAG_STAGE_LABELS[node.stageCode] ?? node.stageCode}</span>
                            <Badge variant={meta.variant}>{meta.label}</Badge>
                          </div>
                        );
                      })}
                    </div>
                  </div>
                );
              })}
            </div>
          </div>

          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3">
            <div className="flex items-center gap-2 text-sm font-medium">
              <AlertTriangle className="size-4 text-destructive" />
              跨集血缘熔断台账
            </div>
            <div className="flex flex-col gap-2 p-1">
              <Label htmlFor="circuit-asset-id">共享脏资产 ID</Label>
              <div className="flex gap-2">
                <Input
                  id="circuit-asset-id"
                  placeholder="资产 ID"
                  value={dirtyAssetIdInput}
                  onChange={(e) => setDirtyAssetIdInput(e.target.value)}
                />
                <Button variant="destructive" onClick={handleTripCircuit} disabled={submitting}>
                  熔断
                </Button>
              </div>
            </div>
            <div className="space-y-2">
              {activeBatch.circuitEvents.map((ev) => (
                <div
                  key={ev.id}
                  className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-2 text-xs"
                >
                  <div className="flex items-center justify-between gap-2">
                    <Badge variant={ev.status === "TRIPPED" ? "destructive" : "default"}>
                      {ev.status === "TRIPPED" ? "熔断中" : "已解冻"}
                    </Badge>
                    <span className="text-muted-foreground">省 {ev.preventedWasteUnits} 单元</span>
                  </div>
                  <div className="text-muted-foreground">
                    源：第 {ev.sourceEpisodeNumber} 集 · {ev.dirtyTargetKind} #{ev.dirtyTargetId} · 冻结 {ev.frozenNodeIds.length} 节点
                  </div>
                  {ev.status === "TRIPPED" && (
                    <Button
                      variant="outline"
                      size="sm"
                      className="w-full"
                      onClick={() => handleRecoverCircuit(ev.id)}
                      disabled={submitting}
                    >
                      <ShieldCheck className="size-4" />
                      解冻恢复
                    </Button>
                  )}
                </div>
              ))}
              {activeBatch.circuitEvents.length === 0 && (
                <div className="text-xs text-muted-foreground">当前批次无跨集熔断记录。</div>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
