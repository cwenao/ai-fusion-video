"use client";

import { useCallback, useEffect, useState } from "react";
import {
  CheckCircle2,
  Film,
  Mic,
  Play,
  RefreshCw,
  Replace,
  Volume2,
} from "lucide-react";
import { useRenderStatus } from "./useRenderStatus";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { resolveMediaUrl } from "@/lib/api/client";
import { accessMedia } from "@/lib/api/media";
import {
  supervisionPhase2aApi,
  type DialogueAudioView,
  type PreVideoReadinessView,
  type TimelineManifestView,
  type VoiceCastView,
} from "@/lib/api/supervision-phase2a";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  formatSecondsClock,
  resolveLocalTimecodeEntry,
} from "@/lib/supervision-phase2a-helpers";

interface Props {
  projectId: number;
}

export function AnimaticTimelinePanel({ projectId }: Props) {
  const waitForRender = useRenderStatus(projectId);
  const [loading, setLoading] = useState(false);
  const [voiceCasts, setVoiceCasts] = useState<VoiceCastView[]>([]);
  const [dialogueAudios, setDialogueAudios] = useState<DialogueAudioView[]>([]);
  const [manifests, setManifests] = useState<TimelineManifestView[]>([]);
  const [selectedManifest, setSelectedManifest] = useState<TimelineManifestView | null>(null);
  const [readiness, setReadiness] = useState<PreVideoReadinessView | null>(null);

  // 音色绑定表单
  const [castCharId, setCastCharId] = useState("");
  const [voiceCode, setVoiceCode] = useState("zh_male_calm_01");
  const [voiceName, setVoiceName] = useState("沉稳男主音");
  const [speechRate, setSpeechRate] = useState("1.0");

  // Animatic 与粗剪操作
  const [renderSceneId, setRenderSceneId] = useState("");
  const [renderEpisodeId, setRenderEpisodeId] = useState("");
  const [renderingAnimatic, setRenderingAnimatic] = useState(false);
  const [renderingRoughCut, setRenderingRoughCut] = useState(false);

  // 单镜热替换
  const [swapShotId, setSwapShotId] = useState("");
  const [swapMediaId, setSwapMediaId] = useState("");
  const [swapping, setSwapping] = useState(false);

  // 播放器状态与时间码实时反查
  const [playerMode, setPlayerMode] = useState<"ANIMATIC" | "ROUGH_CUT">("ROUGH_CUT");
  const [videoSrc, setVideoSrc] = useState<string | null>(null);
  const [currentTimeSec, setCurrentTimeSec] = useState(0);

  const loadData = useCallback(async () => {
    try {
      setLoading(true);
      const [casts, dialogues, manifestList] = await Promise.all([
        supervisionPhase2aApi.listVoiceCasts(projectId),
        supervisionPhase2aApi.listDialogueAudios(projectId),
        supervisionPhase2aApi.listTimelineManifests(projectId),
      ]);
      setVoiceCasts(casts);
      setDialogueAudios(dialogues);
      setManifests(manifestList);
      setSelectedManifest((prev) => {
        if (prev) {
          return manifestList.find((m) => m.id === prev.id) ?? manifestList[0] ?? null;
        }
        return manifestList[0] ?? null;
      });
    } catch (error) {
      toastApiError(error, "加载音色与多轨粗剪时间线失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  useEffect(() => {
    let cancelled = false;
    const syncPlayerAndReadiness = async () => {
      setVideoSrc(null);
      if (!selectedManifest) {
        setReadiness(null);
        return;
      }
      try {
        const ready = await supervisionPhase2aApi.getPreVideoReadiness(projectId, {
          episodeId: selectedManifest.episodeId ?? undefined,
          sceneId: selectedManifest.sceneId ?? undefined,
        });
        if (!cancelled) {
          setReadiness(ready);
        }
      } catch {
        // 忽略局部状态读取错误
      }

      const activeMediaId =
        playerMode === "ANIMATIC"
          ? selectedManifest.animaticMediaId
          : selectedManifest.roughCutMediaId ?? selectedManifest.animaticMediaId;
      if (!activeMediaId) {
        return;
      }
      try {
        const access = await accessMedia(activeMediaId);
        if (!cancelled) {
          setVideoSrc(resolveMediaUrl(access.url) ?? null);
        }
      } catch {
        // 保留媒体 ID 展示
      }
    };
    void syncPlayerAndReadiness();
    return () => {
      cancelled = true;
    };
  }, [projectId, selectedManifest, playerMode]);

  const handleSaveVoiceCast = async () => {
    const parsedCharId = Number(castCharId);
    if (!parsedCharId || !voiceCode.trim()) {
      toast.warning("请填写角色资产 ID 与音色编码");
      return;
    }
    try {
      await supervisionPhase2aApi.upsertVoiceCast(projectId, {
        characterAssetId: parsedCharId,
        voiceCode: voiceCode.trim(),
        voiceName: voiceName.trim() || undefined,
        speechRate: Number(speechRate) || 1.0,
      });
      toast.success("角色音色锚点已保存");
      await loadData();
    } catch (error) {
      toastApiError(error, "保存角色音色锚点失败");
    }
  };

  const handleRenderAnimatic = async (submitMilestoneLock: boolean) => {
    const mId = selectedManifest?.id;
    const epId = Number(renderEpisodeId) || selectedManifest?.episodeId || undefined;
    const scId = Number(renderSceneId) || selectedManifest?.sceneId || undefined;
    if (!mId && !epId && !scId) {
      toast.warning("请选择已有时间线，或填写场次/分集 ID");
      return;
    }
    try {
      setRenderingAnimatic(true);
      const res = await supervisionPhase2aApi.renderAnimatic(projectId, {
        manifestId: mId,
        episodeId: epId,
        sceneId: scId,
        submitMilestoneLock,
      });
      toast.info(`预演已排队 #${res.renderJobId}`);
      const result = await waitForRender("ANIMATIC_2D", res.renderJobId);
      if (!result) {
        return;
      }
      if (result.status === "FAILED") {
        toast.error("预演失败，请检查时间线素材后重试");
        return;
      }
      setPlayerMode("ANIMATIC");
      toast.success(submitMilestoneLock ? "预演完成，已提交锁稿审批" : "预演完成");
      await loadData();
    } catch (error) {
      toastApiError(error, "2D Animatic 合成失败");
    } finally {
      setRenderingAnimatic(false);
    }
  };

  const handleRenderRoughCut = async () => {
    if (!selectedManifest) {
      toast.warning("请先选择一个多轨时间线清单");
      return;
    }
    try {
      setRenderingRoughCut(true);
      const res = await supervisionPhase2aApi.renderRoughCut(projectId, {
        manifestId: selectedManifest.id,
      });
      toast.info(`粗剪已排队 #${res.renderJobId}`);
      const result = await waitForRender("ROUGH_CUT", res.renderJobId);
      if (!result) {
        return;
      }
      if (result.status === "FAILED") {
        toast.error("粗剪失败，请检查时间线素材后重试");
        return;
      }
      setPlayerMode("ROUGH_CUT");
      toast.success(`多轨粗剪成片渲染完成（${res.totalDurationSec.toFixed(1)}s，${res.clipCount} 镜）`);
      await loadData();
    } catch (error) {
      toastApiError(error, "渲染多轨粗剪失败");
    } finally {
      setRenderingRoughCut(false);
    }
  };

  const handleHotSwap = async () => {
    const parsedShotId = Number(swapShotId);
    if (!parsedShotId || !swapMediaId.trim()) {
      toast.warning("请填写待替换分镜 shotId 与新成片托管 mediaResourceId");
      return;
    }
    try {
      setSwapping(true);
      const res = await supervisionPhase2aApi.hotSwapShot(projectId, {
        episodeId: selectedManifest?.episodeId ?? undefined,
        shotId: parsedShotId,
        newMediaId: swapMediaId.trim(),
      });
      setSelectedManifest(res.manifest);
      toast.success(`镜头 #${res.shotId} 已无损热替换，原 J/L-Cut 音轨保持不变，请重渲染粗剪`);
      await loadData();
    } catch (error) {
      toastApiError(error, "单镜热替换失败");
    } finally {
      setSwapping(false);
    }
  };

  const activeTimecode = selectedManifest
    ? resolveLocalTimecodeEntry(selectedManifest.timecodeMap, currentTimeSec)
    : null;

  return (
    <div className="space-y-6">
      {/* 1. 角色音色锚点与台词时长锁 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h3 className="text-base font-semibold flex items-center gap-2">
              <Mic className="size-4 text-primary" />
              角色音色锚点与台词时长锁（音色 {voiceCasts.length} · 实测台词 {dialogueAudios.length} 条）
            </h3>
            <p className="text-xs text-muted-foreground">
              先以音色与实测配音时长锁死表演节奏，再合成低成本 2D Animatic 锁稿放行 H3 生视频。
            </p>
          </div>
          <Button variant="outline" onClick={loadData} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新时间线
          </Button>
        </div>

        <div className="grid gap-3 md:grid-cols-5 items-end">
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="vc-char-id">角色资产 ID</Label>
            <Input id="vc-char-id" value={castCharId} onChange={(e) => setCastCharId(e.target.value)} placeholder="如 101" />
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="vc-code">音色编码</Label>
            <Input id="vc-code" value={voiceCode} onChange={(e) => setVoiceCode(e.target.value)} />
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="vc-name">音色名称</Label>
            <Input id="vc-name" value={voiceName} onChange={(e) => setVoiceName(e.target.value)} />
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="vc-rate">语速倍率</Label>
            <Input id="vc-rate" type="number" step="0.1" min="0.5" max="2.0" value={speechRate} onChange={(e) => setSpeechRate(e.target.value)} />
          </div>
          <Button variant="outline" onClick={handleSaveVoiceCast}>绑定音色锚点</Button>
        </div>

        {voiceCasts.length > 0 && (
          <div className="flex flex-wrap gap-2">
            {voiceCasts.map((vc) => (
              <Badge key={vc.id} variant="secondary">
                <Volume2 className="size-3 mr-1" />
                {vc.characterName ?? `角色#${vc.characterAssetId}`} · {vc.voiceName} ({vc.speechRate}x)
              </Badge>
            ))}
          </div>
        )}
      </div>

      {/* 2. 2D Animatic 预演锁稿与多轨粗剪审片播放器 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h3 className="text-base font-semibold flex items-center gap-2">
              <Film className="size-4 text-primary" />
              2D Animatic 预演与整集多轨粗剪审片台
            </h3>
            <div className="mt-1 flex flex-wrap items-center gap-2 text-xs">
              <Badge variant={readiness?.animaticApproved ? "default" : "outline"}>
                {readiness?.animaticApproved ? (
                  <span className="flex items-center gap-1">
                    <CheckCircle2 className="size-3" />
                    Animatic 已锁稿放行
                  </span>
                ) : (
                  "Animatic 待锁稿"
                )}
              </Badge>
              {selectedManifest?.roughCutStale && (
                <Badge variant="secondary">粗剪待重渲染</Badge>
              )}
              {selectedManifest && (
                <span className="text-muted-foreground">
                  总时长 {formatSecondsClock(selectedManifest.totalDurationSec)} · v{selectedManifest.version}
                </span>
              )}
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <Input
              className="w-24"
              value={renderEpisodeId}
              onChange={(e) => setRenderEpisodeId(e.target.value)}
              placeholder="分集 ID"
              aria-label="分集 ID"
            />
            <Input
              className="w-24"
              value={renderSceneId}
              onChange={(e) => setRenderSceneId(e.target.value)}
              placeholder="场次 ID"
              aria-label="场次 ID"
            />
            <Button variant="outline" disabled={renderingAnimatic} onClick={() => handleRenderAnimatic(true)}>
              {renderingAnimatic ? "合成中..." : "合成 Animatic 并锁稿"}
            </Button>
            <Button disabled={renderingRoughCut || !selectedManifest} onClick={handleRenderRoughCut}>
              <Play className="size-4" />
              {renderingRoughCut ? "渲染中..." : "渲染多轨粗剪"}
            </Button>
          </div>
        </div>

        {/* 清单选择与单镜热替换 */}
        <div className="grid gap-4 lg:grid-cols-3">
          <div className="space-y-3">
            <div className="text-xs font-medium text-muted-foreground">时间线清单（{manifests.length}）</div>
            {manifests.length === 0 ? (
              <div className="rounded-lg border border-border/20 bg-background/70 p-4 text-xs text-muted-foreground">
                暂无时间线清单，可输入场次/分集 ID 直接合成 2D Animatic 自动构建。
              </div>
            ) : (
              <div className="space-y-2">
                {manifests.map((m) => (
                  <button
                    key={m.id}
                    type="button"
                    onClick={() => {
                      setSelectedManifest(m);
                      setCurrentTimeSec(0);
                    }}
                    className={`w-full text-left rounded-lg border p-3 text-xs transition-colors space-y-1 ${
                      selectedManifest?.id === m.id
                        ? "border-primary bg-background/90 shadow-sm"
                        : "border-border/20 bg-background/70 hover:border-border/50"
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-medium">{m.title}</span>
                      <Badge variant="outline">{m.scopeKey}</Badge>
                    </div>
                    <div className="text-muted-foreground">
                      {m.videoClips.length} 镜 · {formatSecondsClock(m.totalDurationSec)}
                    </div>
                  </button>
                ))}
              </div>
            )}

            <div className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-2">
              <div className="text-xs font-medium flex items-center gap-1.5">
                <Replace className="size-3.5 text-primary" />
                单镜无损热替换（保留 J/L-Cut 音轨）
              </div>
              <Input value={swapShotId} onChange={(e) => setSwapShotId(e.target.value)} placeholder="分镜 shotId" />
              <Input value={swapMediaId} onChange={(e) => setSwapMediaId(e.target.value)} placeholder="新成片托管 mediaResourceId" />
              <Button variant="outline" disabled={swapping} onClick={handleHotSwap}>
                {swapping ? "替换中..." : "执行单镜热替换"}
              </Button>
            </div>
          </div>

          {/* 审片播放器 + 总时间码实时反显 */}
          <div className="lg:col-span-2 rounded-lg border border-border/20 bg-background/70 p-4 space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <Button
                  variant={playerMode === "ROUGH_CUT" ? "default" : "outline"}
                  size="sm"
                  onClick={() => setPlayerMode("ROUGH_CUT")}
                >
                  多轨粗剪成片
                </Button>
                <Button
                  variant={playerMode === "ANIMATIC" ? "default" : "outline"}
                  size="sm"
                  onClick={() => setPlayerMode("ANIMATIC")}
                >
                  2D Animatic 预演
                </Button>
              </div>
              <div className="text-xs font-mono">
                当前时间码 {formatSecondsClock(currentTimeSec)}
                {activeTimecode && (
                  <span className="ml-2 text-primary">
                    → 场次 #{activeTimecode.entry.sceneId ?? "—"} · 镜头 {activeTimecode.entry.shotNumber ?? `#${activeTimecode.entry.shotId}`}
                    （镜内 +{activeTimecode.relativeOffsetSec.toFixed(2)}s · {activeTimecode.entry.transitionMode ?? "CUT"}）
                  </span>
                )}
              </div>
            </div>

            {videoSrc ? (
              <video
                key={videoSrc}
                src={videoSrc}
                controls
                onTimeUpdate={(e) => setCurrentTimeSec(e.currentTarget.currentTime)}
                className="w-full rounded-lg border border-border/20 bg-black max-h-80"
              />
            ) : (
              <div className="rounded-lg border border-border/20 py-14 text-center text-xs text-muted-foreground">
                当前时间线尚未渲染可播放成片，点击上方按钮即可调用 FFmpeg 合成。
              </div>
            )}

            {/* 时间轴轨道条与点击跳转 */}
            {selectedManifest && selectedManifest.timecodeMap.length > 0 && (
              <div className="space-y-2">
                <div className="text-xs text-muted-foreground">时间码反查轨道条（拖动或点击任意镜头定位）</div>
                <input
                  type="range"
                  min={0}
                  max={Math.max(0.1, selectedManifest.totalDurationSec)}
                  step={0.1}
                  value={currentTimeSec}
                  onChange={(e) => setCurrentTimeSec(Number(e.target.value))}
                  aria-label="总时间码进度条"
                  className="w-full accent-primary"
                />
                <div className="flex flex-wrap gap-1.5">
                  {selectedManifest.timecodeMap.map((entry) => {
                    const isActive = activeTimecode?.entry.clipIndex === entry.clipIndex;
                    return (
                      <button
                        key={`${entry.clipIndex}-${entry.shotId}`}
                        type="button"
                        onClick={() => setCurrentTimeSec(entry.startSec + 0.05)}
                        className={`rounded-lg border px-2.5 py-1.5 text-xs transition-colors ${
                          isActive
                            ? "border-primary bg-primary/10 font-medium"
                            : "border-border/20 hover:border-border/50"
                        }`}
                      >
                        {entry.shotNumber ?? `S${entry.shotId}`} · {entry.startSec.toFixed(1)}s–{entry.endSec.toFixed(1)}s
                      </button>
                    );
                  })}
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
