"use client";

import { useCallback, useEffect, useState } from "react";
import {
  AlertTriangle,
  BookOpen,
  CheckCircle2,
  Clapperboard,
  RefreshCw,
  Scissors,
  Sparkles,
} from "lucide-react";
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
  supervisionPhase2aApi,
  type CharacterVariantView,
  type CompletenessGateReport,
  type ContinuityLinkView,
  type PromptShotSpecView,
  type SceneRigView,
  type ShotPlanValidationReport,
  type VideoPromptSlots,
} from "@/lib/api/supervision-phase2a";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  classifyDurationRisk,
  computeLocalPromptFillProgress,
  PROMPT_SLOT_DEFINITIONS,
  TRANSITION_LINK_LABELS,
} from "@/lib/supervision-phase2a-helpers";

interface Props {
  projectId: number;
}

const MODEL_PROFILES = [
  { value: "H3_DEFAULT", label: "H3 标准窗口 (2.0s–5.0s)" },
  { value: "H3_FAST_CUT", label: "H3 快剪窗口 (1.5s–4.0s)" },
  { value: "H3_SLOW_CINEMA", label: "H3 电影缓推 (3.0s–5.5s)" },
];

const EMPTY_SLOTS: VideoPromptSlots = {
  subjectVariantAnchors: "",
  sceneLightingAnchor: "",
  framingAndAxis: "",
  cameraMovement: "",
  initialFrameState: "",
  atomicActionArc: "",
  endFrameHandoffState: "",
  styleAndNegativeGuards: "",
};

export function SeriesBiblePromptPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(false);
  const [variants, setVariants] = useState<CharacterVariantView[]>([]);
  const [sceneRigs, setSceneRigs] = useState<SceneRigView[]>([]);
  const [links, setLinks] = useState<ContinuityLinkView[]>([]);
  const [promptSpecs, setPromptSpecs] = useState<PromptShotSpecView[]>([]);

  // 圣经角色变体表单
  const [charAssetId, setCharAssetId] = useState("");
  const [variantCode, setVariantCode] = useState("default");
  const [fromEpisode, setFromEpisode] = useState("1");
  const [toEpisode, setToEpisode] = useState("10");
  const [appearanceTraits, setAppearanceTraits] = useState("");
  const [costumeDamageTraits, setCostumeDamageTraits] = useState("");

  // 场次 SceneRig 表单
  const [rigSceneId, setRigSceneId] = useState("");
  const [rigLighting, setRigLighting] = useState("");
  const [rigColorTemp, setRigColorTemp] = useState("");
  const [rigAxis180, setRigAxis180] = useState("");

  // 分镜时长与防割裂诊断
  const [planSceneId, setPlanSceneId] = useState("");
  const [modelProfile, setModelProfile] = useState("H3_DEFAULT");
  const [planReport, setPlanReport] = useState<ShotPlanValidationReport | null>(null);
  const [validatingPlan, setValidatingPlan] = useState(false);

  // 8 维提示词编译与门禁
  const [shotId, setShotId] = useState("");
  const [promptSceneId, setPromptSceneId] = useState("");
  const [targetDuration, setTargetDuration] = useState("3.5");
  const [slots, setSlots] = useState<VideoPromptSlots>(EMPTY_SLOTS);
  const [compiledSpec, setCompiledSpec] = useState<PromptShotSpecView | null>(null);
  const [gateReport, setGateReport] = useState<CompletenessGateReport | null>(null);
  const [submittingPrompt, setSubmittingPrompt] = useState(false);

  const loadData = useCallback(async () => {
    try {
      setLoading(true);
      const [variantList, rigList, linkList, specList] = await Promise.all([
        supervisionPhase2aApi.listCharacterVariants(projectId),
        supervisionPhase2aApi.listSceneRigs(projectId),
        supervisionPhase2aApi.listContinuityLinks(projectId),
        supervisionPhase2aApi.listPromptSpecs(projectId),
      ]);
      setVariants(variantList);
      setSceneRigs(rigList);
      setLinks(linkList);
      setPromptSpecs(specList);
    } catch (error) {
      toastApiError(error, "加载剧集圣经与提示词数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handleSaveVariant = async () => {
    const parsedId = Number(charAssetId);
    if (!parsedId || !variantCode.trim() || !appearanceTraits.trim()) {
      toast.warning("请填写角色资产 ID、变体编码与外观硬性特征词");
      return;
    }
    try {
      await supervisionPhase2aApi.upsertCharacterVariant(projectId, {
        characterAssetId: parsedId,
        variantCode: variantCode.trim(),
        fromEpisode: Number(fromEpisode) || 1,
        toEpisode: Number(toEpisode) || 9999,
        appearanceTraits: appearanceTraits.trim(),
        costumeDamageTraits: costumeDamageTraits.trim() || undefined,
      });
      toast.success("角色状态变体已保存");
      setAppearanceTraits("");
      setCostumeDamageTraits("");
      await loadData();
    } catch (error) {
      toastApiError(error, "保存角色变体失败");
    }
  };

  const handleSaveSceneRig = async () => {
    const parsedSceneId = Number(rigSceneId);
    if (!parsedSceneId || !rigLighting.trim() || !rigColorTemp.trim() || !rigAxis180.trim()) {
      toast.warning("请填写场次 ID、主光源方向、色温标签与 180° 空间轴线约定");
      return;
    }
    try {
      await supervisionPhase2aApi.upsertSceneRig(projectId, {
        sceneId: parsedSceneId,
        lightingDirection: rigLighting.trim(),
        colorTempTag: rigColorTemp.trim(),
        axis180Rule: rigAxis180.trim(),
      });
      toast.success("场次连续性锚点包已保存");
      await loadData();
    } catch (error) {
      toastApiError(error, "保存场次 SceneRig 失败");
    }
  };

  const handleValidatePlan = async () => {
    const parsedSceneId = Number(planSceneId);
    if (!parsedSceneId) {
      toast.warning("请输入待诊断的分镜场次 ID");
      return;
    }
    try {
      setValidatingPlan(true);
      const report = await supervisionPhase2aApi.validateShotPlan(projectId, {
        sceneId: parsedSceneId,
        modelProfile,
      });
      setPlanReport(report);
      if (report.passed) {
        toast.success("分镜时长与防割裂规划校验通过");
      } else {
        toast.warning(`检出 ${report.blockerCount} 项时长/节拍/割裂阻塞项`);
      }
    } catch (error) {
      toastApiError(error, "执行分镜时长与防割裂校验失败");
    } finally {
      setValidatingPlan(false);
    }
  };

  const handleEvaluateGate = async () => {
    try {
      setSubmittingPrompt(true);
      const report = await supervisionPhase2aApi.evaluateCompletenessGate(projectId, {
        shotId: Number(shotId) || undefined,
        sceneId: Number(promptSceneId) || undefined,
        modelProfile,
        targetDurationSec: Number(targetDuration) || 3.5,
        slots,
      });
      setGateReport(report);
      if (report.passed) {
        toast.success(`8 维提示词完整度体检通过（${report.completenessScore}/100）`);
      } else {
        toast.warning(`完整度 ${report.completenessScore}/100，存在 ${report.issues.length} 项待补齐`);
      }
    } catch (error) {
      toastApiError(error, "执行完整度门禁失败");
    } finally {
      setSubmittingPrompt(false);
    }
  };

  const handleCompilePrompt = async () => {
    const parsedShotId = Number(shotId);
    if (!parsedShotId) {
      toast.warning("请输入目标分镜 shotId");
      return;
    }
    try {
      setSubmittingPrompt(true);
      const spec = await supervisionPhase2aApi.compilePrompt(projectId, {
        shotId: parsedShotId,
        sceneId: Number(promptSceneId) || undefined,
        modelProfile,
        targetDurationSec: Number(targetDuration) || 3.5,
        slots,
        autoInheritBibleAndContinuity: true,
        syncToStoryboard: true,
      });
      setCompiledSpec(spec);
      setSlots(spec.slots);
      toast.success(`提示词已编译至 v${spec.compiledVersion}（完整度 ${spec.completenessScore}/100）`);
      await loadData();
    } catch (error) {
      toastApiError(error, "编译 8 维视频提示词失败");
    } finally {
      setSubmittingPrompt(false);
    }
  };

  const fillProgress = computeLocalPromptFillProgress(slots);
  const durRisk = classifyDurationRisk(Number(targetDuration));

  return (
    <div className="space-y-6">
      {/* 1. 剧集圣经：角色状态变体与场次 SceneRig */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h3 className="text-base font-semibold flex items-center gap-2">
              <BookOpen className="size-4 text-primary" />
              可执行剧集圣经（角色变体 {variants.length} · 场次锚点 {sceneRigs.length}）
            </h3>
            <p className="text-xs text-muted-foreground">
              锁定跨集角色外观伤损变体与场次主光源、色温及 180° 空间轴线，编译提示词时自动注入。
            </p>
          </div>
          <Button variant="outline" onClick={loadData} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新圣经
          </Button>
        </div>

        <div className="grid gap-4 lg:grid-cols-2">
          <div className="rounded-lg border border-border/20 bg-background/70 p-4 space-y-3">
            <div className="text-sm font-medium">角色跨集状态变体</div>
            <div className="grid gap-3 sm:grid-cols-2">
              <div className="flex flex-col gap-2 min-w-0">
                <Label htmlFor="p2a-char-id">角色资产 ID</Label>
                <Input id="p2a-char-id" value={charAssetId} onChange={(e) => setCharAssetId(e.target.value)} placeholder="如 101" />
              </div>
              <div className="flex flex-col gap-2 min-w-0">
                <Label htmlFor="p2a-var-code">变体编码</Label>
                <Input id="p2a-var-code" value={variantCode} onChange={(e) => setVariantCode(e.target.value)} placeholder="default / battle_damaged" />
              </div>
              <div className="flex flex-col gap-2 min-w-0">
                <Label htmlFor="p2a-from-ep">生效起始集</Label>
                <Input id="p2a-from-ep" type="number" min={1} value={fromEpisode} onChange={(e) => setFromEpisode(e.target.value)} />
              </div>
              <div className="flex flex-col gap-2 min-w-0">
                <Label htmlFor="p2a-to-ep">生效结束集</Label>
                <Input id="p2a-to-ep" type="number" min={1} value={toEpisode} onChange={(e) => setToEpisode(e.target.value)} />
              </div>
            </div>
            <div className="flex flex-col gap-2 min-w-0">
              <Label htmlFor="p2a-appearance">外观硬性特征词</Label>
              <Input id="p2a-appearance" value={appearanceTraits} onChange={(e) => setAppearanceTraits(e.target.value)} placeholder="黑短发带雨水，眉骨微疤，冷峻眼神" />
            </div>
            <div className="flex flex-col gap-2 min-w-0">
              <Label htmlFor="p2a-costume">服装与伤损特征</Label>
              <Input id="p2a-costume" value={costumeDamageTraits} onChange={(e) => setCostumeDamageTraits(e.target.value)} placeholder="深蓝长风衣左肩撕裂带泥渍" />
            </div>
            <Button variant="outline" onClick={handleSaveVariant}>保存角色变体</Button>

            {variants.length > 0 && (
              <div className="space-y-2 pt-2 border-t border-border/20">
                {variants.slice(0, 4).map((v) => (
                  <div key={v.id} className="text-xs flex flex-wrap items-center justify-between gap-2">
                    <span className="font-medium">
                      {v.characterName ?? `角色#${v.characterAssetId}`} · [{v.variantCode}]
                    </span>
                    <Badge variant="outline">E{v.fromEpisode}–E{v.toEpisode}</Badge>
                  </div>
                ))}
              </div>
            )}
          </div>

          <div className="rounded-lg border border-border/20 bg-background/70 p-4 space-y-3">
            <div className="text-sm font-medium">场次连续性锚点包（SceneRig）</div>
            <div className="grid gap-3 sm:grid-cols-2">
              <div className="flex flex-col gap-2 min-w-0">
                <Label htmlFor="p2a-rig-scene">场次 ID</Label>
                <Input id="p2a-rig-scene" value={rigSceneId} onChange={(e) => setRigSceneId(e.target.value)} placeholder="如 201" />
              </div>
              <div className="flex flex-col gap-2 min-w-0">
                <Label htmlFor="p2a-rig-temp">色温与氛围</Label>
                <Input id="p2a-rig-temp" value={rigColorTemp} onChange={(e) => setRigColorTemp(e.target.value)} placeholder="冷青蓝夜景 5600K" />
              </div>
            </div>
            <div className="flex flex-col gap-2 min-w-0">
              <Label htmlFor="p2a-rig-light">主光源方向</Label>
              <Input id="p2a-rig-light" value={rigLighting} onChange={(e) => setRigLighting(e.target.value)} placeholder="右上方侧逆霓虹光 + 室内暖黄门缝补光" />
            </div>
            <div className="flex flex-col gap-2 min-w-0">
              <Label htmlFor="p2a-rig-axis">180° 空间轴线与站位</Label>
              <Input id="p2a-rig-axis" value={rigAxis180} onChange={(e) => setRigAxis180(e.target.value)} placeholder="林舟居左朝右看，对手居右朝左看，机位保持轴线南侧" />
            </div>
            <Button variant="outline" onClick={handleSaveSceneRig}>保存场次锚点</Button>

            {sceneRigs.length > 0 && (
              <div className="space-y-2 pt-2 border-t border-border/20">
                {sceneRigs.slice(0, 4).map((rig) => (
                  <div key={rig.id} className="text-xs flex flex-wrap items-center justify-between gap-2">
                    <span className="font-medium">场次 #{rig.sceneId} · {rig.colorTempTag}</span>
                    <span className="text-muted-foreground truncate max-w-[220px]">{rig.lightingDirection}</span>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>
      </div>

      {/* 2. 分镜时长遵循窗口与防割裂诊断 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h3 className="text-base font-semibold flex items-center gap-2">
              <Scissors className="size-4 text-primary" />
              分镜时长窗口与防碎切割裂诊断（接力契约 {links.length} 条）
            </h3>
            <p className="text-xs text-muted-foreground">
              拦截超长多节拍失控与连续无锚点短镜割裂，自动输出 2.5s–4.5s 原子拆镜接力方案。
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Input
              className="w-32"
              value={planSceneId}
              onChange={(e) => setPlanSceneId(e.target.value)}
              placeholder="场次 ID"
              aria-label="诊断场次 ID"
            />
            <Select
              items={MODEL_PROFILES}
              value={modelProfile}
              onValueChange={(value) => {
                if (value) {
                  setModelProfile(value);
                }
              }}
            >
              <SelectTrigger className="w-52">
                <SelectValue placeholder="选择遵循窗口" />
              </SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {MODEL_PROFILES.map((item) => (
                    <SelectItem key={item.value} value={item.value}>
                      {item.label}
                    </SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
            <Button onClick={handleValidatePlan} disabled={validatingPlan}>
              <Clapperboard className="size-4" />
              {validatingPlan ? "诊断中..." : "诊断场次分镜链"}
            </Button>
          </div>
        </div>

        {planReport && (
          <div className="space-y-3">
            <div className="flex flex-wrap items-center gap-2 text-xs">
              <Badge variant={planReport.passed ? "default" : "destructive"}>
                {planReport.passed ? "遵循度通过" : `阻塞 ${planReport.blockerCount} 项`}
              </Badge>
              <Badge variant="outline">
                黄金窗口 {planReport.profile.minOptimalSec}s–{planReport.profile.maxOptimalSec}s
              </Badge>
              {planReport.fragmentationAlert && (
                <Badge variant="destructive">检出连续短镜碎切割裂风险</Badge>
              )}
            </div>

            {planReport.issues.map((issue, idx) => (
              <div
                key={`${issue.code}-${idx}`}
                className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs space-y-1"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-medium flex items-center gap-1.5">
                    <AlertTriangle className="size-3.5 text-destructive" />
                    [{issue.code}] {issue.shotNumber ?? ""}
                  </span>
                  <Badge variant={issue.severity === "BLOCKER" ? "destructive" : "secondary"}>
                    {issue.severity}
                  </Badge>
                </div>
                <p>{issue.message}</p>
                <p className="text-muted-foreground">建议：{issue.suggestion}</p>
              </div>
            ))}

            {planReport.splitProposals.map((proposal, pIdx) => (
              <div
                key={`${proposal.chainGroupId}-${pIdx}`}
                className="rounded-lg border border-primary/30 bg-background/70 p-3 space-y-2 text-xs"
              >
                <div className="font-medium">
                  原子拆镜接力建议：{proposal.sourceShotNumber}（原 {proposal.originalDurationSec}s · {proposal.reason}）
                </div>
                <div className="grid gap-2 md:grid-cols-2 lg:grid-cols-3">
                  {proposal.subShots.map((sub) => (
                    <div key={sub.subIndex} className="rounded-lg border border-border/20 p-2 space-y-1">
                      <div className="flex items-center justify-between">
                        <span className="font-medium">{sub.suggestedShotNumber}</span>
                        <Badge variant="outline">{sub.suggestedDurationSec}s</Badge>
                      </div>
                      <div className="text-muted-foreground">
                        {TRANSITION_LINK_LABELS[sub.transitionLinkMode] ?? sub.transitionLinkMode}
                        {sub.suggestedAudioLeadLagMs !== 0 ? ` (${sub.suggestedAudioLeadLagMs}ms)` : ""}
                      </div>
                      <p>{sub.atomicActionFocus}</p>
                    </div>
                  ))}
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* 3. 8 维结构化 H3 提示词编译器与完整度门禁体检卡 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h3 className="text-base font-semibold flex items-center gap-2">
              <Sparkles className="size-4 text-primary" />
              8 维结构化 H3 视频提示词编译器与完整度门禁（已编译 {promptSpecs.length} 镜）
            </h3>
            <p className="text-xs text-muted-foreground">
              填写进度 {fillProgress.filledCount}/{fillProgress.totalCount}（{fillProgress.pct}%） · {durRisk.label}
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Button variant="outline" onClick={handleEvaluateGate} disabled={submittingPrompt}>
              运行 0–100 完整度体检
            </Button>
            <Button onClick={handleCompilePrompt} disabled={submittingPrompt}>
              {submittingPrompt ? "编译中..." : "编译并绑定圣经/尾帧"}
            </Button>
          </div>
        </div>

        <div className="grid gap-3 sm:grid-cols-3">
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="p2a-shot-id">分镜 shotId</Label>
            <Input id="p2a-shot-id" value={shotId} onChange={(e) => setShotId(e.target.value)} placeholder="如 301" />
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="p2a-prompt-scene">所属场次 ID（可选）</Label>
            <Input id="p2a-prompt-scene" value={promptSceneId} onChange={(e) => setPromptSceneId(e.target.value)} placeholder="如 201" />
          </div>
          <div className="flex flex-col gap-2 min-w-0">
            <Label htmlFor="p2a-duration">目标时长（秒）</Label>
            <Input id="p2a-duration" type="number" step="0.5" min="0.5" max="15" value={targetDuration} onChange={(e) => setTargetDuration(e.target.value)} />
          </div>
        </div>

        <div className="grid gap-3 md:grid-cols-2">
          {PROMPT_SLOT_DEFINITIONS.map((def) => {
            const score = gateReport?.slotScores?.[def.key];
            return (
              <div key={def.key} className="flex flex-col gap-2 min-w-0">
                <div className="flex items-center justify-between gap-2">
                  <Label htmlFor={`slot-${def.key}`}>{def.label}</Label>
                  <span className="text-xs text-muted-foreground">
                    {score != null ? `${score}/${def.maxScore} 分` : `满分 ${def.maxScore}`}
                  </span>
                </div>
                <Textarea
                  id={`slot-${def.key}`}
                  rows={2}
                  value={slots[def.key]}
                  onChange={(e) => setSlots((prev) => ({ ...prev, [def.key]: e.target.value }))}
                  placeholder={def.placeholder}
                />
              </div>
            );
          })}
        </div>

        {gateReport && (
          <div className="rounded-lg border border-border/20 bg-background/70 p-4 space-y-2 text-xs">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 font-medium">
                {gateReport.passed ? (
                  <CheckCircle2 className="size-4 text-emerald-500" />
                ) : (
                  <AlertTriangle className="size-4 text-destructive" />
                )}
                完整度评分：{gateReport.completenessScore} / 100（门禁阈值 {gateReport.passThreshold}）
              </div>
              <Badge variant={gateReport.passed ? "default" : "destructive"}>
                {gateReport.passed ? "门禁通过" : "需要补齐"}
              </Badge>
            </div>
            {gateReport.repairPrescriptions.length > 0 && (
              <ul className="list-disc pl-4 space-y-1 text-muted-foreground">
                {gateReport.repairPrescriptions.map((tip, idx) => (
                  <li key={idx}>{tip}</li>
                ))}
              </ul>
            )}
          </div>
        )}

        {compiledSpec?.compiledPrompt && (
          <div className="rounded-lg border border-border/20 bg-background/70 p-4 space-y-2 text-xs">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="font-medium">
                已编译 H3 视频提示词 v{compiledSpec.compiledVersion}（完整度 {compiledSpec.completenessScore}/100）
              </span>
              <span className="font-mono text-muted-foreground">
                参考媒体 {compiledSpec.referenceMediaIds.length} 项
              </span>
            </div>
            <pre className="whitespace-pre-wrap font-sans text-xs leading-relaxed text-foreground/90">
              {compiledSpec.compiledPrompt}
            </pre>
          </div>
        )}
      </div>
    </div>
  );
}
