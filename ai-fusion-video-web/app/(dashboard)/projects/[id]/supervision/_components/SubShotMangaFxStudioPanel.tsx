"use client";

import { useCallback, useEffect, useState } from "react";
import Image from "next/image";
import { RefreshCw, Scissors, Sparkles } from "lucide-react";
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
import { resolveMediaUrl } from "@/lib/api/client";
import { accessMedia } from "@/lib/api/media";
import {
  supervisionPhase4aApi,
  type MangaFxSpecView,
  type SurgeryPlanView,
} from "@/lib/api/supervision-phase4a";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  formatSavedComputeLabel,
  parseTimeRangesInput,
} from "@/lib/supervision-phase4a-helpers";

interface Props {
  projectId: number;
}

const SURGERY_STRATEGIES = [
  { value: "TAIL_BRIDGE_GEN", label: "尾段续接 TAIL_BRIDGE_GEN" },
  { value: "MID_IMPACT_MASK_BRIDGE", label: "闪帧遮罩桥接 MID_IMPACT_MASK_BRIDGE" },
  { value: "SPEED_RAMP_TRIM", label: "变速裁切 SPEED_RAMP_TRIM" },
];

const PANEL_LAYOUTS = [
  { value: "FULL", label: "全屏 FULL" },
  { value: "DUAL_DIAGONAL_CLASH", label: "斜切双人对峙 DUAL_DIAGONAL_CLASH" },
  { value: "TRIPLE_STEP_ZOOM", label: "三格递进 TRIPLE_STEP_ZOOM" },
  { value: "INSET_REACTION_PIP", label: "反应画中画 INSET_REACTION_PIP" },
];

const SPEEDLINE_STYLES = [
  { value: "NONE", label: "无速度线" },
  { value: "RADIAL_FOCUS", label: "放射集中线 RADIAL_FOCUS" },
  { value: "DIRECTIONAL_RUSH", label: "方向冲锋线 DIRECTIONAL_RUSH" },
];

const MOOD_LUTS = [
  { value: "NONE", label: "原色 NONE" },
  { value: "MEMORY_DESAT_COOL", label: "回忆冷灰 MEMORY_DESAT_COOL" },
  { value: "AWAKEN_CRIMSON_CONTRAST", label: "觉醒猩红 AWAKEN_CRIMSON_CONTRAST" },
  { value: "DREAM_SOFT_BLOOM", label: "梦境柔光 DREAM_SOFT_BLOOM" },
];

export function SubShotMangaFxStudioPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(false);
  const [plans, setPlans] = useState<SurgeryPlanView[]>([]);
  const [fxSpec, setFxSpec] = useState<MangaFxSpecView | null>(null);
  const [anchorPreviewUrl, setAnchorPreviewUrl] = useState<string | null>(null);

  const [shotId, setShotId] = useState("");
  const [srcVideoId, setSrcVideoId] = useState("");
  const [keepRangesText, setKeepRangesText] = useState("0-1500");
  const [defectRangesText, setDefectRangesText] = useState("1500-2500");
  const [strategy, setStrategy] = useState<"TAIL_BRIDGE_GEN" | "MID_IMPACT_MASK_BRIDGE" | "SPEED_RAMP_TRIM">("MID_IMPACT_MASK_BRIDGE");
  const [bridgeClipId, setBridgeClipId] = useState("");

  const [fxShotId, setFxShotId] = useState("");
  const [fxSourceId, setFxSourceId] = useState("");
  const [panelLayout, setPanelLayout] = useState<"FULL" | "DUAL_DIAGONAL_CLASH" | "TRIPLE_STEP_ZOOM" | "INSET_REACTION_PIP">("DUAL_DIAGONAL_CLASH");
  const [speedlineStyle, setSpeedlineStyle] = useState<"NONE" | "RADIAL_FOCUS" | "DIRECTIONAL_RUSH">("RADIAL_FOCUS");
  const [moodLutPreset, setMoodLutPreset] = useState<"NONE" | "MEMORY_DESAT_COOL" | "AWAKEN_CRIMSON_CONTRAST" | "DREAM_SOFT_BLOOM">("AWAKEN_CRIMSON_CONTRAST");
  const [onoText, setOnoText] = useState("轰！");
  const [partnerMediaIds, setPartnerMediaIds] = useState("");

  const loadPlans = useCallback(async () => {
    try {
      setLoading(true);
      const list = await supervisionPhase4aApi.listSurgeryPlans(projectId);
      setPlans(list);
      if (list.length > 0 && list[0].extractedBridgeAnchorMediaId) {
        try {
          const access = await accessMedia(list[0].extractedBridgeAnchorMediaId);
          setAnchorPreviewUrl(resolveMediaUrl(access.url) ?? null);
        } catch {
          setAnchorPreviewUrl(null);
        }
      }
    } catch (error) {
      toastApiError(error, "加载亚镜头手术计划失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadPlans();
  }, [loadPlans]);

  const handleCreatePlan = async () => {
    const sid = Number(shotId);
    const keepRanges = parseTimeRangesInput(keepRangesText);
    const defectRanges = parseTimeRangesInput(defectRangesText);
    if (!sid || !srcVideoId.trim() || keepRanges.length === 0) {
      toast.warning("请填写镜头 ID、源视频 Media ID 与合法保留区间（如 0-1500）");
      return;
    }
    try {
      setLoading(true);
      const plan = await supervisionPhase4aApi.createSurgeryPlan(projectId, {
        shotId: sid,
        sourceVideoMediaId: srcVideoId.trim(),
        keepRanges,
        defectRanges,
        surgeryStrategy: strategy,
      });
      toast.success(`已创建手术计划 #${plan.id}，预计节省 ${formatSavedComputeLabel(plan.savedComputePct)} 算力`);
      await loadPlans();
    } catch (error) {
      toastApiError(error, "创建亚镜头手术计划失败");
    } finally {
      setLoading(false);
    }
  };

  const handleSplice = async (planId: number) => {
    try {
      setLoading(true);
      await supervisionPhase4aApi.executeSurgerySplice(projectId, planId, {
        bridgeClipMediaId: bridgeClipId.trim() || undefined,
      });
      toast.success("已完成 FFmpeg 亚镜头断点续接拼接");
      await loadPlans();
    } catch (error) {
      toastApiError(error, "执行亚镜头缝合失败");
    } finally {
      setLoading(false);
    }
  };

  const handleUpsertFx = async () => {
    const sid = Number(fxShotId);
    if (!sid) {
      toast.warning("请填写镜头 ID");
      return;
    }
    const partners = partnerMediaIds
      .split(/[,，\s]+/)
      .map((s) => s.trim())
      .filter(Boolean);
    try {
      setLoading(true);
      const saved = await supervisionPhase4aApi.upsertMangaFxSpec(projectId, {
        shotId: sid,
        panelLayout,
        speedlineStyle,
        moodLutPreset,
        impactFlashFrames: [{ startFrame: 4, endFrame: 6, invert: true }],
        cameraShakeCurve: [{ startSec: 0.15, endSec: 0.6, amplitudePx: 10, frequencyHz: 42 }],
        onomatopoeiaItems: onoText.trim()
          ? [{ text: onoText.trim(), xRatio: 0.72, yRatio: 0.3, fontSize: 64, angleDeg: -12, colorHex: "#FACC15" }]
          : [],
        partnerMediaIds: partners,
      });
      setFxSpec(saved);
      toast.success("已保存漫剧原生分格与动效配置");
    } catch (error) {
      toastApiError(error, "保存漫剧动效配置失败");
    } finally {
      setLoading(false);
    }
  };

  const handleRenderFx = async () => {
    const sid = Number(fxShotId);
    if (!sid) {
      toast.warning("请填写镜头 ID");
      return;
    }
    try {
      setLoading(true);
      const rendered = await supervisionPhase4aApi.renderMangaFx(projectId, {
        shotId: sid,
        sourceVideoMediaId: fxSourceId.trim() || undefined,
      });
      setFxSpec(rendered);
      toast.success("漫剧原生动效成片已渲染入库");
    } catch (error) {
      toastApiError(error, "渲染漫剧原生动效失败");
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <div className="flex items-center gap-2">
          <Scissors className="size-4 text-primary" />
          <span className="font-medium">L1.5 亚镜头微创手术与漫剧原生分格动效工坊</span>
          <Badge variant="outline">{plans.length} 条计划</Badge>
        </div>
        <Button variant="outline" onClick={loadPlans} disabled={loading}>
          <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
          刷新
        </Button>
      </div>

      <div className="grid gap-4 lg:grid-cols-2">
        <section className="space-y-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <h3 className="text-sm font-semibold">L1.5 亚镜头冻结保留与断点续接</h3>
          <div className="grid gap-3 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-surg-shot">镜头 ID</Label>
              <Input id="p4a-surg-shot" value={shotId} onChange={(e) => setShotId(e.target.value)} placeholder="分镜 ID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label>缝合策略</Label>
              <Select
                items={SURGERY_STRATEGIES}
                value={strategy}
                onValueChange={(v) => setStrategy(v as "TAIL_BRIDGE_GEN" | "MID_IMPACT_MASK_BRIDGE" | "SPEED_RAMP_TRIM")}
              >
                <SelectTrigger className="w-full"><SelectValue placeholder="选择策略" /></SelectTrigger>
                <SelectContent><SelectGroup>{SURGERY_STRATEGIES.map((i) => <SelectItem key={i.value} value={i.value}>{i.label}</SelectItem>)}</SelectGroup></SelectContent>
              </Select>
            </div>
            <div className="flex min-w-0 flex-col gap-2 sm:col-span-2">
              <Label htmlFor="p4a-surg-src">源视频 Media ID</Label>
              <Input id="p4a-surg-src" value={srcVideoId} onChange={(e) => setSrcVideoId(e.target.value)} placeholder="托管视频 UUID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-surg-keep">保留毫秒区间（如 0-1200,2000-3000）</Label>
              <Input id="p4a-surg-keep" value={keepRangesText} onChange={(e) => setKeepRangesText(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-surg-defect">瑕疵毫秒区间</Label>
              <Input id="p4a-surg-defect" value={defectRangesText} onChange={(e) => setDefectRangesText(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2 sm:col-span-2">
              <Label htmlFor="p4a-surg-bridge">桥接片段 Media ID（TAIL_BRIDGE_GEN 可选）</Label>
              <Input id="p4a-surg-bridge" value={bridgeClipId} onChange={(e) => setBridgeClipId(e.target.value)} placeholder="可选托管视频 UUID" />
            </div>
          </div>
          <Button onClick={handleCreatePlan} disabled={loading}>提取锚点并创建计划</Button>

          {anchorPreviewUrl && (
            <div className="relative h-40 w-full overflow-hidden rounded-lg border border-border/20 bg-background/70">
              <Image src={anchorPreviewUrl} alt="最近手术保留段末帧锚点" fill className="object-contain" unoptimized />
            </div>
          )}

          {plans.length > 0 && (
            <div className="space-y-2">
              {plans.slice(0, 4).map((p) => (
                <div key={p.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
                  <div className="space-y-0.5">
                    <div className="flex items-center gap-2 font-medium">
                      <span>计划 #{p.id} · 镜头 {p.shotId}</span>
                      <Badge variant="secondary">{p.status}</Badge>
                      <Badge variant="outline">省算力 {formatSavedComputeLabel(p.savedComputePct)}</Badge>
                    </div>
                    <div className="text-muted-foreground">{p.diagnosisNote ?? "—"}</div>
                  </div>
                  <Button size="sm" variant="outline" onClick={() => handleSplice(p.id)} disabled={loading}>
                    执行缝合
                  </Button>
                </div>
              ))}
            </div>
          )}
        </section>

        <section className="space-y-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <h3 className="flex items-center gap-2 text-sm font-semibold">
            <Sparkles className="size-4 text-primary" />
            声明式漫剧原生分格与动效合成
          </h3>
          <div className="grid gap-3 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-fx-shot">镜头 ID</Label>
              <Input id="p4a-fx-shot" value={fxShotId} onChange={(e) => setFxShotId(e.target.value)} placeholder="分镜 ID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label>分格布局</Label>
              <Select items={PANEL_LAYOUTS} value={panelLayout} onValueChange={(v) => setPanelLayout(v as typeof panelLayout)}>
                <SelectTrigger className="w-full"><SelectValue placeholder="选择布局" /></SelectTrigger>
                <SelectContent><SelectGroup>{PANEL_LAYOUTS.map((i) => <SelectItem key={i.value} value={i.value}>{i.label}</SelectItem>)}</SelectGroup></SelectContent>
              </Select>
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label>速度线风格</Label>
              <Select items={SPEEDLINE_STYLES} value={speedlineStyle} onValueChange={(v) => setSpeedlineStyle(v as typeof speedlineStyle)}>
                <SelectTrigger className="w-full"><SelectValue placeholder="选择速度线" /></SelectTrigger>
                <SelectContent><SelectGroup>{SPEEDLINE_STYLES.map((i) => <SelectItem key={i.value} value={i.value}>{i.label}</SelectItem>)}</SelectGroup></SelectContent>
              </Select>
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label>情绪调色 LUT</Label>
              <Select items={MOOD_LUTS} value={moodLutPreset} onValueChange={(v) => setMoodLutPreset(v as typeof moodLutPreset)}>
                <SelectTrigger className="w-full"><SelectValue placeholder="选择调色" /></SelectTrigger>
                <SelectContent><SelectGroup>{MOOD_LUTS.map((i) => <SelectItem key={i.value} value={i.value}>{i.label}</SelectItem>)}</SelectGroup></SelectContent>
              </Select>
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-fx-ono">漫剧拟声花字（Java2D 渲染）</Label>
              <Input id="p4a-fx-ono" value={onoText} onChange={(e) => setOnoText(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-fx-src">源视频 Media ID（可选）</Label>
              <Input id="p4a-fx-src" value={fxSourceId} onChange={(e) => setFxSourceId(e.target.value)} placeholder="留空读镜头视频" />
            </div>
            <div className="flex min-w-0 flex-col gap-2 sm:col-span-2">
              <Label htmlFor="p4a-fx-partners">多格拼屏伴随 Media ID（逗号分隔）</Label>
              <Input id="p4a-fx-partners" value={partnerMediaIds} onChange={(e) => setPartnerMediaIds(e.target.value)} placeholder="可选托管图片或视频 UUID" />
            </div>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button onClick={handleUpsertFx} disabled={loading}>保存动效规格</Button>
            <Button variant="outline" onClick={handleRenderFx} disabled={loading}>渲染动效成片</Button>
          </div>
          {fxSpec && (
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="flex flex-wrap items-center gap-2 font-medium">
                <Badge variant="outline">{fxSpec.panelLayout}</Badge>
                <Badge variant="outline">{fxSpec.speedlineStyle}</Badge>
                <Badge variant="outline">{fxSpec.moodLutPreset}</Badge>
              </div>
              <p className="mt-1 text-muted-foreground">
                渲染输出媒体 ID：{fxSpec.renderedFxMediaId ?? "—"}
              </p>
            </div>
          )}
        </section>
      </div>
    </div>
  );
}
