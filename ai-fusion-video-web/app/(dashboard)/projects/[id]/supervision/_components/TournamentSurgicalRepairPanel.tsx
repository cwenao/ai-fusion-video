"use client";

import { useCallback, useEffect, useState } from "react";
import { Loader2, RefreshCw, Sparkles, Trophy } from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  supervisionPhase2bApi,
  type BudgetPoolStatus,
  type RepairPrescriptionView,
  type TournamentSessionView,
} from "@/lib/api/supervision-phase2b";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  buildResolveTournamentPayload,
  computeDualPoolProgress,
} from "@/lib/supervision-phase2b-helpers";
import { Phase2bSurgicalRepairSection } from "./Phase2bSurgicalRepairSection";
import { formatTargetLabel } from "./supervision-badges";

interface Props {
  projectId: number;
}

const TRAIT_DIMENSIONS = [
  { value: "sceneLighting", label: "光影色调" },
  { value: "cameraMotion", label: "运镜节奏" },
  { value: "costumeAppearance", label: "服饰质感" },
  { value: "compositionFraming", label: "构图景别" },
];

export function TournamentSurgicalRepairPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(true);
  const [pools, setPools] = useState<BudgetPoolStatus | null>(null);
  const [sessions, setSessions] = useState<TournamentSessionView[]>([]);
  const [prescriptions, setPrescriptions] = useState<RepairPrescriptionView[]>([]);

  const [selectedWinnerBySession, setSelectedWinnerBySession] = useState<Record<number, number>>({});
  const [absorbedTraitsBySession, setAbsorbedTraitsBySession] = useState<
    Record<number, { candidateId: number; dimension: string }[]>
  >({});
  const [directorNoteBySession, setDirectorNoteBySession] = useState<Record<number, string>>({});
  const [resolvingSessionId, setResolvingSessionId] = useState<number | null>(null);

  const loadData = useCallback(async () => {
    try {
      setLoading(true);
      const [poolData, sessionList, prescriptionList] = await Promise.all([
        supervisionPhase2bApi.getBudgetPools(projectId),
        supervisionPhase2bApi.listTournaments(projectId),
        supervisionPhase2bApi.listRepairPrescriptions(projectId),
      ]);
      setPools(poolData);
      setSessions(sessionList);
      setPrescriptions(prescriptionList);
    } catch (error) {
      toastApiError(error, "加载多变体赛马与微创返修数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const toggleAbsorbTrait = (sessionId: number, candidateId: number, dimension: string) => {
    setAbsorbedTraitsBySession((prev) => {
      const list = prev[sessionId] ?? [];
      const exists = list.some(
        (item) => item.candidateId === candidateId && item.dimension === dimension,
      );
      const next = exists
        ? list.filter((item) => !(item.candidateId === candidateId && item.dimension === dimension))
        : [...list, { candidateId, dimension }];
      return { ...prev, [sessionId]: next };
    });
  };

  const handleResolveSession = async (session: TournamentSessionView) => {
    const winnerId = selectedWinnerBySession[session.id];
    if (!winnerId) {
      toast.error("请先在候选宫格中选定胜出分支");
      return;
    }
    const payload = buildResolveTournamentPayload(
      winnerId,
      absorbedTraitsBySession[session.id] ?? [],
      directorNoteBySession[session.id],
    );
    try {
      setResolvingSessionId(session.id);
      await supervisionPhase2bApi.resolveTournament(projectId, session.id, payload);
      toast.success("赛马裁定已拍板并沉淀至审美标杆库");
      await loadData();
    } catch (error) {
      toastApiError(error, "赛马裁定失败");
    } finally {
      setResolvingSessionId(null);
    }
  };

  const poolProgress = pools
    ? computeDualPoolProgress(
        pools.explorationConsumed,
        pools.explorationQuota,
        pools.productionConsumed,
        pools.productionQuota,
      )
    : null;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="space-y-1">
          <h2 className="text-lg font-semibold">多变体赛马与微创返修台</h2>
          <p className="text-xs text-muted-foreground">
            发散期 2~4 路探索赛马与特征融合拍板，收敛期帧级框选意图编译与 L1/L2/L3 防退化返修路由。
          </p>
        </div>
        <Button variant="outline" onClick={loadData} disabled={loading}>
          <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
          刷新
        </Button>
      </div>

      {/* 探索池 / 量产池双预算进度条 */}
      {pools && poolProgress && (
        <div className="grid gap-4 md:grid-cols-2">
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-2">
            <div className="flex items-center justify-between text-sm">
              <span className="font-medium">探索赛马预算池（Exploration Pool）</span>
              <Badge variant={poolProgress.explorationWarning ? "destructive" : "secondary"}>
                {pools.explorationConsumed} / {pools.explorationQuota} 单元（{poolProgress.explorationPct}%）
              </Badge>
            </div>
            <div className="h-2 w-full overflow-hidden rounded-full bg-muted">
              <div
                className="h-full bg-primary transition-[width] duration-200"
                style={{ width: `${poolProgress.explorationClampedPct}%` }}
              />
            </div>
            <p className="text-xs text-muted-foreground">
              剩余 {pools.explorationRemaining} 单元；探索池耗尽自动隔离，不挤占量产执行池。
            </p>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-2">
            <div className="flex items-center justify-between text-sm">
              <span className="font-medium">量产执行预算池（Production Pool）</span>
              <Badge variant={poolProgress.productionWarning ? "destructive" : "default"}>
                {pools.productionConsumed} / {pools.productionQuota} 单元（{poolProgress.productionPct}%）
              </Badge>
            </div>
            <div className="h-2 w-full overflow-hidden rounded-full bg-muted">
              <div
                className="h-full bg-primary transition-[width] duration-200"
                style={{ width: `${poolProgress.productionClampedPct}%` }}
              />
            </div>
            <p className="text-xs text-muted-foreground">
              剩余 {pools.productionRemaining} 单元；项目总预算 {pools.totalConsumedUnits} / {pools.totalMaxComputeUnits} 单元。
            </p>
          </div>
        </div>
      )}

      {/* 多变体赛马 2~4 宫格对比与跨候选特征吸收 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-4">
        <div className="flex items-center gap-2">
          <Trophy className="size-4 text-primary" />
          <h3 className="text-base font-medium">多变体探索赛马会话（{sessions.length}）</h3>
        </div>
        {loading && sessions.length === 0 ? (
          <div className="flex justify-center py-8">
            <Loader2 className="size-5 animate-spin text-muted-foreground" />
          </div>
        ) : sessions.length === 0 ? (
          <div className="rounded-lg border border-border/20 bg-background/70 p-4 text-sm text-muted-foreground">
            暂无赛马会话。可通过 Agent MCP 工具 <code>fusion_tournament_create</code> 发起 2~4 路分镜或定妆变体对比。
          </div>
        ) : (
          <div className="space-y-4">
            {sessions.map((session) => {
              const selectedWinner = selectedWinnerBySession[session.id] ?? session.winnerCandidateId;
              const selectedTraits = absorbedTraitsBySession[session.id] ?? [];
              return (
                <div
                  key={session.id}
                  className="rounded-lg border border-border/20 bg-background/70 p-4 space-y-3"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-medium">{session.title}</span>
                      <Badge variant="outline">{session.anchorType}</Badge>
                      <Badge variant="outline">
                        {formatTargetLabel(session.targetKind, session.targetId)}
                      </Badge>
                      <Badge variant={session.status === "RESOLVED" ? "default" : "secondary"}>
                        {session.status}
                      </Badge>
                    </div>
                    <span className="text-xs text-muted-foreground">
                      {session.candidates.length} / {session.maxCandidates} 路候选
                    </span>
                  </div>

                  <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-4">
                    {session.candidates.map((cand) => {
                      const isWinner = selectedWinner === cand.id;
                      return (
                        <div
                          key={cand.id}
                          className={
                            isWinner
                              ? "rounded-lg border border-primary bg-card p-3 space-y-2 shadow-sm"
                              : "rounded-lg border border-border/30 bg-card/50 p-3 space-y-2"
                          }
                        >
                          <div className="flex items-center justify-between gap-2">
                            <span className="text-sm font-semibold">分支 {cand.branchLabel}</span>
                            <Badge variant={isWinner ? "default" : "outline"}>{cand.status}</Badge>
                          </div>
                          <div className="text-xs text-muted-foreground space-y-1">
                            <div>景别：{cand.compositionFraming ?? "—"}</div>
                            <div>运镜：{cand.cameraMotion ?? "—"}</div>
                            <div>种子：{cand.seedValue ?? "—"} · 消耗 {cand.computeUnitsCost} 单元</div>
                          </div>
                          {cand.promptText && (
                            <p className="line-clamp-3 text-xs text-foreground/80">
                              {cand.promptText}
                            </p>
                          )}
                          {session.status === "OPEN" && (
                            <div className="space-y-2 pt-1">
                              <Button
                                size="sm"
                                variant={isWinner ? "default" : "outline"}
                                className="w-full"
                                onClick={() =>
                                  setSelectedWinnerBySession((prev) => ({
                                    ...prev,
                                    [session.id]: cand.id,
                                  }))
                                }
                              >
                                {isWinner ? "已选为胜出分支" : "选为胜出分支"}
                              </Button>
                              {!isWinner && (
                                <div className="flex flex-wrap gap-1">
                                  {TRAIT_DIMENSIONS.map((dim) => {
                                    const active = selectedTraits.some(
                                      (t) =>
                                        t.candidateId === cand.id && t.dimension === dim.value,
                                    );
                                    return (
                                      <Button
                                        key={dim.value}
                                        size="xs"
                                        variant={active ? "secondary" : "ghost"}
                                        onClick={() =>
                                          toggleAbsorbTrait(session.id, cand.id, dim.value)
                                        }
                                      >
                                        +吸收{dim.label}
                                      </Button>
                                    );
                                  })}
                                </div>
                              )}
                            </div>
                          )}
                        </div>
                      );
                    })}
                  </div>

                  {session.status === "OPEN" && session.candidates.length >= 2 && (
                    <div className="flex flex-wrap items-end gap-3 pt-1">
                      <div className="flex min-w-0 flex-1 flex-col gap-2">
                        <Label htmlFor={`resolve-note-${session.id}`}>导演拍板融合备注</Label>
                        <Input
                          id={`resolve-note-${session.id}`}
                          placeholder="说明胜出原因或跨候选特征融合要求"
                          value={directorNoteBySession[session.id] ?? ""}
                          onChange={(e) =>
                            setDirectorNoteBySession((prev) => ({
                              ...prev,
                              [session.id]: e.target.value,
                            }))
                          }
                        />
                      </div>
                      <Button
                        onClick={() => handleResolveSession(session)}
                        disabled={resolvingSessionId === session.id}
                      >
                        <Sparkles className="size-4" />
                        一键拍板并沉淀标杆
                      </Button>
                    </div>
                  )}

                  {session.mergedConstraintSummary && (
                    <div className="rounded-lg border border-border/20 bg-card/50 p-3 text-xs">
                      <div className="font-medium text-foreground">融合约束摘要</div>
                      <p className="mt-1 text-muted-foreground">{session.mergedConstraintSummary}</p>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </div>

      <Phase2bSurgicalRepairSection
        projectId={projectId}
        prescriptions={prescriptions}
        onRefresh={loadData}
      />
    </div>
  );
}
