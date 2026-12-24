"use client";

import { useState } from "react";
import {
  AlertTriangle,
  CheckCircle2,
  LockOpen,
  Play,
  ShieldCheck,
  Video,
} from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  supervisionApi,
  type GateReport,
  type LeaseView,
  type MediaPrecheckReport,
} from "@/lib/api/supervision";
import { toastApiError } from "@/lib/api/toast-api-error";
import { formatDateTime, formatTargetLabel } from "./supervision-badges";

interface Props {
  projectId: number;
  gateReport: GateReport | null;
  prechecks: MediaPrecheckReport[];
  leases: LeaseView[];
  onGateReportChange: (report: GateReport) => void;
  onRefresh: () => Promise<void>;
}

export function GatesPrecheckPanel({
  projectId,
  gateReport,
  prechecks,
  leases,
  onGateReportChange,
  onRefresh,
}: Props) {
  const [evaluating, setEvaluating] = useState(false);
  const [releasingId, setReleasingId] = useState<number | null>(null);

  const runGateCheck = async (requireMediaReady: boolean) => {
    try {
      setEvaluating(true);
      const report = await supervisionApi.evaluateGates(projectId, { requireMediaReady });
      onGateReportChange(report);
      if (report.passed) {
        toast.success("四维确定性结构 Gate 全部通过");
      } else {
        toast.warning(`检出 ${report.blockers.length} 项结构 Gate 阻塞项`);
      }
    } catch (error) {
      toastApiError(error, "执行确定性 Gate 核验失败");
    } finally {
      setEvaluating(false);
    }
  };

  const handleReleaseLease = async (lease: LeaseView) => {
    try {
      setReleasingId(lease.leaseId);
      await supervisionApi.releaseLease(projectId, {
        leaseId: lease.leaseId,
        force: true,
      });
      toast.success("已释放目标写入租约");
      await onRefresh();
    } catch (error) {
      toastApiError(error, "释放租约失败");
    } finally {
      setReleasingId(null);
    }
  };

  return (
    <div className="space-y-6">
      {/* 确定性四维结构 Gate */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h3 className="text-base font-semibold flex items-center gap-2">
              <ShieldCheck className="size-4 text-primary" />
              确定性结构 Gate 核验
            </h3>
            <p className="text-xs text-muted-foreground">
              核验剧本场次覆盖率（100%）、悬空引用（0）、镜头序号唯一性与同步媒体完备性。
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Button
              variant="outline"
              disabled={evaluating}
              onClick={() => runGateCheck(true)}
            >
              严格模式（含成片媒体完备性）
            </Button>
            <Button disabled={evaluating} onClick={() => runGateCheck(false)}>
              <Play className="size-4" />
              {evaluating ? "核验中..." : "立即运行 Gate 核验"}
            </Button>
          </div>
        </div>

        {gateReport && (
          <div className="space-y-4">
            <div className="grid gap-3 md:grid-cols-2 lg:grid-cols-4">
              {gateReport.gates.map((gate) => (
                <div
                  key={gate.code}
                  className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-1.5"
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-medium">{gate.name}</span>
                    <Badge variant={gate.passed ? "default" : "destructive"}>
                      {gate.passed ? "通过" : `阻塞 ${gate.blockerCount}`}
                    </Badge>
                  </div>
                  <div className="text-lg font-semibold">
                    {String(gate.actual)}
                    <span className="ml-1 text-xs font-normal text-muted-foreground">
                      / 目标 {String(gate.expected)}
                    </span>
                  </div>
                </div>
              ))}
            </div>

            {gateReport.blockers.length > 0 ? (
              <div className="space-y-2">
                <div className="text-xs font-medium text-destructive flex items-center gap-1.5">
                  <AlertTriangle className="size-3.5" />
                  精确阻塞定位明细（{gateReport.blockers.length} 项）
                </div>
                {gateReport.blockers.map((blocker, index) => (
                  <div
                    key={`${blocker.gateCode}-${blocker.targetId}-${index}`}
                    className="rounded-lg border border-destructive/30 bg-background/70 px-3 py-2 text-xs flex flex-wrap items-center justify-between gap-2"
                  >
                    <div className="space-y-0.5">
                      <span className="font-medium">[{blocker.code}]</span> {blocker.message}
                    </div>
                    <span className="font-mono text-muted-foreground">
                      {blocker.targetKind}#{blocker.targetId} · {blocker.field}
                    </span>
                  </div>
                ))}
              </div>
            ) : (
              <div className="rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs flex items-center gap-2 text-emerald-600 dark:text-emerald-400">
                <CheckCircle2 className="size-4" />
                所有确定性结构 Gate 检查均已通过，无阻塞缺陷。
              </div>
            )}
          </div>
        )}
      </div>

      {/* 成片多模态技术预检记录 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-3 backdrop-blur-sm">
        <h4 className="text-sm font-semibold flex items-center gap-2">
          <Video className="size-4 text-primary" />
          成片多模态技术预检流水（最近 {prechecks.length} 条）
        </h4>
        {prechecks.length === 0 ? (
          <p className="py-6 text-center text-xs text-muted-foreground">
            暂无媒体技术预检记录。通过 API 或 MCP 触发入审预检后将在此呈现流指标与异常段。
          </p>
        ) : (
          <div className="space-y-2">
            {prechecks.map((pc) => (
              <div
                key={pc.id}
                className="rounded-lg border border-border/20 bg-background/70 p-3 flex flex-wrap items-center justify-between gap-3 text-xs"
              >
                <div className="space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-medium">
                      {formatTargetLabel(pc.targetKind, pc.targetId)}
                    </span>
                    <Badge variant={pc.passed ? "default" : "destructive"}>
                      {pc.passed ? "PRECHECK_PASSED" : "PRECHECK_FAILED"}
                    </Badge>
                    <span className="text-muted-foreground">
                      {pc.width ?? "—"}×{pc.height ?? "—"} · {pc.fps ?? "—"} fps ·{" "}
                      {pc.durationMs != null ? `${(pc.durationMs / 1000).toFixed(2)}s` : "—"}
                    </span>
                    <span className="text-muted-foreground">
                      视频轨：{pc.hasVideo ? "有" : "无"} / 音频轨：{pc.hasAudio ? "有" : "无"}
                    </span>
                  </div>
                  <div className="text-muted-foreground">
                    黑屏段：{pc.blackSegments.length} · 静音段：{pc.silenceSegments.length} · 关键帧采样点：
                    {pc.keyframeTimestampsSec.length > 0
                      ? pc.keyframeTimestampsSec.map((t) => `${t}s`).join(", ")
                      : "—"}
                  </div>
                </div>
                <div className="flex flex-wrap items-center gap-1.5">
                  {pc.defectCodes.map((code) => (
                    <Badge key={code} variant="destructive">
                      {code}
                    </Badge>
                  ))}
                  <span className="text-muted-foreground ml-2">{formatDateTime(pc.createTime)}</span>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* 活跃并发写入租约 */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-3 backdrop-blur-sm">
        <h4 className="text-sm font-semibold">活跃目标写入租约（{leases.length}）</h4>
        {leases.length === 0 ? (
          <p className="py-4 text-center text-xs text-muted-foreground">
            当前无活跃并发写入租约。
          </p>
        ) : (
          <div className="space-y-2">
            {leases.map((lease) => (
              <div
                key={lease.leaseId}
                className="rounded-lg border border-border/20 bg-background/70 p-3 flex flex-wrap items-center justify-between gap-2 text-xs"
              >
                <div className="space-y-0.5">
                  <div className="font-medium">
                    {formatTargetLabel(lease.targetKind, lease.targetId)} · 持有者：{lease.holderId}
                  </div>
                  <div className="text-muted-foreground">
                    派工：{lease.dispatchId ?? "—"} · 到期：{formatDateTime(lease.expiresAt)}
                    {lease.purpose ? ` · 用途：${lease.purpose}` : ""}
                  </div>
                </div>
                {lease.canForceRelease && (
                  <Button
                    variant="outline"
                    size="sm"
                    disabled={releasingId === lease.leaseId}
                    onClick={() => handleReleaseLease(lease)}
                  >
                    <LockOpen className="size-3.5" />
                    强制释放
                  </Button>
                )}
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
