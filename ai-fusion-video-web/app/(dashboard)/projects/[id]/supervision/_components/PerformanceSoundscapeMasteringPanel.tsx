"use client";

import { useCallback, useEffect, useState } from "react";
import { AudioLines, CheckCircle2, Disc3, Mic2, Music2, RefreshCw, ShieldAlert } from "lucide-react";
import { useRenderStatus } from "./useRenderStatus";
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
  supervisionPhase3aApi,
  type DialogueTrackView,
  type MasteredEpisodeJobView,
  type SoundscapeCueView,
} from "@/lib/api/supervision-phase3a";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  formatMsRange,
} from "@/lib/supervision-phase3a-helpers";

interface Props {
  projectId: number;
}

const DELIVERY_MODES = [
  { value: "ON_SCREEN_LIPSYNC", label: "ON_SCREEN_LIPSYNC（画内口型）" },
  { value: "INNER_MONOLOGUE_OS", label: "INNER_MONOLOGUE_OS（内心独白闭嘴）" },
  { value: "OFF_SCREEN_VO", label: "OFF_SCREEN_VO（画外旁白闭嘴）" },
  { value: "NON_VERBAL_BREATH", label: "NON_VERBAL_BREATH（呼吸微表情）" },
];

const CUE_CATEGORIES = [
  { value: "BGM", label: "BGM 情绪配乐" },
  { value: "SFX_IMPACT", label: "SFX 重击卡点" },
  { value: "SFX_WHOOSH", label: "SFX 转场呼啸" },
  { value: "SFX_AMBIENCE", label: "SFX 环境底噪" },
];

const SYNTH_PRESETS = [
  { value: "BGM_TENSE_PULSE", label: "紧张脉冲 BGM" },
  { value: "BGM_WARM_PAD", label: "温暖铺底 BGM" },
  { value: "SFX_IMPACT_HIT", label: "重击打击 SFX" },
  { value: "SFX_WHOOSH_SWISH", label: "呼啸转场 SFX" },
  { value: "AMBIENCE_RAIN_ROOM", label: "雨声室内底噪" },
];

const SUBTITLE_THEMES = [
  { value: "COMIC_CHARACTER_BADGE", label: "漫剧角色名牌色标" },
  { value: "CINEMATIC_CLEAN", label: "影院纯净字幕" },
  { value: "VERTICAL_DRAMA_HIGHLIGHT", label: "竖屏短剧高对比高亮" },
];

export function PerformanceSoundscapeMasteringPanel({ projectId }: Props) {
  const waitForRender = useRenderStatus(projectId);
  const [loading, setLoading] = useState(false);
  const [dialogues, setDialogues] = useState<DialogueTrackView[]>([]);
  const [cues, setCues] = useState<SoundscapeCueView[]>([]);
  const [jobs, setJobs] = useState<MasteredEpisodeJobView[]>([]);

  const [shotId, setShotId] = useState("");
  const [deliveryMode, setDeliveryMode] = useState<DialogueTrackView["deliveryMode"]>("ON_SCREEN_LIPSYNC");
  const [dialogueText, setDialogueText] = useState("");
  const [audioMediaId, setAudioMediaId] = useState("");
  const [videoMediaId, setVideoMediaId] = useState("");

  const [cueCode, setCueCode] = useState("");
  const [cueTitle, setCueTitle] = useState("");
  const [cueCategory, setCueCategory] = useState<SoundscapeCueView["category"]>("BGM");
  const [synthPreset, setSynthPreset] = useState("BGM_TENSE_PULSE");
  const [synthDur, setSynthDur] = useState("6");

  const [episodeId, setEpisodeId] = useState("");
  const [duckingEnabled, setDuckingEnabled] = useState(true);
  const [rendering, setRendering] = useState(false);
  const [subtitleTheme, setSubtitleTheme] = useState<"COMIC_CHARACTER_BADGE" | "CINEMATIC_CLEAN" | "VERTICAL_DRAMA_HIGHLIGHT">(
    "COMIC_CHARACTER_BADGE",
  );
  const [bgmCueId, setBgmCueId] = useState("");
  const [sfxCueId, setSfxCueId] = useState("");

  const loadAll = useCallback(async () => {
    try {
      setLoading(true);
      const [dlgList, cueList, jobList] = await Promise.all([
        supervisionPhase3aApi.listDialogues(projectId),
        supervisionPhase3aApi.searchCues(projectId),
        supervisionPhase3aApi.listMasterJobs(projectId),
      ]);
      setDialogues(dlgList);
      setCues(cueList);
      setJobs(jobList);
    } catch (error) {
      toastApiError(error, "加载表演与声景母带数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleRouteDialogue = async () => {
    const sid = Number(shotId);
    if (!sid) {
      toast.warning("请填写镜头 ID");
      return;
    }
    try {
      await supervisionPhase3aApi.routeDialogue(projectId, {
        shotId: sid,
        deliveryMode,
        dialogueText: dialogueText.trim() || undefined,
        dialogueAudioMediaId: audioMediaId.trim() || undefined,
        lipsyncVideoMediaId: videoMediaId.trim() || undefined,
      });
      toast.success("表演与口型路由已保存");
      await loadAll();
    } catch (error) {
      toastApiError(error, "保存对白表演路由失败");
    }
  };

  const handleVerifyLipsync = async (targetShotId: number) => {
    try {
      const verified = await supervisionPhase3aApi.verifyLipsync(projectId, { shotId: targetShotId });
      toast.success(verified.gatePassed ? `口型门禁通过（${verified.lipsyncAlignmentScore ?? 0}分）` : "检出口型/闭嘴风险");
      await loadAll();
    } catch (error) {
      toastApiError(error, "执行口型能量对齐校验失败");
    }
  };

  const handleRegisterSynthCue = async () => {
    if (!cueCode.trim() || !cueTitle.trim()) {
      toast.warning("请填写声景编码与标题");
      return;
    }
    try {
      await supervisionPhase3aApi.registerCue(projectId, {
        cueCode: cueCode.trim(),
        category: cueCategory,
        title: cueTitle.trim(),
        synthesizePreset: synthPreset,
        synthesizeDurationSec: Number(synthDur) || 6,
      });
      toast.success("已合成并入库受管声景音频");
      setCueCode("");
      setCueTitle("");
      await loadAll();
    } catch (error) {
      toastApiError(error, "注册声景素材失败");
    }
  };

  const handleSaveMix = async () => {
    const epId = Number(episodeId);
    if (!epId) {
      toast.warning("请填写分集 ID");
      return;
    }
    try {
      const bgmSegments = bgmCueId.trim()
        ? [{ cueId: Number(bgmCueId), startMs: 0, endMs: 12000, baseGainDb: -8, fadeInMs: 400, fadeOutMs: 600 }]
        : [];
      const sfxEvents = sfxCueId.trim()
        ? [{ cueId: Number(sfxCueId), triggerMs: 2500, gainDb: 0 }]
        : [];
      await supervisionPhase3aApi.upsertMixPlan(projectId, {
        episodeId: epId,
        bgmSegments,
        sfxEvents,
        duckingEnabled,
        duckingAttenuationDb: -10,
        targetLufs: -16,
        subtitleTheme,
      });
      toast.success("编排已保存，请重新冻版并签署");
    } catch (error) {
      toastApiError(error, "保存混音编排失败");
    }
  };

  const handleRender = async () => {
    try {
      setRendering(true);
      const job = await supervisionPhase3aApi.renderMastered(projectId, { episodeId: Number(episodeId) });
      setJobs((current) => [job, ...current]);
      toast.info(`母版已排队 #${job.renderJobId}`);
      const result = await waitForRender("MASTER", job.renderJobId);
      if (!result) {
        return;
      }
      if (result.status === "FAILED" || !result.qcPassed) {
        toast.error("母版未通过，请检查镜头和混音后重试");
      } else {
        toast.success("母版质检通过，可确认交付");
      }
      await loadAll();
    } catch (error) {
      toastApiError(error, "请检查母版作业状态");
    } finally {
      setRendering(false);
    }
  };

  const publish = async (job: MasteredEpisodeJobView) => {
    try {
      await supervisionPhase3aApi.publishMaster(projectId, job);
      toast.success("母版已交付");
    } catch (error) {
      toastApiError(error, "请核对质检结果和签署版本");
    }
  };

  return (
    <div className="space-y-6">
      <div className="grid gap-4 lg:grid-cols-2">
        <section className="space-y-3 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <Mic2 className="size-4 text-primary" />
              <h2 className="text-sm font-semibold">对白表演路由与口型门禁 ({dialogues.length})</h2>
            </div>
            <Button variant="outline" size="icon" aria-label="刷新声景母带" onClick={loadAll} disabled={loading}>
              <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            </Button>
          </div>
          <div className="grid grid-cols-2 gap-2">
            <Input aria-label="镜头ID" type="number" placeholder="镜头 ID" value={shotId} onChange={(e) => setShotId(e.target.value)} />
            <Select items={DELIVERY_MODES} value={deliveryMode} onValueChange={(v) => v && setDeliveryMode(v as typeof deliveryMode)}>
              <SelectTrigger><SelectValue placeholder="表演模式" /></SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {DELIVERY_MODES.map((m) => (
                    <SelectItem key={m.value} value={m.value}>{m.label}</SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
          <Input aria-label="台词文本" placeholder="台词文本..." value={dialogueText} onChange={(e) => setDialogueText(e.target.value)} />
          <div className="grid grid-cols-2 gap-2">
            <Input aria-label="对白音频ID" placeholder="对白音频 mediaId" value={audioMediaId} onChange={(e) => setAudioMediaId(e.target.value)} />
            <Input aria-label="口型视频ID" placeholder="待检视频 mediaId" value={videoMediaId} onChange={(e) => setVideoMediaId(e.target.value)} />
          </div>
          <Button variant="secondary" onClick={handleRouteDialogue}>保存表演路由</Button>

          <div className="space-y-1.5">
            {dialogues.map((d) => (
              <div key={d.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 p-2.5 text-xs">
                <div className="space-y-0.5 min-w-0">
                  <div className="font-medium">镜头 #{d.shotId} · {d.deliveryMode}</div>
                  <div className="text-muted-foreground">
                    发声区间 {formatMsRange(d.speechStartMs, d.speechEndMs)} · 对齐 {d.lipsyncAlignmentScore ?? "—"} 分
                  </div>
                </div>
                <div className="flex items-center gap-2">
                  <Badge variant={d.gatePassed ? "secondary" : "destructive"}>
                    {d.gatePassed ? "通过" : "待检/阻塞"}
                  </Badge>
                  <Button variant="outline" size="sm" onClick={() => handleVerifyLipsync(d.shotId)}>校验口型</Button>
                </div>
              </div>
            ))}
          </div>
        </section>

        <section className="space-y-3 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <div className="flex items-center gap-2">
            <Music2 className="size-4 text-primary" />
            <h2 className="text-sm font-semibold">受管 BGM / SFX 声景库 ({cues.length})</h2>
          </div>
          <div className="grid grid-cols-2 gap-2">
            <Input aria-label="声景编码" placeholder="编码 BGM_01" value={cueCode} onChange={(e) => setCueCode(e.target.value)} />
            <Input aria-label="声景标题" placeholder="标题" value={cueTitle} onChange={(e) => setCueTitle(e.target.value)} />
          </div>
          <div className="grid grid-cols-3 gap-2">
            <Select items={CUE_CATEGORIES} value={cueCategory} onValueChange={(v) => v && setCueCategory(v as typeof cueCategory)}>
              <SelectTrigger><SelectValue placeholder="类别" /></SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {CUE_CATEGORIES.map((c) => (
                    <SelectItem key={c.value} value={c.value}>{c.label}</SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
            <Select items={SYNTH_PRESETS} value={synthPreset} onValueChange={(v) => v && setSynthPreset(v)}>
              <SelectTrigger><SelectValue placeholder="合成预设" /></SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {SYNTH_PRESETS.map((p) => (
                    <SelectItem key={p.value} value={p.value}>{p.label}</SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
            <Input aria-label="时长秒" type="number" min={1} max={60} value={synthDur} onChange={(e) => setSynthDur(e.target.value)} />
          </div>
          <Button variant="secondary" onClick={handleRegisterSynthCue}>
            <AudioLines className="size-4" />合成并注册声景
          </Button>
          <div className="space-y-1.5">
            {cues.map((cue) => (
              <div key={cue.id} className="flex items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs">
                <span className="truncate">#{cue.id} {cue.cueCode} · {cue.title}</span>
                <Badge variant="outline">{cue.category} · {(cue.durationMs / 1000).toFixed(1)}s</Badge>
              </div>
            ))}
          </div>
        </section>
      </div>

      <section className="space-y-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <div className="flex items-center gap-2">
          <Disc3 className="size-4 text-primary" />
          <h3 className="text-base font-semibold">整集母版 · -16 LUFS</h3>
        </div>
        <div className="grid gap-3 md:grid-cols-4 items-end">
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label htmlFor="p3a-master-ep">分集 ID</Label>
            <Input id="p3a-master-ep" type="number" value={episodeId} onChange={(e) => setEpisodeId(e.target.value)} />
          </div>
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label htmlFor="p3a-bgm-id">BGM cueId</Label>
            <Input id="p3a-bgm-id" type="number" value={bgmCueId} onChange={(e) => setBgmCueId(e.target.value)} placeholder="可选" />
          </div>
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label htmlFor="p3a-sfx-id">SFX cueId</Label>
            <Input id="p3a-sfx-id" type="number" value={sfxCueId} onChange={(e) => setSfxCueId(e.target.value)} placeholder="可选" />
          </div>
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label>字幕主题</Label>
            <Select items={SUBTITLE_THEMES} value={subtitleTheme} onValueChange={(v) => v && setSubtitleTheme(v as typeof subtitleTheme)}>
              <SelectTrigger><SelectValue placeholder="字幕主题" /></SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {SUBTITLE_THEMES.map((t) => (
                    <SelectItem key={t.value} value={t.value}>{t.label}</SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <label className="flex items-center gap-2 text-xs text-muted-foreground">
            <input type="checkbox" checked={duckingEnabled} onChange={(e) => setDuckingEnabled(e.target.checked)} />
            启用人声优先平滑闪避（Dialogue Ducking -10dB）
          </label>
          <div className="flex gap-2">
            <Button variant="outline" onClick={handleSaveMix}>保存编排</Button>
            <Button disabled={rendering || !Number(episodeId)} onClick={handleRender}>渲染已签母版</Button>
          </div>
        </div>

        <div className="grid gap-2 md:grid-cols-2">
          {jobs.map((job) => {
            if (job.status !== "COMPLETED") {
              const state = job.status === "QUEUED" ? "排队中" : job.status === "RUNNING" ? "渲染中"
                : job.status === "FAILED" ? "渲染失败，请检查素材后重试" : "历史作业，需重新渲染";
              return <p key={job.id} className="text-sm">母版 #{job.id} · {state}</p>;
            }
            return (
              <div key={job.id} className="space-y-1 rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <span className="flex items-center gap-1.5 font-medium">
                    {job.qcPassed ? (
                      <CheckCircle2 className="size-3.5 text-primary" />
                    ) : (
                      <ShieldAlert className="size-3.5 text-destructive" />
                    )}
                    分集 #{job.episodeId} 母带 #{job.id}
                  </span>
                  <Badge variant={job.qcPassed ? "secondary" : "destructive"}>
                    {job.measuredLufs ?? "—"} LUFS · {job.qcPassed ? "质检通过" : "质检未通过"}
                  </Badge>
                </div>
                <div className="flex flex-wrap gap-3 text-muted-foreground">
                  <span>真峰值 {job.measuredTruePeakDb ?? "—"} dBTP</span>
                  <span>闪避窗 {job.duckingWindowsCount}</span>
                  <span>SFX {job.sfxMixedCount}</span>
                  <span>时长 {(job.durationMs / 1000).toFixed(1)}s</span>
                </div>
                {job.qcPassed && (
                  <Button variant="outline" onClick={() => publish(job)}>确认交付</Button>
                )}
              </div>
            );
          })}
        </div>
      </section>
    </div>
  );
}
