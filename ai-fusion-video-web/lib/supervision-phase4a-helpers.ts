export interface TimeRangePair {
  startMs: number;
  endMs: number;
}

export function recommendAnchorSlotForAzimuth(
  cameraAzimuthDeg: number,
  actorFacingDeg: number,
  shotScaleCode: string,
): "FRONT" | "SIDE_3Q" | "BACK" | "EXPRESSION_GRID" {
  const scale = shotScaleCode.trim().toUpperCase();
  if (scale === "CU" || scale === "ECU" || scale === "CLOSE_UP" || scale === "EXTREME_CLOSE_UP") {
    return "EXPRESSION_GRID";
  }
  let rel = (cameraAzimuthDeg - actorFacingDeg) % 360;
  if (rel > 180) {
    rel -= 360;
  }
  if (rel < -180) {
    rel += 360;
  }
  const absRel = Math.abs(rel);
  if (absRel <= 45) {
    return "FRONT";
  }
  if (absRel <= 135) {
    return "SIDE_3Q";
  }
  return "BACK";
}

export function parseTimeRangesInput(raw: string): TimeRangePair[] {
  const trimmed = raw.trim();
  if (!trimmed) {
    return [];
  }
  const out: TimeRangePair[] = [];
  for (const token of trimmed.split(/[,\n;，；]+/)) {
    const part = token.trim();
    if (!part) {
      continue;
    }
    const match = part.match(/^(\d+)\s*[-~:]\s*(\d+)$/);
    if (!match) {
      continue;
    }
    const startMs = Number(match[1]);
    const endMs = Number(match[2]);
    if (Number.isFinite(startMs) && Number.isFinite(endMs) && startMs >= 0 && endMs > startMs) {
      out.push({ startMs, endMs });
    }
  }
  return out.sort((a, b) => a.startMs - b.startMs);
}

export function formatSavedComputeLabel(pct: number): string {
  if (!Number.isFinite(pct) || pct <= 0) {
    return "0.0%";
  }
  const bounded = Math.min(100, Math.max(0, pct));
  return `${bounded.toFixed(1)}%`;
}

export function classifyProsodyEnergy(
  arousalLevel: number,
  rmsDb: number | null,
  dynamicRangeDb: number | null,
): { status: "PASS" | "MISMATCH" | "PENDING"; label: string } {
  if (rmsDb === null || dynamicRangeDb === null) {
    return { status: "PENDING", label: "待测算" };
  }
  if (arousalLevel >= 0.75 && (rmsDb < -22 || dynamicRangeDb < 3.5)) {
    return { status: "MISMATCH", label: "高唤醒偏平淡" };
  }
  if (arousalLevel <= 0.25 && rmsDb > -10) {
    return { status: "MISMATCH", label: "低唤醒音量过强" };
  }
  if (rmsDb < -38) {
    return { status: "MISMATCH", label: "接近静音" };
  }
  return { status: "PASS", label: "能量匹配" };
}

export function formatTurnTakingLabel(mode: string, offsetMs: number): string {
  if (mode === "OVERLAP_INTERRUPT") {
    return `抢白叠音 (${offsetMs < 0 ? offsetMs : -250}ms)`;
  }
  if (mode === "TENSION_SILENCE") {
    return `压迫留白 (+${offsetMs > 0 ? offsetMs : 600}ms)`;
  }
  return offsetMs > 0 ? `顺序衔接 (+${offsetMs}ms)` : "顺序衔接";
}
