"use client";

import { useCallback, useEffect, useState } from "react";
import { useParams } from "next/navigation";
import {
  Activity,
  BookOpen,
  Clapperboard,
  Compass,
  Cpu,
  Eye,
  Film,
  GitBranch,
  Inbox,
  Layers,
  Loader2,
  Mic2,
  Network,
  RefreshCw,
  Scissors,
  ScrollText,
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
import {
  findGroupForTab,
  type SupervisionGroupKey,
  type SupervisionTabKey,
} from "@/lib/supervision-navigation";
import { useProject } from "../project-context";
import { DecisionInboxPanel } from "./_components/decision-inbox-panel";
import { GatesPrecheckPanel } from "./_components/gates-precheck-panel";
import { ObservabilityPanel } from "./_components/observability-panel";
import { SignOffLineagePanel } from "./_components/signoff-lineage-panel";
import { SeriesBiblePromptPanel } from "./_components/SeriesBiblePromptPanel";
import { VlmContinuityCriticPanel } from "./_components/VlmContinuityCriticPanel";
import { AnimaticTimelinePanel } from "./_components/AnimaticTimelinePanel";
import { AgentRuntimeEventBusPanel } from "./_components/AgentRuntimeEventBusPanel";
import { TournamentSurgicalRepairPanel } from "./_components/TournamentSurgicalRepairPanel";
import { TrajectoryRecipeFlywheelPanel } from "./_components/TrajectoryRecipeFlywheelPanel";
import { NarrativeBeatEpistemicPanel } from "./_components/NarrativeBeatEpistemicPanel";
import { SpatialStageBlockingPanel } from "./_components/SpatialStageBlockingPanel";
import { PerformanceSoundscapeMasteringPanel } from "./_components/PerformanceSoundscapeMasteringPanel";
import { ModelTierCapabilityRouterPanel } from "./_components/ModelTierCapabilityRouterPanel";
import { ShowrunnerScreeningAutonomyPanel } from "./_components/ShowrunnerScreeningAutonomyPanel";
import { SeasonBatchDagSimulatorPanel } from "./_components/SeasonBatchDagSimulatorPanel";
// === BEGIN PHASE 4A ===
import { TurnaroundAnchorMatrixPanel } from "./_components/TurnaroundAnchorMatrixPanel";
import { SubShotMangaFxStudioPanel } from "./_components/SubShotMangaFxStudioPanel";
import { VocalProsodyAcousticPanel } from "./_components/VocalProsodyAcousticPanel";
// === END PHASE 4A ===
// === BEGIN PHASE 4B ===
import { AgentWorkbenchWorldDriftPanel } from "./_components/AgentWorkbenchWorldDriftPanel";
import { ExecutiveDirectiveCockpitPanel } from "./_components/ExecutiveDirectiveCockpitPanel";
import { ReleaseSafeZoneRetentionPanel } from "./_components/ReleaseSafeZoneRetentionPanel";
import { ShowrunnerTriModeShell } from "./_components/ShowrunnerTriModeShell";
// === END PHASE 4B ===
// BEGIN PHASE 5A
import { ScriptIrPhysicalGatePanel } from "./_components/ScriptIrPhysicalGatePanel";
import { KinematicHitStopGatewayPanel } from "./_components/KinematicHitStopGatewayPanel";
// END PHASE 5A

// BEGIN PHASE 5B
import { AttentionTriageCanvasRedlinePanel } from "./_components/AttentionTriageCanvasRedlinePanel";
import { StudioIpVaultCanonHandoverPanel } from "./_components/StudioIpVaultCanonHandoverPanel";
// END PHASE 5B

function renderTabIcon(tab: SupervisionTabKey) {
  switch (tab) {
    // BEGIN PHASE 5B
    case "phase5b-attention-triage":
      return <Clapperboard className="size-4" />;
    case "phase5b-studio-vault":
      return <BookOpen className="size-4" />;
    // END PHASE 5B
    case "decisions":
      return <Inbox className="size-4" />;
    case "signoff":
      return <GitBranch className="size-4" />;
    case "gates":
      return <ShieldCheck className="size-4" />;
    case "observability":
      return <Activity className="size-4" />;
    case "bible-prompt":
      return <BookOpen className="size-4" />;
    case "vlm-critic":
      return <Eye className="size-4" />;
    case "animatic-timeline":
      return <Film className="size-4" />;
    case "phase2b-tournament":
      return <Trophy className="size-4" />;
    case "phase2b-runtime":
      return <Workflow className="size-4" />;
    case "phase2b-flywheel":
      return <Sparkles className="size-4" />;
    case "phase3a-narrative":
      return <ScrollText className="size-4" />;
    case "phase3a-stage-blocking":
      return <Compass className="size-4" />;
    case "phase3a-soundscape":
      return <Mic2 className="size-4" />;
    case "screening-autonomy":
      return <Clapperboard className="size-4" />;
    case "model-router":
      return <Cpu className="size-4" />;
    case "season-dag":
      return <Network className="size-4" />;
    // === BEGIN PHASE 4A ===
    case "phase4a-anchors":
      return <Layers className="size-4" />;
    case "phase4a-surgery-mangafx":
      return <Scissors className="size-4" />;
    case "phase4a-vocal-acoustics":
      return <Mic2 className="size-4" />;
    // === END PHASE 4A ===
    // === BEGIN PHASE 4B ===
    case "phase4b-executive-directives":
      return <Sparkles className="size-4" />;
    case "phase4b-workbench-drift":
      return <Activity className="size-4" />;
    case "phase4b-release-retention":
      return <Film className="size-4" />;
    // === END PHASE 4B ===
    // BEGIN PHASE 5A
    case "phase5a-script-ir":
      return <ScrollText className="size-4" />;
    case "phase5a-action-hitstop":
      return <Clapperboard className="size-4" />;
    // END PHASE 5A
  }
}

export default function ProjectSupervisionPage() {
  const projectId = Number(useParams().id);
  const { project } = useProject();
  const reduceMotion = useReducedMotion();

  const [activeGroup, setActiveGroup] = useState<SupervisionGroupKey>("phase4b-showrunner");
  const [activeTab, setActiveTab] = useState<SupervisionTabKey>("phase4b-executive-directives");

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

  const handleGroupSelect = (groupKey: SupervisionGroupKey) => {
    setActiveGroup(groupKey);
  };

  const handleTabChange = (nextTab: string) => {
    const typedTab = nextTab as SupervisionTabKey;
    setActiveTab(typedTab);
    setActiveGroup(findGroupForTab(typedTab));
  };

  const pendingDecisions = decisions.filter((item) => item.status === "PENDING").length;
  const rerunCount = manifest?.totalRerunTargets ?? 0;
  const budgetPct = funnel?.budget?.usagePct ?? 0;

  return (
    <MainContentFrame className="pb-3">
      <motion.div
        initial={reduceMotion ? false : { opacity: 0, y: 8 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: 0.3, ease: [0.25, 0.46, 0.45, 0.94] }}
        className="space-y-6"
      >
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-1">
            <div className="flex min-w-0 flex-wrap items-center gap-2">
              <ShieldCheck className="size-5 text-primary" />
              <h1 className="text-2xl font-semibold tracking-tight">监督决策台</h1>
              <Badge variant="outline" className="max-w-full truncate">{project?.name ?? `项目 #${projectId}`}</Badge>
            </div>
            <p className="text-sm text-muted-foreground">
              统一编排治理锁稿、总导演看片与整季调度、剧集圣经与视觉预剪、叙事走位与声景母带及赛马飞轮。
            </p>
          </div>
          <Button variant="outline" onClick={loadAll} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新全部
          </Button>
        </div>

        {/* 顶部关键状态摘要条 */}
        <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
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
          // === BEGIN PHASE 4B ===
          <ShowrunnerTriModeShell
            activeTab={activeTab}
            activeGroup={activeGroup}
            pendingDecisions={pendingDecisions}
            rerunCount={rerunCount}
            onSelectTab={(tab) => handleTabChange(tab)}
            onSelectGroup={handleGroupSelect}
          >
          <Tabs value={activeTab} onValueChange={handleTabChange} className="space-y-4">
            <TabsList className="sr-only">
              <TabsTrigger value={activeTab}>
                {renderTabIcon(activeTab)}
                {activeTab}
              </TabsTrigger>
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

            <TabsContent value="bible-prompt">
              <SeriesBiblePromptPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="vlm-critic">
              <VlmContinuityCriticPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="animatic-timeline">
              <AnimaticTimelinePanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase2b-tournament">
              <TournamentSurgicalRepairPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase2b-runtime">
              <AgentRuntimeEventBusPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase2b-flywheel">
              <TrajectoryRecipeFlywheelPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase3a-narrative">
              <NarrativeBeatEpistemicPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase3a-stage-blocking">
              <SpatialStageBlockingPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase3a-soundscape">
              <PerformanceSoundscapeMasteringPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="screening-autonomy">
              <ShowrunnerScreeningAutonomyPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="model-router">
              <ModelTierCapabilityRouterPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="season-dag">
              <SeasonBatchDagSimulatorPanel projectId={projectId} />
            </TabsContent>

            {/* === BEGIN PHASE 4A === */}
            <TabsContent value="phase4a-anchors">
              <TurnaroundAnchorMatrixPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase4a-surgery-mangafx">
              <SubShotMangaFxStudioPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase4a-vocal-acoustics">
              <VocalProsodyAcousticPanel projectId={projectId} />
            </TabsContent>
            {/* === END PHASE 4A === */}

            {/* === BEGIN PHASE 4B === */}
            <TabsContent value="phase4b-executive-directives">
              <ExecutiveDirectiveCockpitPanel
                projectId={projectId}
                decisions={decisions}
                onRefreshParent={loadAll}
              />
            </TabsContent>

            <TabsContent value="phase4b-workbench-drift">
              <AgentWorkbenchWorldDriftPanel projectId={projectId} />
            </TabsContent>

            <TabsContent value="phase4b-release-retention">
              <ReleaseSafeZoneRetentionPanel projectId={projectId} />
            </TabsContent>
            {/* === END PHASE 4B === */}
            {/* // BEGIN PHASE 5A */}
            <TabsContent value="phase5a-script-ir">
              <ScriptIrPhysicalGatePanel key={projectId} projectId={projectId} />
            </TabsContent>
            <TabsContent value="phase5a-action-hitstop">
              <KinematicHitStopGatewayPanel key={projectId} projectId={projectId} />
            </TabsContent>
            {/* // END PHASE 5A */}
            {/* BEGIN PHASE 5B */}
            <TabsContent value="phase5b-attention-triage">
              <AttentionTriageCanvasRedlinePanel key={projectId} projectId={projectId} onDecision={loadAll} />
            </TabsContent>
            <TabsContent value="phase5b-studio-vault">
              <StudioIpVaultCanonHandoverPanel key={projectId} projectId={projectId} />
            </TabsContent>
            {/* END PHASE 5B */}
          </Tabs>
          </ShowrunnerTriModeShell>
        )}
      </motion.div>
    </MainContentFrame>
  );
}
