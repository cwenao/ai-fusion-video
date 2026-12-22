export interface NormalizedRegionBox {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface DualPoolProgress {
  explorationPct: number;
  explorationClampedPct: number;
  explorationWarning: boolean;
  productionPct: number;
  productionClampedPct: number;
  productionWarning: boolean;
}

export interface TraitSelectionInput {
  candidateId: number;
  dimension: string;
  traitNote?: string;
}

export const REPAIR_LEVEL_META: Record<
  string,
  { label: string; shortLabel: string; variant: "default" | "secondary" | "destructive" | "outline" }
> = {
  L1_TIMELINE_AUDIO_TRIM: {
    label: "L1 零算力时间线微调",
    shortLabel: "L1 时间线",
    variant: "secondary",
  },
  L2_ANCHORED_CONTROLLED_REGEN: {
    label: "L2 锁锚点微创重修",
    shortLabel: "L2 锁帧微创",
    variant: "default",
  },
  L3_UPSTREAM_LINEAGE_DIRTY: {
    label: "L3 上游血缘打回",
    shortLabel: "L3 血缘打回",
    variant: "destructive",
  },
};

export const STAGE_STATUS_META: Record<
  string,
  { label: string; variant: "default" | "secondary" | "destructive" | "outline" }
> = {
  PENDING: { label: "待启动", variant: "outline" },
  IN_PROGRESS: { label: "进行中", variant: "secondary" },
  IN_REVIEW: { label: "评审中", variant: "secondary" },
  APPROVED: { label: "已过审", variant: "default" },
  ESCALATED: { label: "超轮次升级", variant: "destructive" },
};

export function computeDualPoolProgress(
  explorationConsumed: number,
  explorationQuota: number,
  productionConsumed: number,
  productionQuota: number,
): DualPoolProgress {
  const safeExpQuota = Math.max(0, explorationQuota);
  const safeProdQuota = Math.max(0, productionQuota);
  const explorationPct =
    safeExpQuota === 0
      ? 100
      : Math.round((Math.max(0, explorationConsumed) * 1000) / safeExpQuota) / 10;
  const productionPct =
    safeProdQuota === 0
      ? 100
      : Math.round((Math.max(0, productionConsumed) * 1000) / safeProdQuota) / 10;
  return {
    explorationPct,
    explorationClampedPct: Math.min(100, explorationPct),
    explorationWarning: explorationPct >= 80,
    productionPct,
    productionClampedPct: Math.min(100, productionPct),
    productionWarning: productionPct >= 80,
  };
}

export function normalizeRegionBox(raw: {
  x: number;
  y: number;
  width: number;
  height: number;
}): NormalizedRegionBox | null {
  if (
    !Number.isFinite(raw.x) ||
    !Number.isFinite(raw.y) ||
    !Number.isFinite(raw.width) ||
    !Number.isFinite(raw.height)
  ) {
    return null;
  }
  if (raw.x < 0 || raw.x > 1 || raw.y < 0 || raw.y > 1 || raw.width <= 0 || raw.height <= 0) {
    return null;
  }
  if (raw.x + raw.width > 1.0001 || raw.y + raw.height > 1.0001) {
    return null;
  }
  return {
    x: Math.round(raw.x * 10000) / 10000,
    y: Math.round(raw.y * 10000) / 10000,
    width: Math.round(raw.width * 10000) / 10000,
    height: Math.round(raw.height * 10000) / 10000,
  };
}

export function buildResolveTournamentPayload(
  winnerCandidateId: number,
  selectedTraits: TraitSelectionInput[],
  directorNote?: string,
) {
  const deduped = selectedTraits
    .filter((item) => item.candidateId !== winnerCandidateId && item.dimension.trim().length > 0)
    .map((item) => ({
      sourceCandidateId: item.candidateId,
      dimension: item.dimension.trim(),
      traitNote: item.traitNote?.trim() || undefined,
    }));
  return {
    winnerCandidateId,
    absorbedTraits: deduped,
    directorNote: directorNote?.trim() || undefined,
  };
}

export function formatTimestampMs(ms: number | null | undefined): string {
  if (ms == null || !Number.isFinite(ms) || ms < 0) {
    return "—";
  }
  const totalSec = ms / 1000;
  const mins = Math.floor(totalSec / 60);
  const secs = (totalSec % 60).toFixed(2).padStart(5, "0");
  return `${String(mins).padStart(2, "0")}:${secs}`;
}

export function computeSmoothedWinRatePct(approvedCount: number, rejectedCount: number): number {
  const safeApproved = Math.max(0, approvedCount);
  const safeRejected = Math.max(0, rejectedCount);
  const ratio = (safeApproved + 2) / (safeApproved + safeRejected + 3);
  return Math.round(ratio * 1000) / 10;
}

export function summarizeFlywheelDelta(
  points: { episodeNumber: number; oneShotApprovalRatePct: number; avgCostPerApprovedShot: number }[],
) {
  if (points.length < 2) {
    return {
      hasTrend: false,
      approvalGainPct: 0,
      costReductionPct: 0,
    };
  }
  const sorted = [...points].sort((a, b) => a.episodeNumber - b.episodeNumber);
  const first = sorted[0];
  const last = sorted[sorted.length - 1];
  const approvalGainPct =
    Math.round((last.oneShotApprovalRatePct - first.oneShotApprovalRatePct) * 10) / 10;
  const costReductionPct =
    first.avgCostPerApprovedShot <= 0
      ? 0
      : Math.round(
          ((first.avgCostPerApprovedShot - last.avgCostPerApprovedShot) * 1000) /
            first.avgCostPerApprovedShot,
        ) / 10;
  return {
    hasTrend: true,
    approvalGainPct,
    costReductionPct,
  };
}
