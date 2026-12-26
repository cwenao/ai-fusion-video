export interface DecisionFilterCriteria {
  status: string;
  decisionType: string;
}

export interface DecisionFilterItem {
  status: string;
  decisionType: string;
}

export interface BatchSignOffSelection {
  targetVersion: number;
  dependencyDigest: string;
  targetKind: string;
  targetId: number;
}

export function filterDecisions<T extends DecisionFilterItem>(
  items: T[],
  criteria: DecisionFilterCriteria,
): T[] {
  return items.filter((item) => {
    if (criteria.status !== "ALL" && item.status !== criteria.status) {
      return false;
    }
    if (criteria.decisionType !== "ALL" && item.decisionType !== criteria.decisionType) {
      return false;
    }
    return true;
  });
}

export function buildBatchApprovePayload(selected: BatchSignOffSelection[], note?: string) {
  const safeNote = note && note.trim() ? note.trim() : "人类审片一键批量放行并锁稿";
  return {
    approvals: selected.map((item) => ({
      targetKind: item.targetKind,
      targetId: item.targetId,
      targetVersion: item.targetVersion,
      dependencyDigest: item.dependencyDigest,
      note: safeNote,
    })),
    rejections: [],
    lockApproved: true,
  };
}

export function buildBatchRejectPayload(
  selected: BatchSignOffSelection[],
  defectTags: string[],
  timecode?: string,
  note?: string,
) {
  const normalizedTags = Array.from(new Set(defectTags.filter((tag) => Boolean(tag && tag.trim()))));
  const cleanTimecode = timecode?.trim() || undefined;
  const cleanNote = note?.trim() || undefined;
  return {
    approvals: [],
    rejections: selected.map((item) => ({
      targetKind: item.targetKind,
      targetId: item.targetId,
      targetVersion: item.targetVersion,
      dependencyDigest: item.dependencyDigest,
      defectTags: normalizedTags,
      timecode: cleanTimecode,
      note: cleanNote,
    })),
    lockApproved: false,
  };
}

export function computeBudgetProgress(
  consumedUnits: number,
  maxComputeUnits: number,
  warningThresholdPct: number,
) {
  const safeMax = Math.max(0, maxComputeUnits);
  const safeConsumed = Math.max(0, consumedUnits);
  const remainingUnits = Math.max(0, safeMax - safeConsumed);
  const usagePct = safeMax === 0 ? 100 : Math.round((safeConsumed * 1000) / safeMax) / 10;
  const clampedPct = Math.min(100, usagePct);
  return {
    remainingUnits,
    usagePct,
    clampedPct,
    warningTriggered: usagePct >= warningThresholdPct,
    budgetExceeded: safeConsumed >= safeMax,
  };
}

export function resolveDecisionTypeForCategory(category: string): "MILESTONE_LOCK" | "EXCEPTION_ESCALATION" {
  if (
    category === "REWORK_LIMIT" ||
    category === "LOCKED_OVERRIDE" ||
    category === "BUDGET_EXCEEDED"
  ) {
    return "EXCEPTION_ESCALATION";
  }
  return "MILESTONE_LOCK";
}
