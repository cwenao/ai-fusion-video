import type { AssetDeclaration, Motion, TimeRemap } from "./api/supervision-phase5a";

export const blockLabels = {
  VISUAL_ACTION: "可见动作",
  DIALOGUE: "角色对白",
  INNER_OS: "内心独白",
  VO_NARRATION: "画外旁白",
  CLIFFHANGER_HOOK: "跨集悬念",
};

export const phaseLabels = {
  WIND_UP: "蓄力",
  DASH: "突进",
  CLASH: "碰撞",
  RECOIL: "反冲",
  POSE: "定势",
};

export const outcomeLabels = {
  SUCCESS: "成功",
  RATE_LIMITED_429: "限流",
  TIMEOUT: "超时",
  SAFETY_FALSE_POSITIVE_SANITIZED: "误拒转写",
  SAME_MODEL_ENDPOINT_SWITCH: "同模型切换",
  AUTHORIZED_TIER_FAILOVER: "授权转移",
  ESCALATED_BLOCKED: "已升级",
};

export const verdictLabels = {
  PENDING: "待评审",
  REJECTED: "退回",
  PASSED: "通过",
  ESCALATED_TO_HUMAN: "等待人工决策",
};

export const scriptLabels = { DRAFT: "草稿", PASSED: "通过", BLOCKED: "待调整", LOCKED: "已锁稿" };

export function declarations(fields: Record<AssetDeclaration["type"], string>): AssetDeclaration[] {
  const result: AssetDeclaration[] = [];
  for (const type of ["character", "scene", "prop"] as const) {
    const names = fields[type].split(/[,，、\n]/).map((name) => name.trim()).filter(Boolean);
    for (const name of new Set(names)) {
      result.push({ type, name });
    }
  }
  return result;
}

export function targetKeys(input: string): string[] {
  const keys = input.trim().split(/[\s,，、]+/).map((key) => key.toUpperCase());
  if (keys.some((key) => !/^(SHOT|ASSET|STORYBOARD_(EPISODE|SCENE)|SCRIPT_(EPISODE|SCENE)):[1-9]\d*$/.test(key))) {
    throw new Error("请按 SHOT:12 或 ASSET:8 的格式填写目标，用逗号分隔");
  }
  return [...new Set(keys)];
}

export function validTiming(spec: TimeRemap) {
  return spec.slowMoFactor >= 0.45 && spec.slowMoFactor <= 0.6
    && spec.fastStepFactor >= 1.8 && spec.fastStepFactor <= 2.4
    && ["TWOS", "THREES"].includes(spec.animeStepCadence)
    && Number.isInteger(spec.hitStopFreezeMs) && spec.hitStopFreezeMs >= 80 && spec.hitStopFreezeMs <= 160;
}

export function validateChain(shots: Motion[]) {
  if (shots.length < 3 || shots.length > 10 || new Set(shots.map((shot) => shot.shotId)).size !== shots.length) {
    throw new Error("请选择 3 至 10 个不重复的连续镜头");
  }
  if (!shots.some((shot) => shot.phase === "CLASH")) {
    throw new Error("请指定碰撞镜头");
  }
}

export function percent(ratio: number) {
  return new Intl.NumberFormat("zh-CN", { style: "percent", maximumFractionDigits: 1 }).format(ratio);
}
