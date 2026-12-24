"use client";

import { useCallback, useEffect, useState } from "react";
import { SafeImage } from "@/components/media/managed-image";
import { ManagedVideo } from "@/components/media/managed-video";
import { managedPreviewReference } from "@/lib/supervision-media";
import { BarChart3, Film, Loader2, PackageCheck, RefreshCw, ShieldCheck } from "lucide-react";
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
import {
  supervisionPhase4bApi,
  type PlatformProfile,
  type PlaybookRecommendationView,
  type ReleaseBundleView,
  type RetentionCurveView,
  type ShotAttributionView,
} from "@/lib/api/supervision-phase4b";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  ATTRIBUTION_CLASS_META,
  formatPct,
  PLATFORM_PROFILE_ITEMS,
} from "@/lib/supervision-phase4b-helpers";

interface Props {
  projectId: number;
}

export function ReleaseSafeZoneRetentionPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [bundles, setBundles] = useState<ReleaseBundleView[]>([]);
  const [curves, setCurves] = useState<RetentionCurveView[]>([]);
  const [playbook, setPlaybook] = useState<PlaybookRecommendationView | null>(null);
  const [attributions, setAttributions] = useState<ShotAttributionView[]>([]);

  const [episodeIdInput, setEpisodeIdInput] = useState("");
  const [platformProfile, setPlatformProfile] = useState<PlatformProfile>("DOUYIN_9X16");
  const [masterMediaId, setMasterMediaId] = useState("");
  const [coverTitle, setCoverTitle] = useState("");
  const [hookDurationSec, setHookDurationSec] = useState("3");

  const [sampleViews, setSampleViews] = useState("10000");
  const [hook3sRate, setHook3sRate] = useState("0.72");
  const [completionRate, setCompletionRate] = useState("0.41");
  const [paywallRate, setPaywallRate] = useState("0.08");
  const [writeBackRecipe, setWriteBackRecipe] = useState(false);

  const loadAll = useCallback(async () => {
    try {
      setLoading(true);
      const [bundleList, curveList, playbookData] = await Promise.all([
        supervisionPhase4bApi.listBundles(projectId),
        supervisionPhase4bApi.listRetention(projectId),
        supervisionPhase4bApi.getRetentionPlaybook(projectId),
      ]);
      setBundles(bundleList);
      setCurves(curveList);
      setPlaybook(playbookData);
    } catch (error) {
      toastApiError(error, "加载投放安全区与留存飞轮数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const activeBundle = bundles[0] ?? null;
  const previewRef = managedPreviewReference(activeBundle?.safeZonePreviewMediaId);
  const hookVideoRef = managedPreviewReference(activeBundle?.hookTeaserMediaId);

  const handleSafeZonePrecheck = async () => {
    const epId = Number(episodeIdInput);
    if (!Number.isInteger(epId) || epId <= 0 || !masterMediaId.trim()) {
      toast.error("请输入有效的 episodeId 与托管母带 mediaId");
      return;
    }
    try {
      setSubmitting(true);
      await supervisionPhase4bApi.precheckSafeZone(projectId, {
        episodeId: epId,
        platformProfile,
        masterVideoMediaId: masterMediaId.trim(),
      });
      toast.success("平台安全区预检完成");
      await loadAll();
    } catch (error) {
      toastApiError(error, "安全区预检失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handlePackageBundle = async () => {
    const epId = Number(episodeIdInput);
    if (!Number.isInteger(epId) || epId <= 0 || !masterMediaId.trim()) {
      toast.error("请输入有效的 episodeId 与托管母带 mediaId");
      return;
    }
    try {
      setSubmitting(true);
      const res = await supervisionPhase4bApi.packageBundle(projectId, {
        episodeId: epId,
        platformProfile,
        masterVideoMediaId: masterMediaId.trim(),
        coverTitle: coverTitle.trim() || undefined,
        hookDurationSec: Number(hookDurationSec) || 3,
      });
      toast.success(`商业发行包已封装（封面 ${res.coverCandidates.length} 张，状态 ${res.bundleStatus}）`);
      await loadAll();
    } catch (error) {
      toastApiError(error, "商业发行包封装失败");
    } finally {
      setSubmitting(false);
    }
  };

  const handleIngestAndAnalyze = async () => {
    const epId = Number(episodeIdInput);
    if (!Number.isInteger(epId) || epId <= 0) {
      toast.error("请输入有效的 episodeId");
      return;
    }
    try {
      setSubmitting(true);
      const curve = await supervisionPhase4bApi.ingestRetention(projectId, {
        episodeId: epId,
        platformProfile,
        sampleViews: Number(sampleViews) || 10000,
        hook3sRetentionRate: Number(hook3sRate) || 0,
        completionRate: Number(completionRate) || 0,
        paywallConversionRate: Number(paywallRate) || 0,
        timecodeBuckets: [
          { startMs: 0, endMs: 3000, retentionPct: Math.round((Number(hook3sRate) || 0.7) * 100) },
          { startMs: 3000, endMs: 6000, retentionPct: 58 },
          { startMs: 6000, endMs: 9000, retentionPct: Math.round((Number(completionRate) || 0.4) * 100) },
        ],
      });
      const attrList = await supervisionPhase4bApi.analyzeRetention(projectId, {
        telemetryId: curve.id,
        writeBackRecipeWeights: writeBackRecipe,
      });
      setAttributions(attrList);
      toast.success(`已完成 ${attrList.length} 个镜头的留存时间码归因`);
      await loadAll();
    } catch (error) {
      toastApiError(error, "留存曲线回填与归因失败");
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
              <PackageCheck className="size-5 text-primary" />
              多端投放安全区预检与商业发行包
            </h2>
            <p className="text-xs text-muted-foreground">
              事务外调用 FFprobe/FFmpeg/Java2D 生成热区 HUD 预览图、3 张标题封面与 3 秒钩子导流片。
            </p>
          </div>
          <Button variant="outline" onClick={loadAll} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新
          </Button>
        </div>

        <div className="mt-4 grid gap-3 p-1 md:grid-cols-5">
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="rel-ep">分集 ID</Label>
            <Input id="rel-ep" value={episodeIdInput} onChange={(e) => setEpisodeIdInput(e.target.value)} placeholder="episodeId" />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="rel-plat">投放平台</Label>
            <Select
              items={PLATFORM_PROFILE_ITEMS}
              value={platformProfile}
              onValueChange={(v) => setPlatformProfile(v as PlatformProfile)}
            >
              <SelectTrigger id="rel-plat">
                <SelectValue placeholder="选择平台" />
              </SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {PLATFORM_PROFILE_ITEMS.map((item) => (
                    <SelectItem key={item.value} value={item.value}>
                      {item.label}
                    </SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
          <div className="flex min-w-0 flex-col gap-2 md:col-span-2">
            <Label htmlFor="rel-media">托管母带媒体 ID</Label>
            <Input
              id="rel-media"
              value={masterMediaId}
              onChange={(e) => setMasterMediaId(e.target.value)}
              placeholder="UUID 或 media://"
            />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="rel-hook">钩子时长（秒）</Label>
            <Input id="rel-hook" value={hookDurationSec} onChange={(e) => setHookDurationSec(e.target.value)} />
          </div>
        </div>
        <div className="mt-3 flex flex-wrap items-center gap-2">
          <Input
            className="max-w-xs"
            aria-label="封面标题"
            value={coverTitle}
            onChange={(e) => setCoverTitle(e.target.value)}
            placeholder="可选：封面花字标题"
          />
          <Button variant="outline" onClick={handleSafeZonePrecheck} disabled={submitting}>
            <ShieldCheck className="size-4" />
            安全区预检
          </Button>
          <Button onClick={handlePackageBundle} disabled={submitting}>
            {submitting && <Loader2 className="size-4 animate-spin" />}
            封装发行包
          </Button>
        </div>

        {activeBundle && (
          <div className="mt-4 grid gap-4 lg:grid-cols-3">
            <div className="rounded-lg border border-border/20 bg-background/70 p-3">
              <div className="mb-2 flex items-center justify-between text-xs font-medium">
                <span>安全区 HUD 预览 · {activeBundle.platformProfile}</span>
                <Badge variant={activeBundle.safeZonePassed ? "secondary" : "destructive"}>
                  {activeBundle.safeZonePassed ? "通过" : "风险"}
                </Badge>
              </div>
              {previewRef ? (
                <div className="relative aspect-[9/16] max-h-64 w-full overflow-hidden rounded-lg bg-muted">
                  <SafeImage
                    src={previewRef}
                    alt={`${activeBundle.platformProfile} 安全区热区预览`}
                    className="size-full object-contain"
                  />
                </div>
              ) : (
                <div className="flex h-40 items-center justify-center text-xs text-muted-foreground">暂无预览图</div>
              )}
              <div className="mt-2 flex flex-wrap gap-2 text-xs text-muted-foreground">
                <span>字幕遮挡 {formatPct(activeBundle.subtitleOcclusionRisk)}</span>
                <span>ROI 遮挡 {formatPct(activeBundle.subjectRoiOcclusionRisk)}</span>
              </div>
            </div>

            <div className="rounded-lg border border-border/20 bg-background/70 p-3">
              <div className="mb-2 text-xs font-medium">封面候选（{activeBundle.coverCandidates.length} 张）</div>
              <div className="grid grid-cols-3 gap-2">
                {activeBundle.coverCandidates.map((cover) => {
                  const coverRef = managedPreviewReference(cover.mediaResourceId);
                  return (
                    <div key={cover.mediaResourceId} className="space-y-1">
                      {coverRef && (
                        <div className="relative aspect-[3/4] w-full overflow-hidden rounded-md bg-muted">
                          <SafeImage
                            src={coverRef}
                            alt={cover.label}
                            className="size-full object-cover"
                          />
                        </div>
                      )}
                      <div className="truncate text-xs text-muted-foreground">#{cover.variantIndex}</div>
                    </div>
                  );
                })}
              </div>
            </div>

            <div className="rounded-lg border border-border/20 bg-background/70 p-3">
              <div className="mb-2 flex items-center gap-1.5 text-xs font-medium">
                <Film className="size-4" />
                3 秒钩子导流片与合规清单
              </div>
              {hookVideoRef ? (
                <ManagedVideo src={hookVideoRef} controls playsInline preload="metadata" className="max-h-48 w-full rounded-md bg-muted" />
              ) : (
                <div className="flex h-32 items-center justify-center text-xs text-muted-foreground">尚未封装导流片</div>
              )}
              <div className="mt-2 text-xs text-muted-foreground">
                状态：{activeBundle.bundleStatus} · 合规：
                {activeBundle.complianceManifest?.complianceClean === false ? "含敏感词" : "清洁"}
              </div>
            </div>
          </div>
        )}
      </section>

      <section className="rounded-xl border border-border/30 bg-card/50 p-5 backdrop-blur-sm">
        <div className="space-y-1">
          <h2 className="flex items-center gap-2 text-lg font-semibold">
            <BarChart3 className="size-5 text-primary" />
            观众留存时间码归因飞轮
          </h2>
          <p className="text-xs text-muted-foreground">
            将平台留存曲线精确映射回具体镜头、叙事节拍与 ShotRecipe 配方权重。
          </p>
        </div>

        <div className="mt-4 grid gap-3 p-1 sm:grid-cols-4">
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="ret-views">样本播放量</Label>
            <Input id="ret-views" value={sampleViews} onChange={(e) => setSampleViews(e.target.value)} />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="ret-h3">3秒留存率</Label>
            <Input id="ret-h3" value={hook3sRate} onChange={(e) => setHook3sRate(e.target.value)} />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="ret-comp">完播率</Label>
            <Input id="ret-comp" value={completionRate} onChange={(e) => setCompletionRate(e.target.value)} />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="ret-pay">付费转化率</Label>
            <Input id="ret-pay" value={paywallRate} onChange={(e) => setPaywallRate(e.target.value)} />
          </div>
        </div>
        <div className="mt-3 flex flex-wrap items-center gap-4">
          <label className="flex items-center gap-2 text-xs">
            <Checkbox checked={writeBackRecipe} onCheckedChange={(v) => setWriteBackRecipe(Boolean(v))} />
            同步反写关联 ShotRecipe 权重
          </label>
          <Button variant="secondary" onClick={handleIngestAndAnalyze} disabled={submitting}>
            回填并归因至镜头
          </Button>
        </div>

        {playbook && (
          <div className="mt-4 grid gap-3 sm:grid-cols-4">
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="text-muted-foreground">已归因镜头</div>
              <div className="mt-1 text-xl font-semibold">{playbook.totalAnalyzedShots}</div>
            </div>
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="text-muted-foreground">爆款钩子</div>
              <div className="mt-1 text-xl font-semibold">{playbook.viralHookCount}</div>
            </div>
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="text-muted-foreground">掉人断崖</div>
              <div className="mt-1 text-xl font-semibold">{playbook.dropOffSpikeCount}</div>
            </div>
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="text-muted-foreground">已回填曲线</div>
              <div className="mt-1 text-xl font-semibold">{curves.length}</div>
            </div>
          </div>
        )}

        <div className="mt-4 space-y-2">
          {(attributions.length > 0 ? attributions : playbook?.topDropOffs ?? []).slice(0, 6).map((item) => (
            <div
              key={item.id}
              className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs"
            >
              <div>
                <span className="font-medium">镜头 #{item.shotId}</span>
                <span className="ml-2 text-muted-foreground">
                  {(item.startMs / 1000).toFixed(1)}s–{(item.endMs / 1000).toFixed(1)}s · 变化 {item.retentionDeltaPct}%
                </span>
                {item.playbookRecommendation && (
                  <div className="mt-0.5 text-muted-foreground">{item.playbookRecommendation}</div>
                )}
              </div>
              <Badge variant={ATTRIBUTION_CLASS_META[item.attributionClass].badgeVariant}>
                {ATTRIBUTION_CLASS_META[item.attributionClass].label}
              </Badge>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}
