"use client";

import { useCallback, useEffect, useState } from "react";
import { useParams } from "next/navigation";
import {
  Activity,
  GitBranch,
  Inbox,
  Loader2,
  RefreshCw,
  ShieldCheck,
  Sparkles,
  Trophy,
  Workflow,
} from "lucide-react";
import { motion, useReducedMotion } from "framer-motion";
import { MainContentFrame } from "@/components/dashboard/main-content-frame";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import {
  supervisionApi,
  type AestheticContext,
  type AestheticMemoryRule,
  type DecisionView,
  type DefectTagInfo,
  type GateReport,
  type GovernanceSnapshot,
  type LeaseView,
  type LineageEdge,
  type MediaPrecheckReport,
  type MinimalRerunManifest,
  type PipelineFunnel,
} from "@/lib/api/supervision";
import { toastApiError } from "@/lib/api/toast-api-error";
import { useProject } from "../project-context";
import { DecisionInboxPanel } from "./_components/decision-inbox-panel";
import { GatesPrecheckPanel } from "./_components/gates-precheck-panel";
import { ObservabilityPanel } from "./_components/observability-panel";
import { SignOffLineagePanel } from "./_components/signoff-lineage-panel";
// === BEGIN PHASE 2B ===
import { AgentRuntimeEventBusPanel } from "./_components/AgentRuntimeEventBusPanel";
import { TournamentSurgicalRepairPanel } from "./_components/TournamentSurgicalRepairPanel";
import { TrajectoryRecipeFlywheelPanel } from "./_components/TrajectoryRecipeFlywheelPanel";
// === END PHASE 2B ===

export default function ProjectSupervisionPage() {
  const projectId = Number(useParams().id);
  const { project } = useProject();
  const reduceMotion = useReducedMotion();

  const [loading, setLoading] = useState(true);
  const [decisions, setDecisions] = useState<DecisionView[]>([]);
  const [targets, setTargets] = useState<GovernanceSnapshot[]>([]);
  const [defectTags, setDefectTags] = useState<DefectTagInfo[]>([]);
  const [edges, setEdges] = useState<LineageEdge[]>([]);
  const [manifest, setManifest] = useState<MinimalRerunManifest | null>(null);
  const [gateReport, setGateReport] = useState<GateReport | null>(null);
  const [prechecks, setPrechecks] = useState<MediaPrecheckReport[]>([]);
  const [leases, setLeases] = useState<LeaseView[]>([]);
  const [funnel, setFunnel] = useState<PipelineFunnel | null>(null);
  const [aestheticRules, setAestheticRules] = useState<AestheticMemoryRule[]>([]);
  const [aestheticContext, setAestheticContext] = useState<AestheticContext | null>(null);

  const loadAll = useCallback(async () => {
    if (!projectId || Number.isNaN(projectId)) {
      return;
    }
    try {
      setLoading(true);
      const [
        decisionList,
        targetList,
        tagList,
        edgeList,
        rerunManifest,
        precheckList,
        leaseList,
        funnelData,
        ruleList,
        contextData,
      ] = await Promise.all([
        supervisionApi.listDecisions(projectId),
        supervisionApi.listGovernanceTargets(projectId),
        supervisionApi.listDefectTags(projectId),
        supervisionApi.listLineageEdges(projectId),
        supervisionApi.getRerunManifest(projectId),
        supervisionApi.listPrechecks(projectId, 30),
        supervisionApi.listLeases(projectId),
        supervisionApi.getPipelineFunnel(projectId),
        supervisionApi.listAestheticMemory(projectId),
        supervisionApi.getAestheticContext(projectId),
      ]);
      setDecisions(decisionList);
      setTargets(targetList);
      setDefectTags(tagList);
      setEdges(edgeList);
      setManifest(rerunManifest);
      setPrechecks(precheckList);
      setLeases(leaseList);
      setFunnel(funnelData);
      setAestheticRules(ruleList);
      setAestheticContext(contextData);
    } catch (error) {
      toastApiError(error, "加载监督决策工作台数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const pendingDecisions = decisions.filter((item) => item.status === "PENDING").length;
  const rerunCount = manifest?.totalRerunTargets ?? 0;
  const budgetPct = funnel?.budget?.usagePct ?? 0;

  return (
    <MainContentFrame>
      <motion.div
        initial={reduceMotion ? false : { opacity: 0, y: 8 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: 0.3, ease: [0.25, 0.46, 0.45, 0.94] }}
        className="space-y-6"
      >
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <ShieldCheck className="size-5 text-primary" />
              <h1 className="text-2xl font-semibold tracking-tight">监督决策台</h1>
              <Badge variant="outline">{project?.name ?? `项目 #${projectId}`}</Badge>
            </div>
            <p className="text-sm text-muted-foreground">
              统一管理里程碑锁稿、异常升级裁决、镜头局部签收与血缘重跑清单、确定性 Gate 预检及算力护栏。
            </p>
          </div>
          <Button variant="outline" onClick={loadAll} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新全部
          </Button>
        </div>

        {/* 顶部关键状态摘要条 */}
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">待人类拍板事项</div>
            <div className="mt-1 flex items-baseline gap-2">
              <span className="text-2xl font-semibold">{pendingDecisions}</span>
              <span className="text-xs text-muted-foreground">/ 共 {decisions.length} 项</span>
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">最小重跑清单目标</div>
            <div className="mt-1 flex items-baseline gap-2">
              <span className="text-2xl font-semibold">{rerunCount}</span>
              <span className="text-xs text-muted-foreground">
                标脏 {manifest?.countByState?.DIRTY ?? 0} · 打回 {manifest?.countByState?.REJECTED ?? 0}
              </span>
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">活跃并发写入租约</div>
            <div className="mt-1 flex items-baseline gap-2">
              <span className="text-2xl font-semibold">{leases.length}</span>
              <span className="text-xs text-muted-foreground">预检流水 {prechecks.length} 条</span>
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">算力预算使用率</div>
            <div className="mt-1 flex items-baseline gap-2">
              <span className="text-2xl font-semibold">{budgetPct}%</span>
              <span className="text-xs text-muted-foreground">
                {funnel?.budget?.consumedUnits ?? 0} / {funnel?.budget?.maxComputeUnits ?? 1000} 单元
              </span>
            </div>
          </div>
        </div>

        {loading && decisions.length === 0 && targets.length === 0 ? (
          <div role="status" aria-label="正在加载监督决策台" className="flex justify-center py-20">
            <Loader2 className="size-6 animate-spin text-muted-foreground" />
          </div>
        ) : (
          <Tabs defaultValue="decisions" className="space-y-4">
            <TabsList>
              <TabsTrigger value="decisions">
                <Inbox className="size-4" />
                监督决策台
                {pendingDecisions > 0 && <Badge variant="secondary">{pendingDecisions}</Badge>}
              </TabsTrigger>
              <TabsTrigger value="signoff">
                <GitBranch className="size-4" />
                审片与血缘重跑
                {rerunCount > 0 && <Badge variant="destructive">{rerunCount}</Badge>}
              </TabsTrigger>
              <TabsTrigger value="gates">
                <ShieldCheck className="size-4" />
                Gate 与预检租约
              </TabsTrigger>
              <TabsTrigger value="observability">
                <Activity className="size-4" />
                审美回流与算力护栏
              </TabsTrigger>
              {/* === BEGIN PHASE 2B === */}
              <TabsTrigger value="phase2b-tournament">
                <Trophy className="size-4" />
                赛马与微创返修
              </TabsTrigger>
              <TabsTrigger value="phase2b-runtime">
                <Workflow className="size-4" />
                运行时与事件总线
              </TabsTrigger>
              <TabsTrigger value="phase2b-flywheel">
                <Sparkles className="size-4" />
                轨迹与配方飞轮
              </TabsTrigger>
              {/* === END PHASE 2B === */}
            </TabsList>

            <TabsContent value="decisions">
              <DecisionInboxPanel
                projectId={projectId}
                decisions={decisions}
                loading={loading}
                onRefresh={loadAll}
              />
            </TabsContent>

            <TabsContent value="signoff">
              <SignOffLineagePanel
                projectId={projectId}
                targets={targets}
                defectTags={defectTags}
                edges={edges}
                manifest={manifest}
                onRefresh={loadAll}
              />
            </TabsContent>

            <TabsContent value="gates">
              <GatesPrecheckPanel
                projectId={projectId}
                gateReport={gateReport}
                prechecks={prechecks}
                leases={leases}
                onGateReportChange={setGateReport}
                onRefresh={loadAll}
              />
            </TabsContent>

            <TabsContent value="observability">
              <ObservabilityPanel
                projectId={projectId}
                funnel={funnel}
                aestheticRules={aestheticRules}
                aestheticContext={aestheticContext}
                onRefresh={loadAll}
              />
            </TabsContent>

            {/* === BEGIN PHASE 2B === */}
            <TabsContent value="phase2b-tournament">
              <TournamentSurgicalRepairPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase2b-runtime">
              <AgentRuntimeEventBusPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase2b-flywheel">
              <TrajectoryRecipeFlywheelPanel projectId={projectId} />
            </TabsContent>
            {/* === END PHASE 2B === */}
          </Tabs>
        )}
      </motion.div>
    </MainContentFrame>
  );
}
