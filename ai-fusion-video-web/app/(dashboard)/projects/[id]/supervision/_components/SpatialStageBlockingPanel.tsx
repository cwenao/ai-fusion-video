"use client";

import { useState } from "react";
import Image from "next/image";
import { AlertTriangle, CheckCircle2, Compass, Layers, Wand2 } from "lucide-react";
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
  supervisionPhase3aApi,
  type BlockingDetailView,
  type SceneSpatialValidationReport,
} from "@/lib/api/supervision-phase3a";
import { toastApiError } from "@/lib/api/toast-api-error";
import { describePropSide } from "@/lib/supervision-phase3a-helpers";

interface Props {
  projectId: number;
}

const RIG_PRESETS = [
  { value: "TWO_SHOT", label: "双人同框 TWO_SHOT" },
  { value: "OTS_A_TO_B", label: "过肩 A→B" },
  { value: "OTS_B_TO_A", label: "过肩 B→A" },
  { value: "ESTABLISHING", label: "建立镜 ESTABLISHING" },
  { value: "SINGLE_CU", label: "单人特写 SINGLE_CU" },
];

const HAND_OPTIONS = [
  { value: "NONE", label: "无持物" },
  { value: "RIGHT", label: "右手" },
  { value: "LEFT", label: "左手" },
  { value: "BOTH", label: "双手" },
];

export function SpatialStageBlockingPanel({ projectId }: Props) {
  const [sceneId, setSceneId] = useState("");
  const [shotId, setShotId] = useState("");
  const [camX, setCamX] = useState("5");
  const [camZ, setCamZ] = useState("1");
  const [lookAtX, setLookAtX] = useState("5");
  const [lookAtZ, setLookAtZ] = useState("5");
  const [fovDeg, setFovDeg] = useState("55");
  const [rigPreset, setRigPreset] = useState<"ESTABLISHING" | "OTS_A_TO_B" | "OTS_B_TO_A" | "TWO_SHOT" | "SINGLE_CU">("TWO_SHOT");
  const [actorAId, setActorAId] = useState("");
  const [actorAX, setActorAX] = useState("3");
  const [actorAZ, setActorAZ] = useState("5");
  const [actorAHand, setActorAHand] = useState<"LEFT" | "RIGHT" | "BOTH" | "NONE">("RIGHT");
  const [actorBId, setActorBId] = useState("");
  const [actorBX, setActorBX] = useState("7");
  const [actorBZ, setActorBZ] = useState("5");
  const [firstKfId, setFirstKfId] = useState("");
  const [lastKfId, setLastKfId] = useState("");
  const [syncPrompt, setSyncPrompt] = useState(true);

  const [detail, setDetail] = useState<BlockingDetailView | null>(null);
  const [validation, setValidation] = useState<SceneSpatialValidationReport | null>(null);
  const [guideUrl, setGuideUrl] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const refreshGuidePreview = async (mediaId: string | null | undefined) => {
    setGuideUrl(null);
    if (!mediaId) {
      return;
    }
    try {
      const access = await accessMedia(mediaId);
      setGuideUrl(resolveMediaUrl(access.url) ?? null);
    } catch {
      // 预览签发失败时保留托管 ID
    }
  };

  const handleLoadShot = async () => {
    const sid = Number(shotId);
    if (!sid) {
      toast.warning("请填写镜头 ID");
      return;
    }
    try {
      setBusy(true);
      const res = await supervisionPhase3aApi.getBlockingDetail(projectId, sid);
      setDetail(res);
      await refreshGuidePreview(res.anchorPair?.stageGuideMediaId);
    } catch (error) {
      toastApiError(error, "加载舞台走位详情失败");
    } finally {
      setBusy(false);
    }
  };

  const handleSaveBlocking = async () => {
    const sid = Number(shotId);
    if (!sid) {
      toast.warning("请填写镜头 ID");
      return;
    }
    const actors = [];
    if (actorAId.trim()) {
      actors.push({
        assetId: Number(actorAId),
        label: "角色A",
        x: Number(actorAX) || 3,
        z: Number(actorAZ) || 5,
        facingDeg: 180,
        heldPropHand: actorAHand,
      });
    }
    if (actorBId.trim()) {
      actors.push({
        assetId: Number(actorBId),
        label: "角色B",
        x: Number(actorBX) || 7,
        z: Number(actorBZ) || 5,
        facingDeg: 0,
        heldPropHand: "NONE" as const,
      });
    }
    try {
      setBusy(true);
      const saved = await supervisionPhase3aApi.upsertBlockingPlan(projectId, {
        sceneId: sceneId.trim() ? Number(sceneId) : undefined,
        shotId: sid,
        primaryAxisAAssetId: actorAId.trim() ? Number(actorAId) : undefined,
        primaryAxisBAssetId: actorBId.trim() ? Number(actorBId) : undefined,
        actors,
        camera: {
          camX: Number(camX) || 0,
          camZ: Number(camZ) || 0,
          lookAtX: Number(lookAtX) || 5,
          lookAtZ: Number(lookAtZ) || 5,
          fovDeg: Number(fovDeg) || 55,
          elevation: "EYE_LEVEL",
          rigPreset,
        },
      });
      setDetail((prev) => ({ plan: saved, anchorPair: prev?.anchorPair ?? null }));
      toast.success("舞台走位与几何投影已保存");
    } catch (error) {
      toastApiError(error, "保存舞台走位失败");
    } finally {
      setBusy(false);
    }
  };

  const handleValidateScene = async () => {
    const scId = Number(sceneId);
    if (!scId) {
      toast.warning("请填写场次 ID");
      return;
    }
    try {
      setBusy(true);
      const report = await supervisionPhase3aApi.validateSceneSpatial(projectId, scId);
      setValidation(report);
      toast.success(report.geometricPassed ? "整场 180° 轴线几何通过" : `检出 ${report.axisCrossCount} 处越轴 / ${report.teleportCount} 处瞬移`);
    } catch (error) {
      toastApiError(error, "校验整场轴线连续性失败");
    } finally {
      setBusy(false);
    }
  };

  const handleComposeGuide = async () => {
    const sid = Number(shotId);
    if (!sid) {
      toast.warning("请填写镜头 ID");
      return;
    }
    try {
      setBusy(true);
      const anchor = await supervisionPhase3aApi.composeKeyframes(projectId, {
        shotId: sid,
        firstKeyframeMediaId: firstKfId.trim() || undefined,
        lastKeyframeMediaId: lastKfId.trim() || undefined,
        syncToPromptSpec: syncPrompt,
      });
      setDetail((prev) => (prev ? { ...prev, anchorPair: anchor } : null));
      await refreshGuidePreview(anchor.stageGuideMediaId);
      toast.success("双联空间引导图已渲染并绑定");
    } catch (error) {
      toastApiError(error, "渲染空间引导图失败");
    } finally {
      setBusy(false);
    }
  };

  const handleApplySuggestedCam = (x: number, z: number) => {
    setCamX(String(x));
    setCamZ(String(z));
    toast.info(`已填入镜像修正机位 (${x}, ${z})，点击保存走位生效`);
  };

  return (
    <div className="space-y-6">
      <section className="space-y-4 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <Compass className="size-4 text-primary" />
              <h2 className="text-base font-semibold">2.5D 舞台走位与首尾关键帧锚定</h2>
            </div>
            <p className="text-xs text-muted-foreground">
              右手平面坐标系几何投影、180° 正反打轴线防跳轴、持物左右手防镜像与双联导图编译。
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Button variant="outline" onClick={handleLoadShot} disabled={busy}>读取镜头</Button>
            <Button variant="outline" onClick={handleValidateScene} disabled={busy}>校验整场轴线</Button>
            <Button onClick={handleSaveBlocking} disabled={busy}>保存走位</Button>
          </div>
        </div>

        <div className="grid gap-3 md:grid-cols-4">
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label htmlFor="p3a-sc-id">场次 ID</Label>
            <Input id="p3a-sc-id" type="number" value={sceneId} onChange={(e) => setSceneId(e.target.value)} />
          </div>
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label htmlFor="p3a-sh-id">镜头 ID</Label>
            <Input id="p3a-sh-id" type="number" value={shotId} onChange={(e) => setShotId(e.target.value)} />
          </div>
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label>机位预设</Label>
            <Select items={RIG_PRESETS} value={rigPreset} onValueChange={(v) => v && setRigPreset(v as typeof rigPreset)}>
              <SelectTrigger><SelectValue placeholder="机位预设" /></SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {RIG_PRESETS.map((p) => (
                    <SelectItem key={p.value} value={p.value}>{p.label}</SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label htmlFor="p3a-fov">视场角 FOV°</Label>
            <Input id="p3a-fov" type="number" value={fovDeg} onChange={(e) => setFovDeg(e.target.value)} />
          </div>
        </div>

        <div className="grid gap-3 md:grid-cols-4">
          <Input aria-label="Cam X" placeholder="Cam X (m)" value={camX} onChange={(e) => setCamX(e.target.value)} />
          <Input aria-label="Cam Z" placeholder="Cam Z (m)" value={camZ} onChange={(e) => setCamZ(e.target.value)} />
          <Input aria-label="LookAt X" placeholder="LookAt X (m)" value={lookAtX} onChange={(e) => setLookAtX(e.target.value)} />
          <Input aria-label="LookAt Z" placeholder="LookAt Z (m)" value={lookAtZ} onChange={(e) => setLookAtZ(e.target.value)} />
        </div>

        <div className="grid gap-3 md:grid-cols-2">
          <div className="grid grid-cols-4 gap-2 rounded-lg border border-border/20 bg-background/70 p-3">
            <Input aria-label="角色A资产ID" placeholder="角色A ID" value={actorAId} onChange={(e) => setActorAId(e.target.value)} />
            <Input aria-label="角色A X" placeholder="A.x" value={actorAX} onChange={(e) => setActorAX(e.target.value)} />
            <Input aria-label="角色A Z" placeholder="A.z" value={actorAZ} onChange={(e) => setActorAZ(e.target.value)} />
            <Select items={HAND_OPTIONS} value={actorAHand} onValueChange={(v) => v && setActorAHand(v as typeof actorAHand)}>
              <SelectTrigger><SelectValue placeholder="持物手" /></SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {HAND_OPTIONS.map((h) => (
                    <SelectItem key={h.value} value={h.value}>{h.label}</SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
          <div className="grid grid-cols-3 gap-2 rounded-lg border border-border/20 bg-background/70 p-3">
            <Input aria-label="角色B资产ID" placeholder="角色B ID" value={actorBId} onChange={(e) => setActorBId(e.target.value)} />
            <Input aria-label="角色B X" placeholder="B.x" value={actorBX} onChange={(e) => setActorBX(e.target.value)} />
            <Input aria-label="角色B Z" placeholder="B.z" value={actorBZ} onChange={(e) => setActorBZ(e.target.value)} />
          </div>
        </div>

        <div className="grid gap-3 md:grid-cols-[1fr_1fr_auto_auto] items-end">
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label htmlFor="p3a-kf1">首关键帧 mediaId</Label>
            <Input id="p3a-kf1" value={firstKfId} onChange={(e) => setFirstKfId(e.target.value)} placeholder="同项目托管 UUID" />
          </div>
          <div className="flex flex-col gap-1.5 min-w-0">
            <Label htmlFor="p3a-kf2">尾关键帧 mediaId</Label>
            <Input id="p3a-kf2" value={lastKfId} onChange={(e) => setLastKfId(e.target.value)} placeholder="同项目托管 UUID" />
          </div>
          <label className="flex h-9 items-center gap-2 text-xs text-muted-foreground">
            <input type="checkbox" checked={syncPrompt} onChange={(e) => setSyncPrompt(e.target.checked)} />
            同步 8 维槽位
          </label>
          <Button variant="secondary" onClick={handleComposeGuide} disabled={busy}>
            <Layers className="size-4" />合成双联导图
          </Button>
        </div>
      </section>

      {validation && (
        <section className="space-y-2 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
          <div className="flex items-center gap-2 text-sm font-semibold">
            {validation.geometricPassed ? (
              <CheckCircle2 className="size-4 text-primary" />
            ) : (
              <AlertTriangle className="size-4 text-destructive" />
            )}
            场次 #{validation.sceneId} 校验：{validation.shotCount} 个镜头 · 越轴 {validation.axisCrossCount} · 瞬移 {validation.teleportCount}
          </div>
          {validation.issues.map((issue, idx) => (
            <div key={`${issue.code}-${idx}`} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/20 bg-background/70 p-3 text-xs">
              <div className="space-y-1">
                <Badge variant="destructive">{issue.code}</Badge>
                <p>{issue.message}</p>
              </div>
              {issue.suggestedCamX != null && issue.suggestedCamZ != null && (
                <Button
                  variant="outline"
                  size="sm"
                  onClick={() => handleApplySuggestedCam(issue.suggestedCamX!, issue.suggestedCamZ!)}
                >
                  <Wand2 className="size-3.5" />采纳镜像机位 ({issue.suggestedCamX}, {issue.suggestedCamZ})
                </Button>
              )}
            </div>
          ))}
        </section>
      )}

      {detail?.plan && (
        <section className="grid gap-4 lg:grid-cols-2">
          <div className="space-y-2 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <h3 className="text-sm font-semibold">确定性几何投影结果</h3>
            <div className="text-xs text-muted-foreground">{detail.plan.projection.compiledFramingAxisClause}</div>
            <div className="text-xs font-medium">{detail.plan.projection.handednessGuardClause}</div>
            <div className="space-y-1.5">
              {detail.plan.projection.actors.map((a, idx) => (
                <div key={`${a.assetId ?? idx}`} className="flex items-center justify-between rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs">
                  <span>{a.label} ({a.screenSlot}, x={a.screenX})</span>
                  <Badge variant="outline">
                    {a.viewAngle} · {a.heldPropHand}/{describePropSide(a.propScreenSide)}
                  </Badge>
                </div>
              ))}
            </div>
          </div>

          <div className="space-y-2 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
            <h3 className="text-sm font-semibold">2.5D 双联空间导图预览</h3>
            {guideUrl ? (
              <div className="relative aspect-video w-full overflow-hidden rounded-lg border border-border/20 bg-muted">
                <Image src={guideUrl} alt="2.5D 舞台双联引导图" fill className="object-contain" unoptimized />
              </div>
            ) : (
              <div className="flex aspect-video items-center justify-center rounded-lg border border-border/20 bg-background/70 text-xs text-muted-foreground">
                {detail.anchorPair?.stageGuideMediaId
                  ? `已绑定导图：${detail.anchorPair.stageGuideMediaId}`
                  : "尚未渲染双联空间导图"}
              </div>
            )}
          </div>
        </section>
      )}
    </div>
  );
}
