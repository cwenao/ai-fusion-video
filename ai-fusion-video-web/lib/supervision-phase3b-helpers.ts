export type Phase3bTabKey = "screening-autonomy" | "model-router" | "season-dag";

export const PHASE3B_SUPERVISION_TABS: readonly { key: Phase3bTabKey; label: string }[] = [
  { key: "screening-autonomy", label: "沉浸看片与自动驾驶" },
  { key: "model-router", label: "算力分级与多模型路由" },
  { key: "season-dag", label: "整季并行 DAG 与熔断" },
] as const;

export const SHOT_TIER_META: Record<
  string,
  { label: string; shortLabel: string; variant: "default" | "secondary" | "outline" }
> = {
  S_HERO: { label: "S 级旗舰", shortLabel: "S", variant: "default" },
  A_CORE: { label: "A 级主干", shortLabel: "A", variant: "secondary" },
  B_TRANSITION: { label: "B 级过渡", shortLabel: "B", variant: "outline" },
};

export const DIALECT_FAMILY_LABELS: Record<string, string> = {
  STRUCTURED_8SLOT_H3: "8 维结构化 H3",
  NATURAL_FLF_MOTION: "首尾双锚自然运动 FLF",
  INDEXED_SUBJECT_R2V: "索引化多主体 R2V",
  KEN_BURNS_25D_SPEC: "2.5D 静帧微动参数规范",
};

export const AUTONOMY_VERDICT_META: Record<
  string,
  { label: string; variant: "default" | "secondary" | "destructive" | "outline" }
> = {
  AUTO_APPROVED: { label: "自动放行", variant: "default" },
  HELD_MANDATORY_MILESTONE: { label: "必审里程碑挂起", variant: "secondary" },
  HELD_S_TIER_PICK: { label: "S 级人工把关", variant: "secondary" },
  ESCALATED_SCORE_BELOW_THRESHOLD: { label: "分值未达标升级", variant: "destructive" },
  ESCALATED_TASTE_CONFLICT: { label: "审美冲突红牌", variant: "destructive" },
};

export const DAG_STAGE_LABELS: Record<string, string> = {
  SEASON_BIBLE_LOCK: "全季圣经锁稿",
  EP_SCRIPT_STORYBOARD: "剧本拆镜",
  EP_ANIMATIC_GATE: "预演锁稿",
  EP_VIDEO_GENERATION: "视频生成",
  EP_TIMELINE_SCREENING: "粗剪审片",
};

export const DAG_NODE_STATUS_META: Record<
  string,
  { label: string; variant: "default" | "secondary" | "destructive" | "outline" }
> = {
  PENDING: { label: "待前置", variant: "outline" },
  READY: { label: "就绪可领", variant: "secondary" },
  RUNNING: { label: "执行中", variant: "default" },
  FROZEN_CIRCUIT_BREAK: { label: "熔断冻结", variant: "destructive" },
  WAITING_HUMAN: { label: "待人审", variant: "secondary" },
  SUCCEEDED: { label: "已完成", variant: "default" },
  FAILED: { label: "失败", variant: "destructive" },
};

export function computeSavingsSummary(totalEstimatedUnits: number, totalShots: number) {
  const safeShots = Math.max(0, totalShots);
  const baseline = Math.round(safeShots * 38.5 * 100) / 100;
  const safeEstimated = Math.max(0, totalEstimatedUnits);
  const savedUnits = Math.max(0, Math.round((baseline - safeEstimated) * 100) / 100);
  const savingsPct = baseline <= 0 ? 0 : Math.round((savedUnits * 10000) / baseline) / 100;
  return { baseline, savedUnits, savingsPct };
}

export function computeLaplaceWinRatePct(
  priorAlpha: number,
  priorBeta: number,
  attemptCount: number,
  firstPassCount: number,
): number {
  const num = Math.max(1, priorAlpha) + Math.max(0, firstPassCount);
  const den = Math.max(1, priorAlpha) + Math.max(1, priorBeta) + Math.max(0, attemptCount);
  return Math.round((num * 1000) / den) / 10;
}

// 与后端 resolveTimecode 保持一致，切点归下一镜，仅末镜允许 50 毫秒尾差。
export function screeningShotAt<T extends { startTimeMs: number; endTimeMs: number }>(
  shots: readonly T[],
  timecodeMs: number,
): T | undefined {
  return shots.find((shot, index) =>
    timecodeMs >= shot.startTimeMs &&
    (timecodeMs < shot.endTimeMs || (index === shots.length - 1 && timecodeMs <= shot.endTimeMs + 50)),
  );
}

export function formatEpisodeTimecode(ms: number | null | undefined): string {
  if (ms == null || !Number.isFinite(ms) || ms < 0) {
    return "00:00.00";
  }
  const totalSec = ms / 1000;
  const mins = Math.floor(totalSec / 60);
  const secs = (totalSec % 60).toFixed(2).padStart(5, "0");
  return `${String(mins).padStart(2, "0")}:${secs}`;
}

export function parseEpisodeNumbersInput(raw: string): number[] {
  const trimmed = raw.trim();
  if (!trimmed) {
    return [];
  }
  const seen = new Set<number>();
  for (const token of trimmed.split(/[\s,，]+/)) {
    if (!token) {
      continue;
    }
    const rangeMatch = /^(\d+)\s*[-~]\s*(\d+)$/.exec(token);
    if (rangeMatch) {
      const start = Number(rangeMatch[1]);
      const end = Number(rangeMatch[2]);
      if (Number.isInteger(start) && Number.isInteger(end) && start > 0 && end >= start) {
        const cappedEnd = Math.min(end, start + 99);
        for (let ep = start; ep <= cappedEnd; ep++) {
          seen.add(ep);
        }
      }
      continue;
    }
    const single = Number(token);
    if (Number.isInteger(single) && single > 0) {
      seen.add(single);
    }
  }
  return Array.from(seen).sort((a, b) => a - b);
}

export function summarizeDagNodeMatrix<
  T extends { episodeNumber: number; stageCode: string; status: string },
>(nodes: readonly T[]) {
  const byEpisode = new Map<number, T[]>();
  let frozenCount = 0;
  let runningCount = 0;
  let readyCount = 0;
  let succeededCount = 0;
  for (const node of nodes) {
    if (node.status === "FROZEN_CIRCUIT_BREAK") {
      frozenCount++;
    } else if (node.status === "RUNNING") {
      runningCount++;
    } else if (node.status === "READY") {
      readyCount++;
    } else if (node.status === "SUCCEEDED") {
      succeededCount++;
    }
    const list = byEpisode.get(node.episodeNumber) ?? [];
    list.push(node);
    byEpisode.set(node.episodeNumber, list);
  }
  const episodeNumbers = Array.from(byEpisode.keys()).sort((a, b) => a - b);
  return {
    episodeNumbers,
    byEpisode,
    frozenCount,
    runningCount,
    readyCount,
    succeededCount,
  };
}

export function screeningCandidateMediaId(
  activePlaybackMediaId: string | null | undefined,
  comparisons: { candidates: { mediaResourceId: string | null }[] }[] = [],
): string | null {
  const active = activePlaybackMediaId?.trim();
  for (const { candidates } of comparisons) {
    for (const candidate of candidates) {
      const id = candidate.mediaResourceId?.trim();
      if (id && id !== active) {
        return id;
      }
    }
  }
  return null;
}
