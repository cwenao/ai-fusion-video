"use client";

import { useCallback, useEffect, useState } from "react";
import { Activity, AlertTriangle, CheckCircle2, EyeOff, Plus, RefreshCw, ShieldAlert } from "lucide-react";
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
  supervisionPhase3aApi,
  type EpistemicStateView,
  type ForeshadowView,
  type NarrativeGateReport,
  type SeasonHeartbeatMap,
} from "@/lib/api/supervision-phase3a";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  buildHeartbeatSvgPolyline,
  classifyRetentionReadiness,
  parseCsvTokens,
} from "@/lib/supervision-phase3a-helpers";

interface Props {
  projectId: number;
}

const BEAT_TYPES = [
  { value: "OPENING_3S_HOOK", label: "开场3秒钩子" },
  { value: "INCITING_SPARK", label: "触发导火索" },
  { value: "CONFLICT_ESCALATION", label: "冲突升级" },
  { value: "REVERSAL_PAYOFF", label: "反转爽点" },
  { value: "INFO_REVEAL", label: "情报揭示" },
  { value: "EMOTIONAL_BREATH", label: "情绪缓冲" },
  { value: "CLIFFHANGER_CUT", label: "集末断章" },
];

const KNOWLEDGE_MODES = [
  { value: "UNKNOWN", label: "UNKNOWN（不知情）" },
  { value: "SUSPECTS", label: "SUSPECTS（起疑）" },
  { value: "KNOWS_TRUTH", label: "KNOWS_TRUTH（已知真相）" },
  { value: "MISLED", label: "MISLED（被误导）" },
];

const FORESHADOW_STATUSES = [
  { value: "PLANTED", label: "已埋设" },
  { value: "REINFORCED", label: "已强化" },
  { value: "PAID_OFF", label: "已回收" },
  { value: "WAIVED", label: "已豁免" },
];

export function NarrativeBeatEpistemicPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(false);
  const [heartbeat, setHeartbeat] = useState<SeasonHeartbeatMap | null>(null);
  const [foreshadows, setForeshadows] = useState<ForeshadowView[]>([]);
  const [epistemicStates, setEpistemicStates] = useState<EpistemicStateView[]>([]);
  const [gateReport, setGateReport] = useState<NarrativeGateReport | null>(null);
  const [evalEp, setEvalEp] = useState("1");

  const [beatEp, setBeatEp] = useState("1");
  const [beatOrder, setBeatOrder] = useState("1");
  const [beatType, setBeatType] = useState("OPENING_3S_HOOK");
  const [beatStart, setBeatStart] = useState("0");
  const [beatDur, setBeatDur] = useState("3");
  const [beatTension, setBeatTension] = useState("85");
  const [beatAction, setBeatAction] = useState("80");
  const [beatSummary, setBeatSummary] = useState("");
  const [beatFactCodes, setBeatFactCodes] = useState("");

  const [threadCode, setThreadCode] = useState("");
  const [threadTitle, setThreadTitle] = useState("");
  const [plantedEp, setPlantedEp] = useState("1");
  const [payoffEp, setPayoffEp] = useState("3");
  const [threadStatus, setThreadStatus] = useState("PLANTED");

  const [factCode, setFactCode] = useState("");
  const [factStatement, setFactStatement] = useState("");
  const [leakKeywords, setLeakKeywords] = useState("");
  const [charAssetId, setCharAssetId] = useState("");
  const [knownFromEp, setKnownFromEp] = useState("3");
  const [knownFromBeat, setKnownFromBeat] = useState("1");
  const [knowledgeMode, setKnowledgeMode] = useState<"UNKNOWN" | "SUSPECTS" | "KNOWS_TRUTH" | "MISLED">(
    "KNOWS_TRUTH",
  );

  const loadAll = useCallback(async () => {
    try {
      setLoading(true);
      const [mapData, fsList, epList] = await Promise.all([
        supervisionPhase3aApi.getSeasonHeartbeat(projectId),
        supervisionPhase3aApi.listForeshadows(projectId),
        supervisionPhase3aApi.listEpistemicStates(projectId),
      ]);
      setHeartbeat(mapData);
      setForeshadows(fsList);
      setEpistemicStates(epList);
    } catch (error) {
      toastApiError(error, "加载漫剧叙事图谱失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleEvaluate = async () => {
    const epNum = Number(evalEp);
    if (!epNum || epNum <= 0) {
      toast.warning("请输入有效集号");
      return;
    }
    try {
      const report = await supervisionPhase3aApi.evaluateNarrativeGate(projectId, epNum);
      setGateReport(report);
      toast.success(report.gatePassed ? `第 ${epNum} 集叙事门禁通过` : `第 ${epNum} 集检出 ${report.issues.length} 项阻塞`);
      await loadAll();
    } catch (error) {
      toastApiError(error, "执行叙事门禁评估失败");
    }
  };

  const handleSaveBeat = async () => {
    if (!beatSummary.trim()) {
      toast.warning("请填写节拍摘要");
      return;
    }
    try {
      await supervisionPhase3aApi.upsertBeat(projectId, {
        episodeNumber: Number(beatEp) || 1,
        beatOrder: Number(beatOrder) || 1,
        beatType,
        startEstSec: Number(beatStart) || 0,
        durationEstSec: Number(beatDur) || 3,
        actionDensityScore: Number(beatAction) || 50,
        tensionScore: Number(beatTension) || 50,
        summary: beatSummary.trim(),
        referencedFactCodes: parseCsvTokens(beatFactCodes),
      });
      toast.success("叙事节拍已保存");
      setBeatSummary("");
      await loadAll();
    } catch (error) {
      toastApiError(error, "保存叙事节拍失败");
    }
  };

  const handleSaveForeshadow = async () => {
    if (!threadCode.trim() || !threadTitle.trim()) {
      toast.warning("请填写伏笔编码与标题");
      return;
    }
    try {
      await supervisionPhase3aApi.upsertForeshadow(projectId, {
        threadCode: threadCode.trim(),
        title: threadTitle.trim(),
        plantedEpisode: Number(plantedEp) || 1,
        expectedPayoffEpisode: Number(payoffEp) || 1,
        status: threadStatus,
      });
      toast.success("伏笔账本已更新");
      setThreadCode("");
      setThreadTitle("");
      await loadAll();
    } catch (error) {
      toastApiError(error, "保存伏笔失败");
    }
  };

  const handleSaveEpistemic = async () => {
    const assetId = Number(charAssetId);
    if (!factCode.trim() || !factStatement.trim() || !assetId) {
      toast.warning("请填写事实编码、陈述与角色资产 ID");
      return;
    }
    try {
      await supervisionPhase3aApi.upsertEpistemicState(projectId, {
        factCode: factCode.trim(),
        factStatement: factStatement.trim(),
        leakKeywords: parseCsvTokens(leakKeywords),
        characterAssetId: assetId,
        knownFromEpisode: Number(knownFromEp) || 1,
        knownFromBeatOrder: Number(knownFromBeat) || 0,
        knowledgeMode,
      });
      toast.success("角色知情权状态已更新");
      setFactCode("");
      setFactStatement("");
      setLeakKeywords("");
      await loadAll();
    } catch (error) {
      toastApiError(error, "保存角色知情权失败");
    }
  };

  return (
    <div className="space-y-6">
      <section className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <Activity className="size-4 text-primary" />
              <h2 className="text-base font-semibold">全季叙事张力心电图</h2>
              {heartbeat && (
                <Badge variant="outline">
                  {heartbeat.passedEpisodes} / {heartbeat.totalEpisodes} 集达标
                </Badge>
              )}
              {heartbeat && heartbeat.overdueForeshadows.length > 0 && (
                <Badge variant="destructive">逾期伏笔 {heartbeat.overdueForeshadows.length}</Badge>
              )}
            </div>
            <p className="text-xs text-muted-foreground">
              检测黄金前 3 秒钩子、反站桩纯对话塌陷、爽点间隔、集末断章与角色跨集知情权防穿越。
            </p>
          </div>
          <div className="flex items-center gap-2">
            <Input
              aria-label="评估集号"
              className="w-24"
              type="number"
              min={1}
              value={evalEp}
              onChange={(e) => setEvalEp(e.target.value)}
            />
            <Button onClick={handleEvaluate}>执行门禁体检</Button>
            <Button variant="outline" size="icon" aria-label="刷新叙事图谱" onClick={loadAll} disabled={loading}>
              <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            </Button>
          </div>
        </div>

        <div className="mt-4 grid gap-3 md:grid-cols-2 lg:grid-cols-3">
          {(heartbeat?.episodes ?? []).map((ep) => {
            const tier = classifyRetentionReadiness(ep.retentionReadinessScore);
            const poly = buildHeartbeatSvgPolyline(ep.points, 240, 64, 8);
            return (
              <div key={ep.episodeNumber} className="rounded-lg border border-border/20 bg-background/70 p-3">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-sm font-medium">第 {ep.episodeNumber} 集</span>
                  <Badge variant={ep.gatePassed ? "secondary" : "destructive"}>
                    {ep.retentionReadinessScore} 分 · {tier.label}
                  </Badge>
                </div>
                <svg viewBox="0 0 240 64" className="mt-2 h-16 w-full rounded bg-muted/40" role="img" aria-label={`第 ${ep.episodeNumber} 集张力曲线`}>
                  <line x1="0" y1="26" x2="240" y2="26" className="stroke-border/60" strokeDasharray="3 3" />
                  {poly && (
                    <polyline
                      fill="none"
                      strokeWidth="2.5"
                      className={ep.gatePassed ? "stroke-primary" : "stroke-destructive"}
                      points={poly}
                    />
                  )}
                </svg>
                <div className="mt-2 flex flex-wrap gap-3 text-xs text-muted-foreground">
                  <span>钩子 {ep.openingHookScore}</span>
                  <span>节拍 {ep.beatCount}</span>
                  <span>对白/动作比 {ep.dialogueActionRatio}</span>
                  <span>阻塞 {ep.issueCount}</span>
                </div>
              </div>
            );
          })}
          {(!heartbeat || heartbeat.episodes.length === 0) && (
            <div className="rounded-lg border border-border/20 bg-background/70 p-4 text-sm text-muted-foreground">
              暂无叙事节拍数据，请在下方录入首个开场钩子节拍。
            </div>
          )}
        </div>

        {gateReport && (
          <div className="mt-4 space-y-2 rounded-lg border border-border/20 bg-background/70 p-3">
            <div className="flex items-center gap-2 text-sm font-medium">
              {gateReport.gatePassed ? (
                <CheckCircle2 className="size-4 text-primary" />
              ) : (
                <ShieldAlert className="size-4 text-destructive" />
              )}
              第 {gateReport.episodeNumber} 集门禁结果：留存分 {gateReport.retentionReadinessScore} · 知情穿帮 {gateReport.leakCount} · 逾期伏笔 {gateReport.overdueForeshadowCount}
            </div>
            {gateReport.issues.map((issue, idx) => (
              <div key={`${issue.code}-${idx}`} className="flex flex-col gap-1 rounded border border-border/20 bg-card p-2 text-xs">
                <div className="flex items-center gap-2">
                  <Badge variant="destructive">{issue.code}</Badge>
                  <span className="font-medium">{issue.message}</span>
                </div>
                {issue.prescription && <span className="text-muted-foreground">建议：{issue.prescription}</span>}
              </div>
            ))}
          </div>
        )}
      </section>

      <div className="grid gap-4 lg:grid-cols-2">
        <section className="space-y-3 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <h3 className="text-sm font-semibold">录入结构化叙事节拍</h3>
          <div className="grid grid-cols-3 gap-2">
            <div className="flex flex-col gap-1.5 min-w-0">
              <Label htmlFor="p3a-beat-ep">集号</Label>
              <Input id="p3a-beat-ep" type="number" min={1} value={beatEp} onChange={(e) => setBeatEp(e.target.value)} />
            </div>
            <div className="flex flex-col gap-1.5 min-w-0">
              <Label htmlFor="p3a-beat-order">节拍序</Label>
              <Input id="p3a-beat-order" type="number" min={1} value={beatOrder} onChange={(e) => setBeatOrder(e.target.value)} />
            </div>
            <div className="flex flex-col gap-1.5 min-w-0">
              <Label>节拍类型</Label>
              <Select items={BEAT_TYPES} value={beatType} onValueChange={(v) => v && setBeatType(v)}>
                <SelectTrigger><SelectValue placeholder="选择类型" /></SelectTrigger>
                <SelectContent>
                  <SelectGroup>
                    {BEAT_TYPES.map((item) => (
                      <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>
                    ))}
                  </SelectGroup>
                </SelectContent>
              </Select>
            </div>
          </div>
          <div className="grid grid-cols-4 gap-2">
            <div className="flex flex-col gap-1.5 min-w-0">
              <Label htmlFor="p3a-beat-start">起始s</Label>
              <Input id="p3a-beat-start" type="number" value={beatStart} onChange={(e) => setBeatStart(e.target.value)} />
            </div>
            <div className="flex flex-col gap-1.5 min-w-0">
              <Label htmlFor="p3a-beat-dur">时长s</Label>
              <Input id="p3a-beat-dur" type="number" value={beatDur} onChange={(e) => setBeatDur(e.target.value)} />
            </div>
            <div className="flex flex-col gap-1.5 min-w-0">
              <Label htmlFor="p3a-beat-act">动作密度</Label>
              <Input id="p3a-beat-act" type="number" min={0} max={100} value={beatAction} onChange={(e) => setBeatAction(e.target.value)} />
            </div>
            <div className="flex flex-col gap-1.5 min-w-0">
              <Label htmlFor="p3a-beat-ten">张力评分</Label>
              <Input id="p3a-beat-ten" type="number" min={0} max={100} value={beatTension} onChange={(e) => setBeatTension(e.target.value)} />
            </div>
          </div>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="p3a-beat-summary">节拍摘要</Label>
            <Textarea id="p3a-beat-summary" value={beatSummary} onChange={(e) => setBeatSummary(e.target.value)} placeholder="描述本拍动作冲突或反转..." />
          </div>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="p3a-beat-facts">引用事实编码（逗号分隔）</Label>
            <Input id="p3a-beat-facts" value={beatFactCodes} onChange={(e) => setBeatFactCodes(e.target.value)} placeholder="MOLE_IDENTITY, BLACK_KEY" />
          </div>
          <Button variant="secondary" onClick={handleSaveBeat}>
            <Plus className="size-4" />保存节拍
          </Button>
        </section>

        <section className="space-y-3 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <div className="flex items-center gap-2">
            <AlertTriangle className="size-4 text-primary" />
            <h3 className="text-sm font-semibold">跨集伏笔账本 ({foreshadows.length})</h3>
          </div>
          <div className="grid grid-cols-2 gap-2">
            <Input aria-label="伏笔编码" placeholder="伏笔编码 KEY_01" value={threadCode} onChange={(e) => setThreadCode(e.target.value)} />
            <Input aria-label="伏笔标题" placeholder="伏笔标题" value={threadTitle} onChange={(e) => setThreadTitle(e.target.value)} />
          </div>
          <div className="grid grid-cols-3 gap-2">
            <Input aria-label="埋设集" type="number" min={1} placeholder="埋设集" value={plantedEp} onChange={(e) => setPlantedEp(e.target.value)} />
            <Input aria-label="预期回收集" type="number" min={1} placeholder="预期回收集" value={payoffEp} onChange={(e) => setPayoffEp(e.target.value)} />
            <Select items={FORESHADOW_STATUSES} value={threadStatus} onValueChange={(v) => v && setThreadStatus(v)}>
              <SelectTrigger><SelectValue placeholder="状态" /></SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {FORESHADOW_STATUSES.map((item) => (
                    <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
          <Button variant="secondary" onClick={handleSaveForeshadow}>保存伏笔</Button>
          <div className="space-y-1.5">
            {foreshadows.map((f) => (
              <div key={f.id} className="flex items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs">
                <div className="min-w-0 truncate">
                  <span className="font-mono text-muted-foreground">{f.threadCode}</span> {f.title}
                </div>
                <Badge variant={f.status === "PAID_OFF" ? "secondary" : "outline"}>
                  E{f.plantedEpisode}→E{f.expectedPayoffEpisode} · {f.status}
                </Badge>
              </div>
            ))}
          </div>
        </section>
      </div>

      <section className="space-y-3 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <div className="flex items-center gap-2">
          <EyeOff className="size-4 text-primary" />
          <h3 className="text-sm font-semibold">角色跨集知情权防穿越矩阵 ({epistemicStates.length})</h3>
        </div>
        <div className="grid gap-2 md:grid-cols-4">
          <Input aria-label="事实编码" placeholder="事实编码" value={factCode} onChange={(e) => setFactCode(e.target.value)} />
          <Input aria-label="角色资产ID" type="number" placeholder="角色资产 ID" value={charAssetId} onChange={(e) => setCharAssetId(e.target.value)} />
          <Input aria-label="泄露关键词" placeholder="泄露关键词(逗号分隔)" value={leakKeywords} onChange={(e) => setLeakKeywords(e.target.value)} />
          <Select
            items={KNOWLEDGE_MODES}
            value={knowledgeMode}
            onValueChange={(v) => v && setKnowledgeMode(v as typeof knowledgeMode)}
          >
            <SelectTrigger><SelectValue placeholder="知情模式" /></SelectTrigger>
            <SelectContent>
              <SelectGroup>
                {KNOWLEDGE_MODES.map((item) => (
                  <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>
                ))}
              </SelectGroup>
            </SelectContent>
          </Select>
        </div>
        <div className="grid gap-2 md:grid-cols-[1fr_120px_120px_auto]">
          <Input aria-label="事实陈述" placeholder="秘密事实陈述..." value={factStatement} onChange={(e) => setFactStatement(e.target.value)} />
          <Input aria-label="获知集号" type="number" min={1} placeholder="获知集" value={knownFromEp} onChange={(e) => setKnownFromEp(e.target.value)} />
          <Input aria-label="获知节拍" type="number" min={0} placeholder="获知拍" value={knownFromBeat} onChange={(e) => setKnownFromBeat(e.target.value)} />
          <Button variant="secondary" onClick={handleSaveEpistemic}>写入知情状态</Button>
        </div>
        <div className="grid gap-2 md:grid-cols-2">
          {epistemicStates.map((s) => (
            <div key={s.id} className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="flex items-center justify-between gap-2">
                <span className="font-medium">{s.characterName ?? `角色#${s.characterAssetId}`} · {s.factCode}</span>
                <Badge variant="outline">{s.knowledgeMode} (E{s.knownFromEpisode}/B{s.knownFromBeatOrder})</Badge>
              </div>
              <p className="mt-1 text-muted-foreground">{s.factStatement}</p>
              {s.leakKeywords.length > 0 && (
                <div className="mt-1 text-muted-foreground">禁用关键词：{s.leakKeywords.join("、")}</div>
              )}
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}
