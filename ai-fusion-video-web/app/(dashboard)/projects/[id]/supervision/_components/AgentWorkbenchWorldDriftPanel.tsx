"use client";

import { useCallback, useEffect, useState } from "react";
import { AlertTriangle, CheckCircle2, Layers, Loader2, RefreshCw, ShieldAlert } from "lucide-react";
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
import { Textarea } from "@/components/ui/textarea";
import {
  supervisionPhase4bApi,
  type ContinuityGateResult,
  type DeadEndMemoryView,
  type GoldenDriftAuditView,
  type WorkbenchSessionView,
  type WorkbenchStageCode,
  type WorldStateSnapshotView,
} from "@/lib/api/supervision-phase4b";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  DRIFT_ALERT_META,
  formatPct,
  parseCsvList,
  WORKBENCH_STAGE_LABELS,
} from "@/lib/supervision-phase4b-helpers";

interface Props {
  projectId: number;
}

const STAGE_ITEMS: { value: WorkbenchStageCode; label: string }[] = (
  Object.keys(WORKBENCH_STAGE_LABELS) as WorkbenchStageCode[]
).map((value) => ({ value, label: `${value} · ${WORKBENCH_STAGE_LABELS[value]}` }));

export function AgentWorkbenchWorldDriftPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [grants, setGrants] = useState(() => new Map<number, string[]>());
  const [sessions, setSessions] = useState<WorkbenchSessionView[]>([]);
  const [snapshots, setSnapshots] = useState<WorldStateSnapshotView[]>([]);
  const [driftAudits, setDriftAudits] = useState<GoldenDriftAuditView[]>([]);
  const [deadEnds, setDeadEnds] = useState<DeadEndMemoryView[]>([]);
  const [gateResult, setGateResult] = useState<ContinuityGateResult | null>(null);

  const [stageCode, setStageCode] = useState<WorkbenchStageCode>("VIDEO_PROMPT");
  const [scopeKey, setScopeKey] = useState("SHOT:1");
  const [holderId, setHolderId] = useState("worker-director-1");
  const [tokenBudget, setTokenBudget] = useState("2400");

  const [deltaEp, setDeltaEp] = useState("1");
  const [entityKey, setEntityKey] = useState("ASSET_ITEM:1");
  const [locationMove, setLocationMove] = useState("");
  const [injuryUpdate, setInjuryUpdate] = useState("");
  const [propAcquire, setPropAcquire] = useState("");
  const [propLose, setPropLose] = useState("");

  const [gateFromEp, setGateFromEp] = useState("1");
  const [gateToEp, setGateToEp] = useState("2");

  const [driftEp, setDriftEp] = useState("2");
  const [baseMediaId, setBaseMediaId] = useState("");
  const [candMediaId, setCandMediaId] = useState("");
  const [identityDrift, setIdentityDrift] = useState("0.15");
  const [forbiddenPhrases, setForbiddenPhrases] = useState("");
  const [dialogueLines, setDialogueLines] = useState("");

  const [deadSummary, setDeadSummary] = useState("");
  const [deadCode, setDeadCode] = useState("HAND_DEFORM");
  const [deadDirective, setDeadDirective] = useState("");

  const [sessionRevision, setSessionRevision] = useState(0);
  useEffect(() => {
    let active = true;
    const holder = holderId.trim();
    const timer = window.setTimeout(async () => {
      try {
        const rows = holder ? await supervisionPhase4bApi.listWorkbenchSessions(projectId, holder) : [];
        if (active) {
          setSessions(rows);
        }
      } catch (error) {
        if (active) {
          toastApiError(error, "加载工作台会话失败");
        }
      }
    }, 250);
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [holderId, projectId, sessionRevision]);

  const loadAll = useCallback(async () => {
    try {
      setLoading(true);
      setSessionRevision((revision) => revision + 1);
      const [snapList, auditList, deadList] = await Promise.all([
        supervisionPhase4bApi.listWorldStateSnapshots(projectId),
        supervisionPhase4bApi.listGoldenDriftAudits(projectId),
        supervisionPhase4bApi.listDeadEndMemories(projectId, { activeOnly: true }),
      ]);
      setSnapshots(snapList);
      setDriftAudits(auditList);
      setDeadEnds(deadList);
    } catch (error) {
      toastApiError(error, "加载精简工作台与世界状态数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleCheckout = async () => {
    try {
      setSubmitting(true);
      const created = await supervisionPhase4bApi.checkoutWorkbench(projectId, {
        stageCode,
        scopeTargetKey: scopeKey.trim(),
        holderId: holderId.trim(),
        tokenBudget: Number(tokenBudget) || 2400,
      });
      setGrants((current) => new Map(current).set(created.id, created.leaseTokens));
      toast.success(`已检出 ${created.stageCode} 工作台（白名单 ${created.curatedToolNames.length} 工具）`);
      await loadAll();
    } catch (error) {
      toastApiError(error, "检出精简工作台失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleCommitSession = async (session: WorkbenchSessionView, abort = false) => {
    const leaseTokens = grants.get(session.id);
    if (!leaseTokens) {
      return;
    }
    try {
      setSubmitting(true);
      await supervisionPhase4bApi.commitWorkbench(projectId, {
        sessionId: session.id,
        holderId: holderId.trim(),
        leaseTokens,
        completedGateCodes: abort ? [] : session.gateChecklist,
        abort,
        commitNote: abort ? "控制台人工中止" : "核对单全部通过并提交",
      });
      setGrants((current) => {
        const remaining = new Map(current);
        remaining.delete(session.id);
        return remaining;
      });
      toast.success(abort ? `已中止会话 #${session.id}` : `已提交会话 #${session.id} 并释放租约`);
      await loadAll();
    } catch (error) {
      toastApiError(error, "提交工作台会话失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleApplyDelta = async () => {
    const epNo = Number(deltaEp);
    if (!Number.isInteger(epNo) || epNo <= 0) {
      toast.error("请输入有效的分集序号");
      return;
    }
    try {
      setSubmitting(true);
      await supervisionPhase4bApi.applyWorldStateDelta(projectId, {
        episodeNo: epNo,
        entityKey: entityKey.trim(),
        locationMove: locationMove.trim() || undefined,
        injuryUpdate: injuryUpdate.trim() || undefined,
        propAcquire: parseCsvList(propAcquire),
        propLose: parseCsvList(propLose),
      });
      toast.success(`已结算第 ${epNo} 集 EXIT 世界状态快照`);
      await loadAll();
    } catch (error) {
      toastApiError(error, "结算世界状态失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleContinuityGate = async () => {
    try {
      setSubmitting(true);
      const res = await supervisionPhase4bApi.evaluateContinuityGate(projectId, {
        fromEpisodeNo: Number(gateFromEp) || 1,
        toEpisodeNo: Number(gateToEp) || 2,
      });
      setGateResult(res);
      if (res.passed) {
        toast.success("跨集世界状态连续性 Gate 通过");
      } else {
        toast.warning(`拦截 ${res.violations.length} 项跨集穿帮`);
      }
    } catch (error) {
      toastApiError(error, "连续性 Gate 校验失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleEvaluateDrift = async () => {
    try {
      setSubmitting(true);
      const res = await supervisionPhase4bApi.evaluateGoldenDrift(projectId, {
        episodeNo: Number(driftEp) || 2,
        baselineEpisodeNo: 1,
        baselineMediaId: baseMediaId.trim() || undefined,
        candidateMediaId: candMediaId.trim() || undefined,
        identityFeatureDrift: Number(identityDrift),
        dialogueLines: parseCsvList(dialogueLines),
        forbiddenPhrases: parseCsvList(forbiddenPhrases),
        haltAutopilotOnTrip: true,
      });
      toast.success(`第 ${res.episodeNo} 集漂移评估完成：${DRIFT_ALERT_META[res.alertLevel].label}`);
      await loadAll();
    } catch (error) {
      toastApiError(error, "黄金基准漂移评估失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleRecordDeadEnd = async () => {
    if (!deadSummary.trim() || !deadDirective.trim()) {
      toast.error("请填写失败改动摘要和避坑指令");
      return;
    }
    try {
      setSubmitting(true);
      await supervisionPhase4bApi.recordDeadEndMemory(projectId, {
        action: "RECORD",
        scopeTargetKey: scopeKey.trim(),
        stageCode,
        failedMutationSummary: deadSummary.trim(),
        rejectionCode: deadCode.trim() || "REPEATED_FAILURE",
        avoidanceDirective: deadDirective.trim(),
      });
      setDeadSummary("");
      setDeadDirective("");
      toast.success("已记录死胡同避坑记忆");
      await loadAll();
    } catch (error) {
      toastApiError(error, "记录死胡同记忆失败");
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="space-y-6">
      <section className="rounded-xl border border-border/30 bg-card/50 p-5 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="space-y-1">
            <h2 className="flex items-center gap-2 text-lg font-semibold">
              <Layers className="size-5 text-primary" />
              工序态精简 MCP 工作台
            </h2>
            <p className="text-xs text-muted-foreground">
              按当前工序下发 7–9 个工具白名单与门禁核对单，自动申请并安全回收目标写入租约。
            </p>
          </div>
          <Button variant="outline" onClick={loadAll} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新
          </Button>
        </div>

        <div className="mt-4 grid gap-3 p-1 md:grid-cols-4">
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="wb-stage">当前工序</Label>
            <Select items={STAGE_ITEMS} value={stageCode} onValueChange={(v) => setStageCode(v as WorkbenchStageCode)}>
              <SelectTrigger id="wb-stage">
                <SelectValue placeholder="选择工序" />
              </SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {STAGE_ITEMS.map((item) => (
                    <SelectItem key={item.value} value={item.value}>
                      {item.label}
                    </SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="wb-scope">规范化目标键</Label>
            <Input id="wb-scope" value={scopeKey} onChange={(e) => setScopeKey(e.target.value)} placeholder="SHOT:1" />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="wb-holder">持锁 Worker</Label>
            <Input id="wb-holder" value={holderId} onChange={(e) => setHolderId(e.target.value)} />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="wb-budget">上下文 Token 预算</Label>
            <Input id="wb-budget" value={tokenBudget} onChange={(e) => setTokenBudget(e.target.value)} />
          </div>
        </div>
        <div className="mt-3 flex gap-2">
          <Button onClick={handleCheckout} disabled={submitting}>
            {submitting && <Loader2 className="size-4 animate-spin" />}
            检出精简工作台
          </Button>
        </div>

        <div className="mt-4 space-y-2">
          {sessions.slice(0, 6).map((session) => (
            <div
              key={session.id}
              className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-border/20 bg-background/70 p-3"
            >
              <div className="min-w-0 space-y-1">
                <div className="flex flex-wrap items-center gap-2 text-sm font-medium">
                  <span>#{session.id}</span>
                  <span>{WORKBENCH_STAGE_LABELS[session.stageCode] ?? session.stageCode}</span>
                  <Badge variant={session.sessionStatus === "ACTIVE" ? "default" : "secondary"}>
                    {session.sessionStatus}
                  </Badge>
                  <Badge variant="outline">{session.scopeTargetKey}</Badge>
                </div>
                <div className="text-xs text-muted-foreground">
                  白名单 {session.curatedToolNames.length} 工具 · 门禁 {session.gateChecklist.length} 项 · 持锁人 {session.holderId}
                </div>
              </div>
              {session.sessionStatus === "ACTIVE" && session.holderId === holderId.trim() && grants.has(session.id) && (
                <div className="flex gap-2">
                  <Button variant="secondary" onClick={() => handleCommitSession(session, false)} disabled={submitting}>
                    通过并提交
                  </Button>
                  <Button variant="destructive-ghost" onClick={() => handleCommitSession(session, true)} disabled={submitting}>
                    中止释放
                  </Button>
                </div>
              )}
            </div>
          ))}
          {sessions.length === 0 && (
            <div className="rounded-lg border border-border/20 bg-background/70 p-4 text-sm text-muted-foreground">
              暂无工作台检出会话。
            </div>
          )}
        </div>
      </section>

      <div className="grid gap-6 lg:grid-cols-2">
        <section className="rounded-xl border border-border/30 bg-card/50 p-5 backdrop-blur-sm">
          <h3 className="text-base font-semibold">跨集世界状态结算与连续性 Gate</h3>
          <div className="mt-3 grid gap-3 p-1 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="ws-ep">分集序号</Label>
              <Input id="ws-ep" value={deltaEp} onChange={(e) => setDeltaEp(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="ws-entity">实体键</Label>
              <Input id="ws-entity" value={entityKey} onChange={(e) => setEntityKey(e.target.value)} placeholder="ASSET_ITEM:1" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="ws-loc">场次移动</Label>
              <Input id="ws-loc" value={locationMove} onChange={(e) => setLocationMove(e.target.value)} placeholder="S02_ROOF" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="ws-injury">伤势更新</Label>
              <Input id="ws-injury" value={injuryUpdate} onChange={(e) => setInjuryUpdate(e.target.value)} placeholder="LEFT_ARM_INJURED" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="ws-acq">获得道具</Label>
              <Input id="ws-acq" value={propAcquire} onChange={(e) => setPropAcquire(e.target.value)} placeholder="玉佩,密信" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="ws-lose">遗失道具</Label>
              <Input id="ws-lose" value={propLose} onChange={(e) => setPropLose(e.target.value)} placeholder="折扇" />
            </div>
          </div>
          <div className="mt-3 flex flex-wrap items-center gap-2">
            <Button onClick={handleApplyDelta} disabled={submitting}>
              结算 EXIT 快照
            </Button>
            <Input className="w-16" aria-label="起始集" value={gateFromEp} onChange={(e) => setGateFromEp(e.target.value)} />
            <span className="text-xs text-muted-foreground">→</span>
            <Input className="w-16" aria-label="目标集" value={gateToEp} onChange={(e) => setGateToEp(e.target.value)} />
            <Button variant="outline" onClick={handleContinuityGate} disabled={submitting}>
              运行连续性 Gate
            </Button>
          </div>
          {gateResult && (
            <div className="mt-3 rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="flex items-center gap-2 font-medium">
                {gateResult.passed ? (
                  <CheckCircle2 className="size-4 text-primary" />
                ) : (
                  <AlertTriangle className="size-4 text-destructive" />
                )}
                <span>
                  Ep{gateResult.fromEpisodeNo}.EXIT → Ep{gateResult.toEpisodeNo}.ENTRY：
                  {gateResult.passed ? "校验通过" : `拦截 ${gateResult.violations.length} 处穿帮`}
                </span>
              </div>
              {gateResult.violations.map((v, idx) => (
                <div key={`${v.entityKey}-${idx}`} className="mt-1 text-destructive">
                  [{v.violationCode}] {v.entityKey}：{v.detail}
                </div>
              ))}
            </div>
          )}
          <div className="mt-3 space-y-1.5 text-xs text-muted-foreground">
            {snapshots.slice(0, 5).map((s) => (
              <div key={s.id} className="flex items-center justify-between rounded-lg border border-border/20 bg-background/70 px-3 py-2">
                <span>
                  Ep{s.episodeNo} {s.boundaryType} · {s.entityKey} · {s.injuryStateTag}
                </span>
                <span className="font-mono">{s.stateHash.slice(0, 10)}</span>
              </div>
            ))}
          </div>
        </section>

        <section className="rounded-xl border border-border/30 bg-card/50 p-5 backdrop-blur-sm">
          <h3 className="flex items-center gap-2 text-base font-semibold">
            <ShieldAlert className="size-4 text-primary" />
            初代黄金基准防漂移与死胡同记忆库
          </h3>
          <div className="mt-3 grid gap-3 p-1 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="drift-ep">审计分集</Label>
              <Input id="drift-ep" value={driftEp} onChange={(e) => setDriftEp(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="drift-id">外观偏离度 (0..1)</Label>
              <Input id="drift-id" value={identityDrift} onChange={(e) => setIdentityDrift(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="drift-base">基准帧媒体 ID</Label>
              <Input id="drift-base" value={baseMediaId} onChange={(e) => setBaseMediaId(e.target.value)} placeholder="可选" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="drift-cand">当前帧媒体 ID</Label>
              <Input id="drift-cand" value={candMediaId} onChange={(e) => setCandMediaId(e.target.value)} placeholder="可选" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="drift-dialogue">台词样本</Label>
              <Input id="drift-dialogue" value={dialogueLines} onChange={(e) => setDialogueLines(e.target.value)} placeholder="逗号分隔" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="drift-forbid">人设禁用词</Label>
              <Input id="drift-forbid" value={forbiddenPhrases} onChange={(e) => setForbiddenPhrases(e.target.value)} placeholder="逗号分隔" />
            </div>
          </div>
          <Button className="mt-3" variant="outline" onClick={handleEvaluateDrift} disabled={submitting}>
            评估漂移并校验熔断
          </Button>
          <div className="mt-3 space-y-1.5 text-xs">
            {driftAudits.slice(0, 4).map((audit) => (
              <div key={audit.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 px-3 py-2">
                <span>
                  Ep{audit.episodeNo} · 综合漂移 {formatPct(audit.compositeDriftScore)}
                  （色板 {formatPct(audit.paletteHistogramDrift)} / 口癖 {formatPct(audit.personaSpeechDrift)}）
                </span>
                <Badge variant={DRIFT_ALERT_META[audit.alertLevel].badgeVariant}>
                  {DRIFT_ALERT_META[audit.alertLevel].label}
                  {audit.autopilotHalted ? "·已停机" : ""}
                </Badge>
              </div>
            ))}
          </div>

          <div className="mt-4 space-y-2 border-t border-border/20 pt-4">
            <div className="text-xs font-medium text-muted-foreground">新增死胡同避坑记忆</div>
            <div className="grid gap-2 p-1 sm:grid-cols-2">
              <Input aria-label="失败原因码" value={deadCode} onChange={(e) => setDeadCode(e.target.value)} placeholder="rejectionCode" />
              <Input aria-label="失败改动摘要" value={deadSummary} onChange={(e) => setDeadSummary(e.target.value)} placeholder="失败改动摘要" />
            </div>
            <Textarea value={deadDirective} onChange={(e) => setDeadDirective(e.target.value)} placeholder="避坑指令（自动注入后续 checkout 上下文）" rows={2} />
            <Button variant="secondary" onClick={handleRecordDeadEnd} disabled={submitting}>
              记录避坑记忆
            </Button>
            {deadEnds.slice(0, 4).map((item) => (
              <div key={item.id} className="rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-medium">[{item.rejectionCode}] {item.scopeTargetKey}</span>
                  <Badge variant="outline">命中 {item.hitCount}</Badge>
                </div>
                <div className="mt-1 text-muted-foreground">{item.avoidanceDirective}</div>
              </div>
            ))}
          </div>
        </section>
      </div>
    </div>
  );
}
