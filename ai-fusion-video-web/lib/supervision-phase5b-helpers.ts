import type { Project } from "./api/project";
import type { Box, Category, Defect, Overview } from "./api/supervision-phase5b";

export const defectLabels: Record<Defect, string> = {
  IDENTITY_BLEED: "角色串脸",
  EXTRA_DIGITS_LIMB: "手指或肢体异常",
  TRAILING_LIP_FLAP: "尾帧口型残留",
  MOMENTUM_REVERSE: "动作反向",
  SAFE_ZONE_OCCLUSION: "安全区遮挡",
};

export const categoryLabels: Record<Category, string> = {
  CHARACTER_ANCHOR_MATRIX: "角色定妆矩阵",
  SCENE_ACOUSTIC_RIG: "场景声学配置",
  ACTION_MANGA_PRESET: "漫剧动效与动作预设",
  PROVEN_SHOT_RECIPE: "验证镜头配方",
};

export const targetLabels: Record<Category, string> = {
  CHARACTER_ANCHOR_MATRIX: "角色",
  SCENE_ACOUSTIC_RIG: "场次",
  ACTION_MANGA_PRESET: "镜头",
  PROVEN_SHOT_RECIPE: "镜头",
};

export const strategyLabels = {
  L1_TAIL_TRIM: "裁去尾段",
  MANGA_IMPACT_FLASH_MASK: "打击闪帧",
  MANGA_PANEL_SPLIT_MASK: "分格遮蔽",
};

export const decisionLabels = {
  PENDING: "待拍板",
  ADOPT_ZERO_COST_PREVIEW: "已采纳预修",
  AUTHORIZE_PAID_L15: "已授权 L1.5",
  DISMISS: "已忽略",
};

export type Point = { x: number; y: number };

export function normalizedBox(start: Point, end: Point): Box | null {
  if ([start.x, start.y, end.x, end.y].some((n) => !Number.isFinite(n))) {
    return null;
  }
  const clamp = (n: number) => Math.round(Math.min(1, Math.max(0, n)) * 10000);
  const [left, right] = [clamp(start.x), clamp(end.x)].sort((a, b) => a - b);
  const [top, bottom] = [clamp(start.y), clamp(end.y)].sort((a, b) => a - b);
  if (right === left || bottom === top) {
    return null;
  }
  return [left / 10000, top / 10000, (right - left) / 10000, (bottom - top) / 10000];
}

export function positiveId(value: string) {
  return /^[1-9]\d*$/.test(value) && Number.isSafeInteger(Number(value)) ? Number(value) : null;
}

export function actionTargets(raw: string, target: number | null): number[] | null {
  const ids = raw.trim().split(/[,，\s]+/).map(positiveId);
  if (ids.length < 3 || ids.length > 10 || ids.includes(null) || !ids.includes(target) || new Set(ids).size !== ids.length) {
    return null;
  }
  return ids as number[];
}

export function parseBindings(raw: string): Record<string, string> | null {
  const result: Record<string, string> = {};
  for (const line of raw.trim().split("\n").filter(Boolean)) {
    const match = /^([A-Z_]+):([1-9]\d*)\s*=\s*\1:([1-9]\d*)$/.exec(line.trim());
    if (!match) {
      return null;
    }
    const from = `${match[1]}:${match[2]}`;
    const to = `${match[1]}:${match[3]}`;
    if (result[from] || Object.values(result).includes(to) || !positiveId(match[2]) || !positiveId(match[3])) {
      return null;
    }
    result[from] = to;
  }
  return result;
}

type StudioProject = Pick<Project, "id" | "ownerType" | "ownerId">;

export function isPreviousSeasonCandidate(project: StudioProject, source: StudioProject) {
  return source.id !== project.id && (project.ownerType === 1 || project.ownerType === 2)
    && project.ownerId > 0 && source.ownerType === project.ownerType && source.ownerId === project.ownerId;
}

export function redlineLocked(protection: Pick<NonNullable<Overview["redlineProtection"]>, "episodeLocked" | "lockedShotIds"> | null, shotId: number) {
  return protection !== null && (protection.episodeLocked || protection.lockedShotIds.includes(shotId));
}
