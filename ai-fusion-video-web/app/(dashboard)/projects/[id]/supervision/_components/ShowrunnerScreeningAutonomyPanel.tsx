"use client";

import { useCallback, useEffect, useState } from "react";
import { SafeImage } from "@/components/media/managed-image";
import { ManagedVideo } from "@/components/media/managed-video";
import { managedPreviewReference } from "@/lib/supervision-media";
import { Clapperboard, Loader2, RefreshCw, ShieldAlert, SlidersHorizontal } from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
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
  supervisionPhase3bApi,
  type AutonomyProfileMode,
  type ScreeningActionType,
  type ScreeningWorkspaceView,
  type TasteCalibrationPack,
  type TasteDimension,
  type TasteOverrideType,
} from "@/lib/api/supervision-phase3b";
import { getMediaResource, type ManagedMedia } from "@/lib/api/media";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  AUTONOMY_VERDICT_META,
  formatEpisodeTimecode,
  screeningCandidateMediaId,
  SHOT_TIER_META,
} from "@/lib/supervision-phase3b-helpers";

function CandidatePreview({ source }: { source: string }) {
  const [kind, setKind] = useState<ManagedMedia["content"]["kind"] | "FAILED">();
  useEffect(() => {
    let current = true;
    void getMediaResource(source).then((resource) => {
      if (current) {
        setKind(resource.content.kind);
      }
    }).catch(() => {
      if (current) {
        setKind("FAILED");
      }
    });
    return () => {
      current = false;
    };
  }, [source]);

  if (kind === "VIDEO") {
    return <ManagedVideo controls playsInline preload="metadata" src={source} className="size-full object-contain" />;
  }
  if (kind === "IMAGE") {
    return <SafeImage src={source} alt="候选比对预览" className="size-full object-contain" />;
  }
  return (
    <span role="status" className="flex size-full items-center justify-center text-sm text-muted-foreground">
      {!kind ? "正在加载候选预览…" : kind === "FAILED" ? "候选预览加载失败，请刷新重试" : "该素材不支持预览"}
    </span>
  );
}

interface Props {
  projectId: number;
}

const MODE_ITEMS = [
  { value: "CONSERVATIVE", label: "保守模式（严守人工）" },
  { value: "BALANCED_SHOWRUNNER", label: "平衡总导演模式" },
  { value: "OVERNIGHT_AUTOPILOT", label: "夜间无人值守模式" },
  { value: "CUSTOM", label: "自定义阈值" },
];

const ACTION_ITEMS = [
  { value: "ROUTE_REPAIR", label: "一键派发 L1/L2/L3 返修处方" },
  { value: "CALIBRATE_TASTE", label: "仅记录 VLM 审美校准样本" },
  { value: "BATCH_SIGN_OFF_RANGE", label: "放行该时间码对应镜头" },
];

const TASTE_OVERRIDE_ITEMS = [
  { value: "REJECT_FALSE_PASS", label: "打回 VLM 误放行（扣分）" },
  { value: "APPROVE_FALSE_FAIL", label: "放行 VLM 误杀（加分）" },
];

const TASTE_DIMENSION_ITEMS = [
  { value: "CHARACTER_FACE_TEXTURE", label: "角色面部质感" },
  { value: "LIGHTING_MOOD", label: "光影氛围" },
  { value: "CAMERA_PACING", label: "运镜节奏" },
  { value: "MOTION_STYLE", label: "动作风格" },
  { value: "COLOR_GRADING", label: "调色风格" },
];

export function ShowrunnerScreeningAutonomyPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(true);
  const [workspace, setWorkspace] = useState<ScreeningWorkspaceView | null>(null);
  const [tastePack, setTastePack] = useState<TasteCalibrationPack | null>(null);

  const [profileMode, setProfileMode] = useState<AutonomyProfileMode>("BALANCED_SHOWRUNNER");
  const [bMin, setBMin] = useState("82");
  const [aMin, setAMin] = useState("88");
  const [savingPolicy, setSavingPolicy] = useState(false);

  const [selectedTimecodeMs, setSelectedTimecodeMs] = useState("0");
  const [fallbackShotId, setFallbackShotId] = useState("");
  const [actionType, setActionType] = useState<ScreeningActionType>("ROUTE_REPAIR");
  const [directorComment, setDirectorComment] = useState("");
  const [alsoCalibrateTaste, setAlsoCalibrateTaste] = useState(false);
  const [tasteOverrideType, setTasteOverrideType] = useState<TasteOverrideType>("REJECT_FALSE_PASS");
  const [tasteDimension, setTasteDimension] = useState<TasteDimension>("CHARACTER_FACE_TEXTURE");
  const [tasteTag, setTasteTag] = useState("PLASTIC_OVER_SMOOTH_FACE");
  const [submittingAction, setSubmittingAction] = useState(false);

  const loadData = useCallback(async () => {
    try {
      setLoading(true);
      const [ws, pack] = await Promise.all([
        supervisionPhase3bApi.getScreeningWorkspace(projectId),
        supervisionPhase3bApi.getTasteCalibrationPack(projectId),
      ]);
      setWorkspace(ws);
      setTastePack(pack);
      setProfileMode(ws.activePolicy.profileMode);
      setBMin(String(ws.activePolicy.bTierAutoApproveMinVlm));
      setAMin(String(ws.activePolicy.aTierAutoApproveMinVlm));
    } catch (error) {
      toastApiError(error, "加载看片室与自动驾驶数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handleSavePolicy = async () => {
    try {
      setSavingPolicy(true);
      await supervisionPhase3bApi.upsertAutonomyPolicy(projectId, {
        profileMode,
        bTierAutoApproveMinVlm: Number(bMin) || 82,
        aTierAutoApproveMinVlm: Number(aMin) || 88,
        sTierRequireHuman: true,
        enabled: true,
      });
      toast.success("分级自动驾驶策略已保存");
      await loadData();
    } catch (error) {
      toastApiError(error, "保存自动驾驶策略失败");
    } finally {
      setSavingPolicy(false);
    }
  };

  const handleSubmitScreeningAction = async () => {
    if (!directorComment.trim()) {
      toast.error("请填写总导演审片批注");
      return;
    }
    const timecode = Math.max(0, Number(selectedTimecodeMs) || 0);
    const reviewed = workspace?.timelineShots.find(
      (shot) => shot.startTimeMs <= timecode && timecode < shot.endTimeMs,
    );
    if (actionType === "BATCH_SIGN_OFF_RANGE" && (!reviewed?.dependencyDigest || reviewed.targetVersion == null)) {
      toast.error("请在时间线上选择要签收的镜头");
      return;
    }
    const parsedFallback = fallbackShotId.trim() ? Number(fallbackShotId) : undefined;
    const shouldIncludeTaste =
      actionType === "CALIBRATE_TASTE" || (actionType === "ROUTE_REPAIR" && alsoCalibrateTaste);
    try {
      setSubmittingAction(true);
      const res = await supervisionPhase3bApi.submitScreeningAction(projectId, {
        episodeId: workspace?.episodeId ?? undefined,
        manifestId: workspace?.manifestId ?? undefined,
        screeningMediaId:
          workspace?.activePlaybackMediaId ??
          workspace?.masteredVideoMediaId ??
          workspace?.roughCutMediaId ??
          workspace?.animaticMediaId ??
          undefined,
        episodeTimecodeMs: timecode,
        ...(actionType === "BATCH_SIGN_OFF_RANGE" && {
          targetVersion: reviewed?.targetVersion ?? undefined,
          dependencyDigest: reviewed?.dependencyDigest ?? undefined,
        }),
        fallbackShotId: parsedFallback,
        actionType,
        directorComment: directorComment.trim(),
        ...(actionType === "ROUTE_REPAIR" ? { alsoCalibrateTaste } : {}),
        ...(shouldIncludeTaste
          ? {
              tasteOverrideType,
              tasteDimension,
              tasteTag: tasteTag.trim() || "DIRECTOR_SCREENING_OVERRIDE",
            }
          : {}),
      });
      toast.success(
        res.repairPrescription
          ? `已生成 ${res.repairPrescription.repairLevel} 返修处方`
          : "看片室指令已记录并生效",
      );
      setDirectorComment("");
      await loadData();
    } catch (error) {
      toastApiError(error, "提交看片室指令失败");
    } finally {
      setSubmittingAction(false);
    }
  };

  const playbackRef = managedPreviewReference(workspace?.activePlaybackMediaId);
  const previewCandidateRef = managedPreviewReference(
    screeningCandidateMediaId(workspace?.activePlaybackMediaId, workspace?.candidateComparisons),
  );

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="space-y-1">
          <h2 className="text-lg font-semibold">总导演沉浸看片室与分级自动驾驶台</h2>
          <p className="text-xs text-muted-foreground">
            五轨对齐时间轴审片、时间码一键派发微创处方、VLM 审美校准纠偏与自动驾驶放行审计。
          </p>
        </div>
        <Button variant="outline" onClick={loadData} disabled={loading}>
          <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
          刷新
        </Button>
      </div>

      {workspace && (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">自动驾驶省审次数</div>
            <div className="mt-1 text-2xl font-semibold">{workspace.autonomySavedApprovalsCount}</div>
            <div className="mt-1 text-xs text-muted-foreground">策略 v{workspace.activePolicy.policyVersion}</div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">B 级替代节约算力</div>
            <div className="mt-1 text-2xl font-semibold">{workspace.estimatedSavedUnits}</div>
            <div className="mt-1 text-xs text-muted-foreground">对比全旗舰基线</div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">生效审美校准锚点</div>
            <div className="mt-1 text-2xl font-semibold">{tastePack?.activeAnchorCount ?? 0}</div>
            <div className="mt-1 text-xs text-muted-foreground">
              负样本 {tastePack?.negativeAnchors.length ?? 0} · 正样本 {tastePack?.positiveAnchors.length ?? 0}
            </div>
          </div>
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <div className="text-xs text-muted-foreground">当前看片母带与时长</div>
            <div className="mt-1 flex items-baseline gap-2">
              <span className="text-2xl font-semibold">
                {workspace.measuredLufs != null ? `${workspace.measuredLufs.toFixed(1)} LUFS` : "未母带"}
              </span>
              {workspace.masteredQcPassed != null && (
                <Badge variant={workspace.masteredQcPassed ? "default" : "destructive"}>
                  {workspace.masteredQcPassed ? "母带达标" : "待调整"}
                </Badge>
              )}
            </div>
            <div className="mt-1 text-xs text-muted-foreground">
              {workspace.masteredVideoMediaId
                ? `母带已挂载 · 闪避 ${workspace.masteredDuckingWindowsCount ?? 0} · 口型检 ${workspace.masteredLipsyncCheckedShots ?? 0}`
                : workspace.roughCutMediaId
                  ? "回退粗剪预览"
                  : workspace.animaticMediaId
                    ? "回退预演预览"
                    : "待渲染预览"}
              {" · "}
              {workspace.totalDurationSec.toFixed(2)}s
            </div>
          </div>
        </div>
      )}

      <div className="grid gap-4 lg:grid-cols-2">
        {/* 分级自动驾驶策略面板 */}
        <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3">
          <div className="flex items-center gap-2 text-sm font-medium">
            <SlidersHorizontal className="size-4 text-primary" />
            分级自动驾驶策略
          </div>
          <div className="grid gap-3 p-1 sm:grid-cols-3">
            <div className="flex min-w-0 flex-col gap-2 sm:col-span-3">
              <Label htmlFor="autonomy-mode">策略模式</Label>
              <Select
                items={MODE_ITEMS}
                value={profileMode}
                onValueChange={(v) => setProfileMode((v ?? "BALANCED_SHOWRUNNER") as AutonomyProfileMode)}
              >
                <SelectTrigger id="autonomy-mode" className="w-full">
                  <SelectValue placeholder="选择模式" />
                </SelectTrigger>
                <SelectContent>
                  <SelectGroup>
                    {MODE_ITEMS.map((item) => (
                      <SelectItem key={item.value} value={item.value}>
                        {item.label}
                      </SelectItem>
                    ))}
                  </SelectGroup>
                </SelectContent>
              </Select>
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="autonomy-b-min">B 级放行阈值</Label>
              <Input id="autonomy-b-min" type="number" value={bMin} onChange={(e) => setBMin(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="autonomy-a-min">A 级放行阈值</Label>
              <Input id="autonomy-a-min" type="number" value={aMin} onChange={(e) => setAMin(e.target.value)} />
            </div>
            <div className="flex items-end">
              <Button className="w-full" onClick={handleSavePolicy} disabled={savingPolicy}>
                {savingPolicy ? <Loader2 className="size-4 animate-spin" /> : null}
                保存策略
              </Button>
            </div>
          </div>

          <div className="space-y-2 border-t border-border/20 pt-3">
            <div className="text-xs font-medium text-muted-foreground">最近自动驾驶裁决审计</div>
            {(workspace?.recentAudits ?? []).slice(0, 5).map((audit) => {
              const meta = AUTONOMY_VERDICT_META[audit.verdict] ?? {
                label: audit.verdict,
                variant: "outline" as const,
              };
              return (
                <div
                  key={audit.auditId}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 p-2.5 text-xs"
                >
                  <div className="flex items-center gap-2">
                    <Badge variant={meta.variant}>{meta.label}</Badge>
                    <span>{audit.targetKind} #{audit.targetId}</span>
                  </div>
                  <span className="text-muted-foreground">
                    原 {audit.rawVlmScore ?? "—"} → 校 {audit.calibratedVlmScore ?? "—"}
                  </span>
                </div>
              );
            })}
            {(workspace?.recentAudits?.length ?? 0) === 0 && (
              <div className="text-xs text-muted-foreground">暂无裁决审计记录。</div>
            )}
          </div>
        </div>

        {/* 沉浸看片室时间轴与一键派单 */}
        <div className="min-w-0 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3">
          <div className="flex items-center gap-2 text-sm font-medium">
            <Clapperboard className="size-4 text-primary" />
            五轨对齐时间轴与一键微创派单
          </div>

          {playbackRef && (
            <div className="aspect-video w-full rounded-lg border border-border/20 bg-background/70">
              <ManagedVideo
                key={playbackRef}
                src={playbackRef}
                controls
                playsInline
                preload="metadata"
                aria-label="整集时间轴预览"
                className="block size-full rounded-lg object-contain"
              />
            </div>
          )}
          {previewCandidateRef && (
            <figure className="flex min-w-0 flex-col gap-2">
              <figcaption className="text-xs text-muted-foreground">候选对比</figcaption>
              <div className="relative h-32 w-full overflow-hidden rounded-lg border border-border/20 bg-background/70">
                <CandidatePreview key={previewCandidateRef} source={previewCandidateRef} />
              </div>
            </figure>
          )}

          <div className="flex flex-wrap gap-1.5">
            {(workspace?.timelineShots ?? []).map((shot) => {
              const meta = SHOT_TIER_META[shot.shotTier] ?? SHOT_TIER_META.A_CORE;
              return (
                <button
                  key={`${shot.clipIndex}-${shot.shotId ?? "none"}`}
                  type="button"
                  onClick={() => {
                    setSelectedTimecodeMs(String(shot.startTimeMs));
                    if (shot.shotId) {
                      setFallbackShotId(String(shot.shotId));
                    }
                  }}
                  className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-border/30 bg-background/70 px-2.5 text-xs transition-colors hover:border-primary/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                >
                  <Badge variant={meta.variant}>{meta.shortLabel}</Badge>
                  <span>{formatEpisodeTimecode(shot.startTimeMs)}</span>
                  <span className="text-muted-foreground">
                    {shot.calibratedVlmScore != null ? `${shot.calibratedVlmScore}分` : "—"}
                  </span>
                  {shot.dialogueDeliveryMode && (
                    <Badge variant="outline">{shot.dialogueDeliveryMode}</Badge>
                  )}
                  {(shot.narrativeBeatTypes ?? []).slice(0, 1).map((beatType) => (
                    <Badge key={beatType} variant="secondary">
                      {beatType}
                    </Badge>
                  ))}
                </button>
              );
            })}
          </div>

          <div className="grid gap-3 p-1 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="screening-tc">整集时间码（ms）</Label>
              <Input
                id="screening-tc"
                type="number"
                value={selectedTimecodeMs}
                onChange={(e) => setSelectedTimecodeMs(e.target.value)}
              />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="screening-shot">兜底镜头 ID（可选）</Label>
              <Input
                id="screening-shot"
                placeholder="无时间线时指定 shotId"
                value={fallbackShotId}
                onChange={(e) => setFallbackShotId(e.target.value)}
              />
            </div>
            <div className="flex min-w-0 flex-col gap-2 sm:col-span-2">
              <Label htmlFor="screening-action">操作分派</Label>
              <Select
                items={ACTION_ITEMS}
                value={actionType}
                onValueChange={(v) => setActionType((v ?? "ROUTE_REPAIR") as ScreeningActionType)}
              >
                <SelectTrigger id="screening-action" className="w-full">
                  <SelectValue placeholder="选择动作" />
                </SelectTrigger>
                <SelectContent>
                  <SelectGroup>
                    {ACTION_ITEMS.map((item) => (
                      <SelectItem key={item.value} value={item.value}>
                        {item.label}
                      </SelectItem>
                    ))}
                  </SelectGroup>
                </SelectContent>
              </Select>
            </div>
            {actionType === "ROUTE_REPAIR" && (
              <div className="flex items-center gap-2 sm:col-span-2">
                <Checkbox
                  id="also-calibrate-taste"
                  checked={alsoCalibrateTaste}
                  onCheckedChange={(checked) => setAlsoCalibrateTaste(checked === true)}
                />
                <Label htmlFor="also-calibrate-taste" className="cursor-pointer font-normal">
                  同步记入 VLM 审美纠偏样本
                </Label>
              </div>
            )}
            {(actionType === "CALIBRATE_TASTE" || (actionType === "ROUTE_REPAIR" && alsoCalibrateTaste)) && (
              <>
                <div className="flex min-w-0 flex-col gap-2">
                  <Label htmlFor="taste-type">审美纠偏方向</Label>
                  <Select
                    items={TASTE_OVERRIDE_ITEMS}
                    value={tasteOverrideType}
                    onValueChange={(v) => setTasteOverrideType((v ?? "REJECT_FALSE_PASS") as TasteOverrideType)}
                  >
                    <SelectTrigger id="taste-type" className="w-full">
                      <SelectValue placeholder="选择方向" />
                    </SelectTrigger>
                    <SelectContent>
                      <SelectGroup>
                        {TASTE_OVERRIDE_ITEMS.map((item) => (
                          <SelectItem key={item.value} value={item.value}>
                            {item.label}
                          </SelectItem>
                        ))}
                      </SelectGroup>
                    </SelectContent>
                  </Select>
                </div>
                <div className="flex min-w-0 flex-col gap-2">
                  <Label htmlFor="taste-dim">审美维度</Label>
                  <Select
                    items={TASTE_DIMENSION_ITEMS}
                    value={tasteDimension}
                    onValueChange={(v) => setTasteDimension((v ?? "CHARACTER_FACE_TEXTURE") as TasteDimension)}
                  >
                    <SelectTrigger id="taste-dim" className="w-full">
                      <SelectValue placeholder="选择维度" />
                    </SelectTrigger>
                    <SelectContent>
                      <SelectGroup>
                        {TASTE_DIMENSION_ITEMS.map((item) => (
                          <SelectItem key={item.value} value={item.value}>
                            {item.label}
                          </SelectItem>
                        ))}
                      </SelectGroup>
                    </SelectContent>
                  </Select>
                </div>
                <div className="flex min-w-0 flex-col gap-2 sm:col-span-2">
                  <Label htmlFor="taste-tag">审美标签</Label>
                  <Input id="taste-tag" value={tasteTag} onChange={(e) => setTasteTag(e.target.value)} />
                </div>
              </>
            )}
            <div className="flex min-w-0 flex-col gap-2 sm:col-span-2">
              <Label htmlFor="screening-comment">总导演批注</Label>
              <Textarea
                id="screening-comment"
                rows={2}
                placeholder="例如：第 2 秒主角脸部过度磨皮失真，需微创重修并写入负面审美纠偏"
                value={directorComment}
                onChange={(e) => setDirectorComment(e.target.value)}
              />
            </div>
            <div className="sm:col-span-2 flex justify-end">
              <Button onClick={handleSubmitScreeningAction} disabled={submittingAction}>
                {submittingAction ? <Loader2 className="size-4 animate-spin" /> : <ShieldAlert className="size-4" />}
                派发指令
              </Button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
