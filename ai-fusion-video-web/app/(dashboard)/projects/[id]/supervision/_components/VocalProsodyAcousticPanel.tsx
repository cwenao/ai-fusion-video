"use client";

import { useRenderStatus } from "./useRenderStatus";
import { useCallback, useEffect, useState } from "react";
import { CheckCircle2, Headphones, Mic2, RefreshCw, ShieldAlert } from "lucide-react";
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
  supervisionPhase4aApi,
  type ProsodyGateReport,
  type SceneAcousticRigView,
  type TableReadSessionView,
  type VocalActingScoreView,
} from "@/lib/api/supervision-phase4a";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  classifyProsodyEnergy,
  formatTurnTakingLabel,
} from "@/lib/supervision-phase4a-helpers";

interface Props {
  projectId: number;
}

const TURN_MODES = [
  { value: "SEQUENTIAL", label: "顺序衔接 SEQUENTIAL" },
  { value: "OVERLAP_INTERRUPT", label: "情绪抢白 OVERLAP_INTERRUPT" },
  { value: "TENSION_SILENCE", label: "压迫留白 TENSION_SILENCE" },
];

const NON_VERBAL_ITEMS = [
  { value: "NONE", label: "无副歌" },
  { value: "COLD_LAUGH", label: "冷笑" },
  { value: "GASP", label: "倒吸气" },
  { value: "HIT_GRUNT", label: "闷哼" },
  { value: "SIGH", label: "叹息" },
];

const SPACE_PRESETS = [
  { value: "DRY_STUDIO", label: "干声棚 DRY_STUDIO" },
  { value: "SMALL_ROOM", label: "小房间 SMALL_ROOM" },
  { value: "GRAND_HALL", label: "大厅混响 GRAND_HALL" },
  { value: "CAVE_ECHO", label: "山洞回声 CAVE_ECHO" },
  { value: "INNER_OS_ETHEREAL", label: "内心独白 INNER_OS_ETHEREAL" },
  { value: "TELEPATHY_BANDPASS", label: "传音带通 TELEPATHY_BANDPASS" },
  { value: "OUTDOOR_OPEN", label: "开阔室外 OUTDOOR_OPEN" },
];

export function VocalProsodyAcousticPanel({ projectId }: Props) {
  const waitForRender = useRenderStatus(projectId);
  const [loading, setLoading] = useState(false);
  const [scores, setScores] = useState<VocalActingScoreView[]>([]);
  const [rigs, setRigs] = useState<SceneAcousticRigView[]>([]);
  const [gateReport, setGateReport] = useState<ProsodyGateReport | null>(null);
  const [session, setSession] = useState<TableReadSessionView | null>(null);

  const [episodeId, setEpisodeId] = useState("");
  const [shotId, setShotId] = useState("");
  const [lineIndex, setLineIndex] = useState("0");
  const [dialogueText, setDialogueText] = useState("");
  const [emotionTag, setEmotionTag] = useState("RAGE");
  const [arousalLevel, setArousalLevel] = useState("0.85");
  const [paceMultiplier, setPaceMultiplier] = useState("1.10");
  const [nonVerbalCue, setNonVerbalCue] = useState<"NONE" | "COLD_LAUGH" | "GASP" | "HIT_GRUNT" | "SIGH">("NONE");
  const [turnMode, setTurnMode] = useState<"SEQUENTIAL" | "OVERLAP_INTERRUPT" | "TENSION_SILENCE">("OVERLAP_INTERRUPT");
  const [offsetMs, setOffsetMs] = useState("-250");
  const [srcAudioId, setSrcAudioId] = useState("");

  const [sceneId, setSceneId] = useState("");
  const [spacePreset, setSpacePreset] = useState<SceneAcousticRigView["spacePreset"]>("GRAND_HALL");
  const [reverbWet, setReverbWet] = useState("0.55");
  const [hpHz, setHpHz] = useState("100");
  const [lpHz, setLpHz] = useState("12000");

  const loadAll = useCallback(async () => {
    try {
      setLoading(true);
      const ep = Number(episodeId) || undefined;
      const [scoreList, rigList] = await Promise.all([
        supervisionPhase4aApi.listVocalScores(projectId, ep),
        supervisionPhase4aApi.listAcousticRigs(projectId),
      ]);
      setScores(scoreList);
      setRigs(rigList);
      if (ep) {
        const s = await supervisionPhase4aApi.getTableRead(projectId, ep);
        setSession(s);
      }
    } catch (error) {
      toastApiError(error, "加载对白表演谱失败");
    } finally {
      setLoading(false);
    }
  }, [projectId, episodeId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleSaveScore = async () => {
    const ep = Number(episodeId);
    const sh = Number(shotId);
    if (!ep || !sh || !dialogueText.trim()) {
      toast.warning("请填写分集 ID、镜头 ID 和台词文本");
      return;
    }
    try {
      setLoading(true);
      await supervisionPhase4aApi.upsertVocalScore(projectId, {
        episodeId: ep,
        shotId: sh,
        lineIndex: Number(lineIndex) || 0,
        dialogueText: dialogueText.trim(),
        emotionTag: emotionTag.trim(),
        arousalLevel: Number(arousalLevel),
        paceMultiplier: Number(paceMultiplier),
        nonVerbalCue,
        turnTakingMode: turnMode,
        transitionOffsetMs: Number(offsetMs) || 0,
        sourceAudioMediaId: srcAudioId.trim() || undefined,
      });
      toast.success("已保存对白表演谱并重置门禁");
      await loadAll();
    } catch (error) {
      toastApiError(error, "保存对白表演谱失败");
    } finally {
      setLoading(false);
    }
  };

  const handleSaveAcousticRig = async () => {
    const sc = Number(sceneId);
    if (!sc) {
      toast.warning("请填写场次 ID");
      return;
    }
    try {
      setLoading(true);
      await supervisionPhase4aApi.upsertAcousticRig(projectId, {
        sceneId: sc,
        spacePreset,
        reverbWetRatio: Number(reverbWet),
        highpassHz: Number(hpHz),
        lowpassHz: Number(lpHz),
      });
      toast.success("已更新场次声学空间预设");
      await loadAll();
    } catch (error) {
      toastApiError(error, "保存声学空间配置失败");
    } finally {
      setLoading(false);
    }
  };

  const handleRunGate = async () => {
    const ep = Number(episodeId) || undefined;
    const sh = Number(shotId) || undefined;
    if (!ep && !sh) {
      toast.warning("请先填写分集 ID 或镜头 ID");
      return;
    }
    try {
      setLoading(true);
      const report = await supervisionPhase4aApi.runProsodyGate(projectId, { episodeId: ep, shotId: sh });
      setGateReport(report);
      await loadAll();
    } catch (error) {
      toastApiError(error, "执行情绪能量对齐门禁失败");
    } finally {
      setLoading(false);
    }
  };

  const handleRenderTableRead = async () => {
    const ep = Number(episodeId);
    if (!ep) {
      toast.warning("请先填写分集 ID");
      return;
    }
    try {
      setLoading(true);
      const res = await supervisionPhase4aApi.renderTableRead(projectId, { episodeId: ep });
      toast.info("听审已排队");
      const job = await waitForRender("TABLE_READ", res.renderJobId);
      if (!job) {
        return;
      }
      if (job.status === "FAILED") {
        toast.error("听审合成失败，请检查音轨后重试");
        return;
      }
      setSession(await supervisionPhase4aApi.getTableRead(projectId, ep));
      toast.success("听审音轨已生成");
    } catch (error) {
      toastApiError(error, "渲染 Table Read 失败");
    } finally {
      setLoading(false);
    }
  };

  const handleApprove = async () => {
    const ep = Number(episodeId);
    if (!ep) {
      toast.warning("请先填写分集 ID");
      return;
    }
    try {
      setLoading(true);
      const res = await supervisionPhase4aApi.approveTableRead(projectId, {
        episodeId: ep,
        action: "APPROVE",
        note: "总导演审核确认对白节奏锁稿",
      });
      setSession(res);
      toast.success("已锁稿整集对白 Table Read 节奏");
    } catch (error) {
      toastApiError(error, "审批锁稿失败");
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <div className="flex items-center gap-2">
          <Mic2 className="size-4 text-primary" />
          <span className="font-medium">可执行对白表演谱与声学空间一致性引擎</span>
          <Badge variant="outline">{scores.length} 句台词</Badge>
          <Badge variant="secondary">{rigs.length} 场声学配置</Badge>
        </div>
        <Button variant="outline" onClick={loadAll} disabled={loading}>
          <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
          刷新
        </Button>
      </div>

      <div className="grid gap-4 lg:grid-cols-2">
        <section className="space-y-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <h3 className="text-sm font-semibold">对白表演谱与抢白接力</h3>
          <div className="grid gap-3 sm:grid-cols-3">
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-voc-ep">分集 ID</Label>
              <Input id="p4a-voc-ep" value={episodeId} onChange={(e) => setEpisodeId(e.target.value)} placeholder="分集 ID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-voc-shot">镜头 ID</Label>
              <Input id="p4a-voc-shot" value={shotId} onChange={(e) => setShotId(e.target.value)} placeholder="镜头 ID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-voc-idx">台词序号</Label>
              <Input id="p4a-voc-idx" value={lineIndex} onChange={(e) => setLineIndex(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2 sm:col-span-3">
              <Label htmlFor="p4a-voc-text">台词文本</Label>
              <Textarea id="p4a-voc-text" rows={2} value={dialogueText} onChange={(e) => setDialogueText(e.target.value)} placeholder="输入台词..." />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-voc-emo">情绪标签</Label>
              <Input id="p4a-voc-emo" value={emotionTag} onChange={(e) => setEmotionTag(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-voc-arousal">唤醒度 (0-1)</Label>
              <Input id="p4a-voc-arousal" value={arousalLevel} onChange={(e) => setArousalLevel(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-voc-pace">语速 (0.75-1.35)</Label>
              <Input id="p4a-voc-pace" value={paceMultiplier} onChange={(e) => setPaceMultiplier(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label>非语言副歌</Label>
              <Select items={NON_VERBAL_ITEMS} value={nonVerbalCue} onValueChange={(v) => setNonVerbalCue(v as typeof nonVerbalCue)}>
                <SelectTrigger className="w-full"><SelectValue placeholder="副歌" /></SelectTrigger>
                <SelectContent><SelectGroup>{NON_VERBAL_ITEMS.map((i) => <SelectItem key={i.value} value={i.value}>{i.label}</SelectItem>)}</SelectGroup></SelectContent>
              </Select>
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label>接力模式</Label>
              <Select items={TURN_MODES} value={turnMode} onValueChange={(v) => setTurnMode(v as typeof turnMode)}>
                <SelectTrigger className="w-full"><SelectValue placeholder="接力模式" /></SelectTrigger>
                <SelectContent><SelectGroup>{TURN_MODES.map((i) => <SelectItem key={i.value} value={i.value}>{i.label}</SelectItem>)}</SelectGroup></SelectContent>
              </Select>
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-voc-offset">衔接偏移 (ms)</Label>
              <Input id="p4a-voc-offset" value={offsetMs} onChange={(e) => setOffsetMs(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2 sm:col-span-3">
              <Label htmlFor="p4a-voc-src">源音频 Media ID</Label>
              <Input id="p4a-voc-src" value={srcAudioId} onChange={(e) => setSrcAudioId(e.target.value)} placeholder="托管音频 UUID" />
            </div>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button onClick={handleSaveScore} disabled={loading}>保存表演谱</Button>
            <Button variant="outline" onClick={handleRunGate} disabled={loading}>情绪能量门禁</Button>
          </div>
        </section>

        <section className="space-y-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <h3 className="flex items-center gap-2 text-sm font-semibold">
            <Headphones className="size-4 text-primary" />
            场次声学空间与 Table Read 母带
          </h3>
          <div className="grid gap-3 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-aco-scene">场次 ID</Label>
              <Input id="p4a-aco-scene" value={sceneId} onChange={(e) => setSceneId(e.target.value)} placeholder="分镜或剧本场次 ID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label>声学预设</Label>
              <Select items={SPACE_PRESETS} value={spacePreset} onValueChange={(v) => setSpacePreset(v as typeof spacePreset)}>
                <SelectTrigger className="w-full"><SelectValue placeholder="空间预设" /></SelectTrigger>
                <SelectContent><SelectGroup>{SPACE_PRESETS.map((i) => <SelectItem key={i.value} value={i.value}>{i.label}</SelectItem>)}</SelectGroup></SelectContent>
              </Select>
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-aco-wet">混响干湿比 (0-1)</Label>
              <Input id="p4a-aco-wet" value={reverbWet} onChange={(e) => setReverbWet(e.target.value)} />
            </div>
            <div className="grid grid-cols-2 gap-2">
              <div className="flex min-w-0 flex-col gap-2">
                <Label htmlFor="p4a-aco-hp">高通 Hz</Label>
                <Input id="p4a-aco-hp" value={hpHz} onChange={(e) => setHpHz(e.target.value)} />
              </div>
              <div className="flex min-w-0 flex-col gap-2">
                <Label htmlFor="p4a-aco-lp">低通 Hz</Label>
                <Input id="p4a-aco-lp" value={lpHz} onChange={(e) => setLpHz(e.target.value)} />
              </div>
            </div>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button onClick={handleSaveAcousticRig} disabled={loading}>保存声学空间</Button>
            <Button variant="secondary" onClick={handleRenderTableRead} disabled={loading}>渲染整集 Table Read</Button>
            <Button variant="outline" onClick={handleApprove} disabled={loading}>审批锁稿节奏</Button>
          </div>

          {session && (
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="flex flex-wrap items-center gap-2 font-medium">
                {session.gatePassed ? (
                  <CheckCircle2 className="size-4 text-emerald-500" />
                ) : (
                  <ShieldAlert className="size-4 text-destructive" />
                )}
                <span>时长 {session.totalDurationMs}ms · {session.lineCount} 句 · 抢白 {session.overlapInterruptCount} 处</span>
                <Badge variant={session.humanApproved ? "secondary" : "outline"}>
                  {session.humanApproved ? "已锁稿" : "待审批"}
                </Badge>
              </div>
              <p className="mt-1 text-muted-foreground">
                音频 Media ID：{session.renderedAudioMediaId ?? "—"} · 预览视频：{session.renderedVideoMediaId ?? "—"}
              </p>
            </div>
          )}

          {gateReport && (
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="font-medium">
                门禁结果：{gateReport.checkedCount} 句 · 错位 {gateReport.mismatchCount} 句
              </div>
            </div>
          )}
        </section>
      </div>

      {scores.length > 0 && (
        <section className="space-y-2 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <h3 className="text-sm font-semibold">台词表演谱一览</h3>
          <div className="space-y-2">
            {scores.slice(0, 8).map((item) => {
              const energy = classifyProsodyEnergy(item.arousalLevel, item.measuredRmsDb, item.measuredDynamicRangeDb);
              return (
                <div key={item.id} className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
                  <div className="flex flex-wrap items-center gap-2">
                    <Badge variant="outline">镜 {item.shotId} #{item.lineIndex}</Badge>
                    <Badge variant="secondary">{item.emotionTag}</Badge>
                    <Badge variant={energy.status === "PASS" ? "secondary" : energy.status === "MISMATCH" ? "destructive" : "outline"}>
                      {energy.label}
                    </Badge>
                    <span className="text-muted-foreground">
                      {formatTurnTakingLabel(item.turnTakingMode, item.transitionOffsetMs)}
                    </span>
                  </div>
                  <p className="mt-1">{item.dialogueText}</p>
                  {item.mismatchDiagnosis && (
                    <p className="mt-1 text-destructive">{item.mismatchDiagnosis}</p>
                  )}
                </div>
              );
            })}
          </div>
        </section>
      )}
    </div>
  );
}
