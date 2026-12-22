"use client";

import { useState } from "react";
import { CheckCircle2, Crosshair, Film, Scissors } from "lucide-react";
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
  supervisionPhase2bApi,
  type RepairLevel,
  type RepairPrescriptionView,
} from "@/lib/api/supervision-phase2b";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  formatTimestampMs,
  normalizeRegionBox,
  REPAIR_LEVEL_META,
} from "@/lib/supervision-phase2b-helpers";
import { formatDateTime, formatTargetLabel } from "./supervision-badges";

interface Props {
  projectId: number;
  prescriptions: RepairPrescriptionView[];
  onRefresh: () => Promise<void>;
}

const TARGET_KIND_OPTIONS = [
  { value: "shot", label: "分镜镜头" },
  { value: "assetItem", label: "子资产" },
  { value: "storyboardScene", label: "分镜场次" },
  { value: "scriptScene", label: "剧本场次" },
];

const REPAIR_LEVEL_OPTIONS = [
  { value: "AUTO", label: "自动意图路由（L1/L2/L3）" },
  { value: "L1_TIMELINE_AUDIO_TRIM", label: "L1 零算力时间线微调" },
  { value: "L2_ANCHORED_CONTROLLED_REGEN", label: "L2 锁锚点防退化微创重修" },
  { value: "L3_UPSTREAM_LINEAGE_DIRTY", label: "L3 上游血缘打回拆镜/改设定" },
];

export function Phase2bSurgicalRepairSection({ projectId, prescriptions, onRefresh }: Props) {
  const [targetKind, setTargetKind] = useState("shot");
  const [targetIdText, setTargetIdText] = useState("");
  const [frameMsText, setFrameMsText] = useState("1200");
  const [useRegionBox, setUseRegionBox] = useState(true);
  const [regionX, setRegionX] = useState("0.20");
  const [regionY, setRegionY] = useState("0.15");
  const [regionW, setRegionW] = useState("0.35");
  const [regionH, setRegionH] = useState("0.40");
  const [preferredLevel, setPreferredLevel] = useState("AUTO");
  const [comment, setComment] = useState("");
  const [compiling, setCompiling] = useState(false);

  const handleCompilePrescription = async () => {
    const parsedTargetId = Number(targetIdText.trim());
    if (!parsedTargetId || Number.isNaN(parsedTargetId)) {
      toast.error("请输入有效的目标数字 ID");
      return;
    }
    if (!comment.trim()) {
      toast.error("请填写导演口语审片反馈");
      return;
    }
    const regionBox = useRegionBox
      ? normalizeRegionBox({
          x: Number(regionX),
          y: Number(regionY),
          width: Number(regionW),
          height: Number(regionH),
        })
      : undefined;
    if (useRegionBox && !regionBox) {
      toast.error("画面框选坐标必须在 0..1 区间且不越界");
      return;
    }
    const frameTimestampMs = frameMsText.trim() ? Number(frameMsText.trim()) : undefined;
    try {
      setCompiling(true);
      await supervisionPhase2bApi.annotateAndCompileRepair(projectId, {
        targetKind,
        targetId: parsedTargetId,
        frameTimestampMs:
          frameTimestampMs != null && !Number.isNaN(frameTimestampMs)
            ? frameTimestampMs
            : undefined,
        regionBox: regionBox ?? undefined,
        directorComment: comment.trim(),
        preferredLevel: preferredLevel === "AUTO" ? undefined : (preferredLevel as RepairLevel),
      });
      toast.success("已编译并下发微创返修处方");
      setComment("");
      await onRefresh();
    } catch (error) {
      toastApiError(error, "编译微创返修处方失败");
    } finally {
      setCompiling(false);
    }
  };

  const handleAckPrescription = async (prescriptionId: number) => {
    try {
      await supervisionPhase2bApi.ackRepairPrescription(projectId, prescriptionId, {
        status: "APPLIED",
        ackNote: "工作台已确认执行微创返修处方",
      });
      toast.success("处方已标记执行完成");
      await onRefresh();
    } catch (error) {
      toastApiError(error, "更新处方回执失败");
    }
  };

  const handleApplyL1ToTimeline = async (prescriptionId: number) => {
    try {
      await supervisionPhase2bApi.applyL1PrescriptionToTimeline(projectId, prescriptionId);
      toast.success("已将 L1 裁剪与 J/L-Cut 补丁同步至声明式时间线并标脏待重渲染");
      await onRefresh();
    } catch (error) {
      toastApiError(error, "应用 L1 处方至多轨时间线失败");
    }
  };

  return (
    <div className="grid gap-4 lg:grid-cols-12">
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-4 lg:col-span-5">
        <div className="flex items-center gap-2">
          <Crosshair className="size-4 text-primary" />
          <h3 className="text-base font-medium">帧级框选意图编译器</h3>
        </div>
        <div className="grid gap-3 sm:grid-cols-2">
          <div className="flex min-w-0 flex-col gap-2">
            <Label>目标类型</Label>
            <Select
              items={TARGET_KIND_OPTIONS}
              value={targetKind}
              onValueChange={(val) => {
                if (val) {
                  setTargetKind(val);
                }
              }}
            >
              <SelectTrigger className="w-full">
                <SelectValue placeholder="选择目标类型" />
              </SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {TARGET_KIND_OPTIONS.map((item) => (
                    <SelectItem key={item.value} value={item.value}>
                      {item.label}
                    </SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="repair-target-id">目标 ID</Label>
            <Input
              id="repair-target-id"
              placeholder="例如 102"
              value={targetIdText}
              onChange={(e) => setTargetIdText(e.target.value)}
            />
          </div>
        </div>

        <div className="grid gap-3 sm:grid-cols-2">
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="repair-frame-ms">问题帧时间戳（ms）</Label>
            <Input
              id="repair-frame-ms"
              value={frameMsText}
              onChange={(e) => setFrameMsText(e.target.value)}
            />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label>返修路由策略</Label>
            <Select
              items={REPAIR_LEVEL_OPTIONS}
              value={preferredLevel}
              onValueChange={(val) => {
                if (val) {
                  setPreferredLevel(val);
                }
              }}
            >
              <SelectTrigger className="w-full">
                <SelectValue placeholder="选择路由级别" />
              </SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  {REPAIR_LEVEL_OPTIONS.map((item) => (
                    <SelectItem key={item.value} value={item.value}>
                      {item.label}
                    </SelectItem>
                  ))}
                </SelectGroup>
              </SelectContent>
            </Select>
          </div>
        </div>

        <div className="space-y-2">
          <div className="flex items-center justify-between">
            <Label>归一化画面框选（0..1）</Label>
            <Button
              size="xs"
              variant="outline"
              onClick={() => setUseRegionBox((prev) => !prev)}
            >
              {useRegionBox ? "关闭局部框选" : "开启局部框选"}
            </Button>
          </div>
          {useRegionBox && (
            <div className="grid grid-cols-4 gap-2">
              <Input aria-label="框选 X" value={regionX} onChange={(e) => setRegionX(e.target.value)} placeholder="x" />
              <Input aria-label="框选 Y" value={regionY} onChange={(e) => setRegionY(e.target.value)} placeholder="y" />
              <Input aria-label="框选宽度" value={regionW} onChange={(e) => setRegionW(e.target.value)} placeholder="w" />
              <Input aria-label="框选高度" value={regionH} onChange={(e) => setRegionH(e.target.value)} placeholder="h" />
            </div>
          )}
        </div>

        <div className="flex min-w-0 flex-col gap-2">
          <Label htmlFor="repair-comment">导演口语反馈</Label>
          <Textarea
            id="repair-comment"
            rows={3}
            placeholder="例如：尾段停顿太长切点割裂（自动走 L1），或 1.2s 右手穿帮但光影合格（自动走 L2 锁帧微创）"
            value={comment}
            onChange={(e) => setComment(e.target.value)}
          />
        </div>

        <Button onClick={handleCompilePrescription} disabled={compiling}>
          <Scissors className="size-4" />
          编译微创返修处方
        </Button>
      </div>

      <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3 lg:col-span-7">
        <h3 className="text-base font-medium">三级微创返修处方队列（{prescriptions.length}）</h3>
        {prescriptions.length === 0 ? (
          <div className="rounded-lg border border-border/20 bg-background/70 p-4 text-sm text-muted-foreground">
            暂无微创返修处方。提交帧级批注后将自动输出 L1 时间线参数、L2 锁锚点契约或 L3 血缘标脏清单。
          </div>
        ) : (
          <div className="space-y-3">
            {prescriptions.map((item) => {
              const meta = REPAIR_LEVEL_META[item.repairLevel] ?? {
                label: item.repairLevel,
                shortLabel: item.repairLevel,
                variant: "outline" as const,
              };
              return (
                <div
                  key={item.id}
                  className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-2"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex flex-wrap items-center gap-2">
                      <Badge variant={meta.variant}>{meta.label}</Badge>
                      <Badge variant="outline">
                        {formatTargetLabel(item.targetKind, item.targetId)}
                      </Badge>
                      <span className="text-xs text-muted-foreground">
                        锚点 {formatTimestampMs(item.frameTimestampMs)} · 预估 {item.estimatedComputeUnits} 单元
                      </span>
                    </div>
                    <div className="flex items-center gap-2">
                      <Badge variant="outline">{item.status}</Badge>
                      {item.status === "ISSUED" &&
                        item.repairLevel === "L1_TIMELINE_AUDIO_TRIM" &&
                        item.targetKind === "shot" && (
                          <Button
                            size="xs"
                            variant="secondary"
                            onClick={() => handleApplyL1ToTimeline(item.id)}
                          >
                            <Film className="size-3.5" />
                            应用至时间线
                          </Button>
                        )}
                      {item.status === "ISSUED" && (
                        <Button size="xs" variant="outline" onClick={() => handleAckPrescription(item.id)}>
                          <CheckCircle2 className="size-3.5" />
                          标记已执行
                        </Button>
                      )}
                    </div>
                  </div>
                  <p className="text-sm">{item.intentSummary}</p>
                  <div className="text-xs text-muted-foreground">
                    {formatDateTime(item.createTime)}
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
