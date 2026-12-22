import type {
  TimelineTimecodeEntry,
  TransitionLinkMode,
  VideoPromptSlots,
  VlmCriticReportView,
} from "./api/supervision-phase2a";

export interface PromptSlotMeta {
  key: keyof VideoPromptSlots;
  label: string;
  maxScore: number;
  placeholder: string;
}

export const PROMPT_SLOT_DEFINITIONS: PromptSlotMeta[] = [
  {
    key: "subjectVariantAnchors",
    label: "1. 主体角色与圣经变体锚点",
    maxScore: 14,
    placeholder: "如：林舟[battle_damaged]，黑短发带雨水、破损深蓝风衣左肩划痕，绑定定妆参考图",
  },
  {
    key: "sceneLightingAnchor",
    label: "2. 场次环境与主光源色温",
    maxScore: 12,
    placeholder: "如：雨夜旧书店外廊，右上方冷蓝霓虹主光 + 门内暖黄顶灯补光，湿滑反光石板",
  },
  {
    key: "framingAndAxis",
    label: "3. 景别机位与 180° 轴线",
    maxScore: 12,
    placeholder: "如：MCU 中近景平视，人物居画左 1/3，严格遵守 180° 轴线视线向右看",
  },
  {
    key: "cameraMovement",
    label: "4. 单一运镜原语与速率",
    maxScore: 10,
    placeholder: "如：SLOW_DOLLY_IN（缓慢稳定前推，无多余摇晃）",
  },
  {
    key: "initialFrameState",
    label: "5. 起始帧构图与尾帧承接态",
    maxScore: 12,
    placeholder: "如：0.0s 承接上一镜尾帧姿态，右手按在潮湿门把上微垂视线",
  },
  {
    key: "atomicActionArc",
    label: "6. 单节拍原子动作演进",
    maxScore: 16,
    placeholder: "如：在 3.5s 内缓慢抬头、眉头紧锁并沉稳开口说出一句短台词",
  },
  {
    key: "endFrameHandoffState",
    label: "7. 结束帧交接定格态",
    maxScore: 12,
    placeholder: "如：结束帧定格于人物视线直视右侧门缝、右手保持扶门微推姿态，供下一镜顺接",
  },
  {
    key: "styleAndNegativeGuards",
    label: "8. 画风一致性与负向防崩坏",
    maxScore: 12,
    placeholder: "如：写实电影胶片质感；禁止多手指多肢体、禁止面部漂移、禁止服装跳变与闪烁",
  },
];

export const TRANSITION_LINK_LABELS: Record<TransitionLinkMode, string> = {
  TAIL_TO_HEAD_FRAME: "尾首帧顺接",
  AXIS_EYELINE_MATCH_CUT: "轴线视线匹配切",
  AUDIO_JL_BRIDGE: "J/L-Cut 声音桥接",
  INTENTIONAL_MONTAGE: "快剪蒙太奇",
  SCENE_HARD_CUT: "场次硬切",
};

export const VLM_VERDICT_META: Record<
  VlmCriticReportView["verdict"],
  { label: string; variant: "default" | "secondary" | "destructive" }
> = {
  PASS: { label: "预审通过", variant: "default" },
  SELF_HEAL_REQUIRED: { label: "Agent 前置自愈", variant: "secondary" },
  ESCALATED_TO_HUMAN: { label: "已升级人类总导演", variant: "destructive" },
};

export function classifyDurationRisk(durationSec: number, maxOptimalSec = 5.0, minFragmentSec = 1.8) {
  if (!Number.isFinite(durationSec) || durationSec <= 0) {
    return { level: "INVALID" as const, label: "时长未配置" };
  }
  if (durationSec > maxOptimalSec) {
    return { level: "OVERLONG" as const, label: `超遵循窗口 (${durationSec.toFixed(1)}s > ${maxOptimalSec}s)` };
  }
  if (durationSec < minFragmentSec) {
    return { level: "FRAGMENTED" as const, label: `短镜风险 (${durationSec.toFixed(1)}s < ${minFragmentSec}s)` };
  }
  return { level: "OPTIMAL" as const, label: `黄金窗口 (${durationSec.toFixed(1)}s)` };
}

export function computeLocalPromptFillProgress(slots: Partial<VideoPromptSlots>) {
  let filled = 0;
  const missing: string[] = [];
  for (const def of PROMPT_SLOT_DEFINITIONS) {
    const val = slots[def.key];
    if (val && val.trim().length > 0) {
      filled += 1;
    } else {
      missing.push(def.key);
    }
  }
  return {
    filledCount: filled,
    totalCount: PROMPT_SLOT_DEFINITIONS.length,
    pct: Math.round((filled / PROMPT_SLOT_DEFINITIONS.length) * 100),
    missing,
  };
}

export function resolveLocalTimecodeEntry(
  entries: TimelineTimecodeEntry[],
  timecodeSec: number,
): { entry: TimelineTimecodeEntry; relativeOffsetSec: number } | null {
  if (!Number.isFinite(timecodeSec) || timecodeSec < 0 || entries.length === 0) {
    return null;
  }
  for (let i = 0; i < entries.length; i += 1) {
    const entry = entries[i];
    const isLast = i === entries.length - 1;
    if (timecodeSec >= entry.startSec && (timecodeSec < entry.endSec || (isLast && timecodeSec <= entry.endSec + 0.05))) {
      const rel = Math.max(0, Math.min(entry.durationSec, Math.round((timecodeSec - entry.startSec) * 1000) / 1000));
      return { entry, relativeOffsetSec: rel };
    }
  }
  return null;
}

export function extractVlmDimensionBars(report: VlmCriticReportView) {
  return [
    { key: "characterConsistency", label: "角色与变体一致", score: report.characterConsistencyScore },
    { key: "sceneLightingContinuity", label: "场次背景与光影", score: report.sceneLightingScore },
    { key: "framingCameraAdherence", label: "景别轴线与运镜", score: report.framingCameraScore },
    { key: "actionBeatCompletion", label: "原子动作完成度", score: report.actionCompletionScore },
    { key: "motionAnatomyIntegrity", label: "动态自然无崩坏", score: report.motionAnatomyScore },
  ];
}

export function formatSecondsClock(seconds: number) {
  if (!Number.isFinite(seconds) || seconds < 0) {
    return "00:00.0";
  }
  const mins = Math.floor(seconds / 60);
  const secs = seconds - mins * 60;
  return `${String(mins).padStart(2, "0")}:${secs < 10 ? "0" : ""}${secs.toFixed(1)}`;
}

export function buildManagedMediaContentUrl(mediaResourceId: string | null | undefined) {
  if (!mediaResourceId || !mediaResourceId.trim()) {
    return null;
  }
  return `/api/media/${encodeURIComponent(mediaResourceId.trim())}/content`;
}
