"use client";

import { useCallback, useEffect, useState } from "react";
import Image from "next/image";
import { CheckCircle2, Layers, RefreshCw, Ruler, ShieldAlert } from "lucide-react";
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
  type AnchorMatrixView,
  type CompletenessGateReport,
  type ScaleLineupBoardView,
  type ShotReferencePackView,
} from "@/lib/api/supervision-phase4a";
import { toastApiError } from "@/lib/api/toast-api-error";
import { recommendAnchorSlotForAzimuth } from "@/lib/supervision-phase4a-helpers";

interface Props {
  projectId: number;
}

const TARGET_KIND_ITEMS = [
  { value: "CHARACTER_VARIANT", label: "角色变体 CHARACTER_VARIANT" },
  { value: "PROP", label: "道具 PROP" },
];

const SCALE_ITEMS = [
  { value: "MS", label: "中景 MS" },
  { value: "FS", label: "全景 FS" },
  { value: "WS", label: "远景 WS" },
  { value: "MCU", label: "近景 MCU" },
  { value: "CU", label: "特写 CU" },
  { value: "ECU", label: "大特写 ECU" },
];

const TIER_ITEMS = [
  { value: "S_HERO", label: "S_HERO 主打高光" },
  { value: "A_CORE", label: "A_CORE 核心叙事" },
  { value: "B_TRANSITION", label: "B_TRANSITION 过渡" },
];

export function TurnaroundAnchorMatrixPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(false);
  const [anchors, setAnchors] = useState<AnchorMatrixView[]>([]);
  const [lineups, setLineups] = useState<ScaleLineupBoardView[]>([]);
  const [gateReport, setGateReport] = useState<CompletenessGateReport | null>(null);
  const [refPack, setRefPack] = useState<ShotReferencePackView | null>(null);
  const [lineupPreviewUrl, setLineupPreviewUrl] = useState<string | null>(null);
  const [headPlateUrl, setHeadPlateUrl] = useState<string | null>(null);
  const [tailPlateUrl, setTailPlateUrl] = useState<string | null>(null);

  const [targetKind, setTargetKind] = useState<"CHARACTER_VARIANT" | "PROP">("CHARACTER_VARIANT");
  const [targetId, setTargetId] = useState("");
  const [frontMediaId, setFrontMediaId] = useState("");
  const [side3qMediaId, setSide3qMediaId] = useState("");
  const [backMediaId, setBackMediaId] = useState("");
  const [exprMediaId, setExprMediaId] = useState("");
  const [propMediaId, setPropMediaId] = useState("");
  const [heightCm, setHeightCm] = useState("178");
  const [bodyRatioTag, setBodyRatioTag] = useState("7.5头身");

  const [boardCode, setBoardCode] = useState("MAIN_CAST_V1");
  const [boardTitle, setBoardTitle] = useState("主角团身高比例尺标定板");
  const [boardMemberIds, setBoardMemberIds] = useState("");

  const [shotId, setShotId] = useState("");
  const [azimuthDeg, setAzimuthDeg] = useState("60");
  const [scaleCode, setScaleCode] = useState("MS");
  const [shotTier, setShotTier] = useState<"S_HERO" | "A_CORE" | "B_TRANSITION">("A_CORE");
  const [maxSlotBudget, setMaxSlotBudget] = useState("4");
  const [packVariantIds, setPackVariantIds] = useState("");
  const [packBackdropId, setPackBackdropId] = useState("");

  const resolvePreview = useCallback(async (mediaId: string | null | undefined, setter: (v: string | null) => void) => {
    setter(null);
    if (!mediaId) {
      return;
    }
    try {
      const access = await accessMedia(mediaId);
      setter(resolveMediaUrl(access.url) ?? null);
    } catch {
      setter(null);
    }
  }, []);

  const loadAll = useCallback(async () => {
    try {
      setLoading(true);
      const [anchorList, lineupList] = await Promise.all([
        supervisionPhase4aApi.listAnchors(projectId),
        supervisionPhase4aApi.listScaleLineups(projectId),
      ]);
      setAnchors(anchorList);
      setLineups(lineupList);
      if (lineupList.length > 0 && lineupList[0].renderedLineupMediaId) {
        await resolvePreview(lineupList[0].renderedLineupMediaId, setLineupPreviewUrl);
      }
    } catch (error) {
      toastApiError(error, "加载定妆锚点矩阵失败");
    } finally {
      setLoading(false);
    }
  }, [projectId, resolvePreview]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleSaveAnchor = async () => {
    const tid = Number(targetId);
    if (!tid) {
      toast.warning("请填写目标 ID");
      return;
    }
    try {
      setLoading(true);
      await supervisionPhase4aApi.upsertAnchor(projectId, {
        targetKind,
        targetId: tid,
        frontMediaId: frontMediaId.trim() || undefined,
        side3qMediaId: side3qMediaId.trim() || undefined,
        backMediaId: backMediaId.trim() || undefined,
        expressionGridMediaId: exprMediaId.trim() || undefined,
        propDetailMediaId: propMediaId.trim() || undefined,
        heightCm: heightCm.trim() ? Number(heightCm) : undefined,
        bodyRatioTag: bodyRatioTag.trim() || undefined,
      });
      toast.success("已保存定妆锚点矩阵并重算完备度");
      await loadAll();
    } catch (error) {
      toastApiError(error, "保存定妆矩阵失败");
    } finally {
      setLoading(false);
    }
  };

  const handleGateCheck = async () => {
    const tid = Number(targetId);
    if (!tid) {
      toast.warning("请填写目标 ID");
      return;
    }
    try {
      setLoading(true);
      const report = await supervisionPhase4aApi.checkAnchorCompleteness(projectId, {
        targetKind,
        targetId: tid,
        cameraAzimuthDeg: Number(azimuthDeg) || 0,
        shotScaleCode: scaleCode,
        shotTier,
      });
      setGateReport(report);
      await loadAll();
    } catch (error) {
      toastApiError(error, "执行完备度门禁校验失败");
    } finally {
      setLoading(false);
    }
  };

  const handleComposeLineup = async () => {
    const ids = boardMemberIds
      .split(/[,，\s]+/)
      .map((s) => Number(s.trim()))
      .filter((n) => Number.isFinite(n) && n > 0);
    if (ids.length === 0) {
      toast.warning("请填写至少一个角色变体 ID（逗号分隔）");
      return;
    }
    try {
      setLoading(true);
      const board = await supervisionPhase4aApi.composeScaleLineup(projectId, {
        boardCode: boardCode.trim(),
        title: boardTitle.trim(),
        members: ids.map((id) => ({ targetId: id })),
      });
      toast.success("已合成身高比例尺标定板");
      await resolvePreview(board.renderedLineupMediaId, setLineupPreviewUrl);
      await loadAll();
    } catch (error) {
      toastApiError(error, "合成身高比例板失败");
    } finally {
      setLoading(false);
    }
  };

  const handleCompileRefPack = async () => {
    const sid = Number(shotId);
    if (!sid) {
      toast.warning("请填写镜头 ID");
      return;
    }
    const actorIds = packVariantIds
      .split(/[,，\s]+/)
      .map((s) => Number(s.trim()))
      .filter((n) => Number.isFinite(n) && n > 0);
    try {
      setLoading(true);
      const pack = await supervisionPhase4aApi.compileRefPack(projectId, {
        shotId: sid,
        cameraAzimuthDeg: Number(azimuthDeg) || 0,
        shotScaleCode: scaleCode,
        shotTier,
        maxSlotBudget: Number(maxSlotBudget) || 4,
        sceneBackdropMediaId: packBackdropId.trim() || undefined,
        actors: actorIds.length > 0 ? actorIds.map((id) => ({ characterVariantId: id, facingDeg: 0 })) : undefined,
      });
      setRefPack(pack);
      await Promise.all([
        resolvePreview(pack.photobashedHeadPlateMediaId, setHeadPlateUrl),
        resolvePreview(pack.photobashedTailPlateMediaId, setTailPlateUrl),
      ]);
      toast.success("已生成机位感知参考包与首尾防串脸锚定板");
    } catch (error) {
      toastApiError(error, "装配参考包失败");
    } finally {
      setLoading(false);
    }
  };

  const predictedSlot = recommendAnchorSlotForAzimuth(Number(azimuthDeg) || 0, 0, scaleCode);

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <div className="flex items-center gap-2">
          <Layers className="size-4 text-primary" />
          <span className="font-medium">多视角定妆锚点矩阵与机位感知参考图装配</span>
          <Badge variant="outline">{anchors.length} 项锚点</Badge>
          <Badge variant="secondary">当前机位优选：{predictedSlot}</Badge>
        </div>
        <Button variant="outline" onClick={loadAll} disabled={loading}>
          <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
          刷新
        </Button>
      </div>

      <div className="grid gap-4 lg:grid-cols-2">
        <section className="space-y-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <h3 className="text-sm font-semibold">定妆矩阵配置与完备度 Gate</h3>
          <div className="grid gap-3 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-2">
              <Label>目标类型</Label>
              <Select
                items={TARGET_KIND_ITEMS}
                value={targetKind}
                onValueChange={(v) => setTargetKind(v as "CHARACTER_VARIANT" | "PROP")}
              >
                <SelectTrigger className="w-full">
                  <SelectValue placeholder="选择目标类型" />
                </SelectTrigger>
                <SelectContent>
                  <SelectGroup>
                    {TARGET_KIND_ITEMS.map((item) => (
                      <SelectItem key={item.value} value={item.value}>
                        {item.label}
                      </SelectItem>
                    ))}
                  </SelectGroup>
                </SelectContent>
              </Select>
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-anchor-target-id">目标 ID（变体或道具）</Label>
              <Input
                id="p4a-anchor-target-id"
                value={targetId}
                onChange={(e) => setTargetId(e.target.value)}
                placeholder="例如：101"
              />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-front-media">正视图 Media ID</Label>
              <Input id="p4a-front-media" value={frontMediaId} onChange={(e) => setFrontMediaId(e.target.value)} placeholder="托管 UUID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-side-media">3/4 侧视图 Media ID</Label>
              <Input id="p4a-side-media" value={side3qMediaId} onChange={(e) => setSide3qMediaId(e.target.value)} placeholder="托管 UUID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-back-media">背视图 Media ID</Label>
              <Input id="p4a-back-media" value={backMediaId} onChange={(e) => setBackMediaId(e.target.value)} placeholder="托管 UUID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-expr-media">表情九宫格 Media ID</Label>
              <Input id="p4a-expr-media" value={exprMediaId} onChange={(e) => setExprMediaId(e.target.value)} placeholder="托管 UUID" />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-prop-media">道具细节图 Media ID</Label>
              <Input id="p4a-prop-media" value={propMediaId} onChange={(e) => setPropMediaId(e.target.value)} placeholder="托管 UUID" />
            </div>
            <div className="grid grid-cols-2 gap-2">
              <div className="flex min-w-0 flex-col gap-2">
                <Label htmlFor="p4a-height">身高 (cm)</Label>
                <Input id="p4a-height" value={heightCm} onChange={(e) => setHeightCm(e.target.value)} />
              </div>
              <div className="flex min-w-0 flex-col gap-2">
                <Label htmlFor="p4a-ratio">头身比</Label>
                <Input id="p4a-ratio" value={bodyRatioTag} onChange={(e) => setBodyRatioTag(e.target.value)} />
              </div>
            </div>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button onClick={handleSaveAnchor} disabled={loading}>保存矩阵</Button>
            <Button variant="outline" onClick={handleGateCheck} disabled={loading}>完备度门禁校验</Button>
          </div>
          {gateReport && (
            <div className="rounded-lg border border-border/20 bg-background/70 p-3 text-sm">
              <div className="flex items-center gap-2 font-medium">
                {gateReport.gatePassed ? (
                  <CheckCircle2 className="size-4 text-emerald-500" />
                ) : (
                  <ShieldAlert className="size-4 text-destructive" />
                )}
                <span>评分 {gateReport.completenessScore} / 100</span>
                <Badge variant={gateReport.gatePassed ? "secondary" : "destructive"}>
                  {gateReport.gatePassed ? "通过" : "缺失阻塞"}
                </Badge>
              </div>
              <p className="mt-1 text-xs text-muted-foreground">{gateReport.diagnosis}</p>
            </div>
          )}
        </section>

        <section className="space-y-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <h3 className="flex items-center gap-2 text-sm font-semibold">
            <Ruler className="size-4 text-primary" />
            身高比例尺合成板
          </h3>
          <div className="grid gap-3 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-board-code">比例板编码</Label>
              <Input id="p4a-board-code" value={boardCode} onChange={(e) => setBoardCode(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2">
              <Label htmlFor="p4a-board-title">比例板标题</Label>
              <Input id="p4a-board-title" value={boardTitle} onChange={(e) => setBoardTitle(e.target.value)} />
            </div>
            <div className="flex min-w-0 flex-col gap-2 sm:col-span-2">
              <Label htmlFor="p4a-board-members">成员角色变体 ID（逗号分隔）</Label>
              <Input id="p4a-board-members" value={boardMemberIds} onChange={(e) => setBoardMemberIds(e.target.value)} placeholder="1, 2, 3" />
            </div>
          </div>
          <Button onClick={handleComposeLineup} disabled={loading}>合成比例尺 PNG</Button>
          {lineupPreviewUrl ? (
            <div className="relative h-56 w-full overflow-hidden rounded-lg border border-border/20 bg-background/70">
              <Image src={lineupPreviewUrl} alt="角色身高比例尺合成板" fill className="object-contain" unoptimized />
            </div>
          ) : (
            <div className="rounded-lg border border-border/20 bg-background/70 p-4 text-xs text-muted-foreground">
              {lineups.length > 0 ? "已存在比例板记录，点击合成可更新预览。" : "暂无身高比例尺合成板。"}
            </div>
          )}
        </section>
      </div>

      <section className="space-y-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <h3 className="text-sm font-semibold">机位感知参考图装配与防串脸锚定板</h3>
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="p4a-pack-shot">镜头 ID</Label>
            <Input id="p4a-pack-shot" value={shotId} onChange={(e) => setShotId(e.target.value)} placeholder="分镜 ID" />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="p4a-pack-az">机位方位角 (°)</Label>
            <Input id="p4a-pack-az" value={azimuthDeg} onChange={(e) => setAzimuthDeg(e.target.value)} />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label>景别</Label>
            <Select items={SCALE_ITEMS} value={scaleCode} onValueChange={(v) => setScaleCode(v as string)}>
              <SelectTrigger className="w-full"><SelectValue placeholder="选择景别" /></SelectTrigger>
              <SelectContent><SelectGroup>{SCALE_ITEMS.map((i) => <SelectItem key={i.value} value={i.value}>{i.label}</SelectItem>)}</SelectGroup></SelectContent>
            </Select>
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label>镜头分级</Label>
            <Select items={TIER_ITEMS} value={shotTier} onValueChange={(v) => setShotTier(v as "S_HERO" | "A_CORE" | "B_TRANSITION")}>
              <SelectTrigger className="w-full"><SelectValue placeholder="选择分级" /></SelectTrigger>
              <SelectContent><SelectGroup>{TIER_ITEMS.map((i) => <SelectItem key={i.value} value={i.value}>{i.label}</SelectItem>)}</SelectGroup></SelectContent>
            </Select>
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="p4a-pack-budget">槽位预算上限</Label>
            <Input id="p4a-pack-budget" value={maxSlotBudget} onChange={(e) => setMaxSlotBudget(e.target.value)} />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="p4a-pack-actors">出场变体 ID（逗号分隔）</Label>
            <Input id="p4a-pack-actors" value={packVariantIds} onChange={(e) => setPackVariantIds(e.target.value)} placeholder="1, 2" />
          </div>
          <div className="flex min-w-0 flex-col gap-2 sm:col-span-2">
            <Label htmlFor="p4a-pack-bg">场景底图 Media ID（可选）</Label>
            <Input id="p4a-pack-bg" value={packBackdropId} onChange={(e) => setPackBackdropId(e.target.value)} placeholder="留空自动读取 SceneRig" />
          </div>
        </div>
        <Button onClick={handleCompileRefPack} disabled={loading}>编译并合成首尾锚定板</Button>

        {refPack && (
          <div className="space-y-3 rounded-lg border border-border/20 bg-background/70 p-3">
            <div className="flex flex-wrap items-center gap-2 text-sm">
              <Badge variant={refPack.readinessPassed ? "secondary" : "destructive"}>
                {refPack.readinessPassed ? "装配就绪" : "槽位待补"}
              </Badge>
              <span className="text-muted-foreground">{refPack.diagnosisText ?? "—"}</span>
            </div>
            <div className="grid gap-3 md:grid-cols-2">
              {headPlateUrl && (
                <div className="relative h-48 w-full overflow-hidden rounded-lg border border-border/20">
                  <Image src={headPlateUrl} alt="首帧实拍级锚定板" fill className="object-contain" unoptimized />
                </div>
              )}
              {tailPlateUrl && (
                <div className="relative h-48 w-full overflow-hidden rounded-lg border border-border/20">
                  <Image src={tailPlateUrl} alt="尾帧实拍级锚定板" fill className="object-contain" unoptimized />
                </div>
              )}
            </div>
          </div>
        )}
      </section>
    </div>
  );
}
