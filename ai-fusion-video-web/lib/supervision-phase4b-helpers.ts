import type {
  AttributionClass,
  DriftAlertLevel,
  PlatformProfile,
  WorkbenchStageCode,
} from "./api/supervision-phase4b";
import type { SupervisionGroup, SupervisionTabItem } from "./supervision-navigation";

export type TriModeLaneKey = "inbox-directives" | "screening-craft" | "season-radar";

export interface TriModeLaneMeta {
  key: TriModeLaneKey;
  label: string;
  shortLabel: string;
  description: string;
}

export const TRI_MODE_LANES: readonly TriModeLaneMeta[] = [
  {
    key: "inbox-directives",
    label: "拍板与手令",
    shortLabel: "拍板与手令",
    description: "剧本门禁、增量复审、通道健康与导演手令",
  },
  {
    key: "screening-craft",
    label: "审片与微创",
    shortLabel: "看片与微创",
    description: "90 秒三色审片、画框返修与武指节奏",
  },
  {
    key: "season-radar",
    label: "全季雷达",
    shortLabel: "全季与飞轮",
    description: "工作室 IP 金库、续季正史与跨集防漂移",
  },
] as const;

export interface MappedLaneEntry {
  tab: SupervisionTabItem;
  groupKey: string;
  groupLabel: string;
}

/** 武指动作面板优先于 Phase 5A 的剧本门禁与通道健康分组。 */
export function classifyTabToTriModeLane(tabKey: string, groupKey: string): TriModeLaneKey {
  if (tabKey === "phase5b-attention-triage" || /hit[-_]?stop|choreograph|martial|fight|combat|action-rhythm/.test(tabKey)) {
    return "screening-craft";
  }
  if (tabKey === "phase5b-studio-vault") {
    return "season-radar";
  }
  if (tabKey.startsWith("phase5a-") || groupKey.startsWith("phase5a-") || /script-gate|incremental-review|channel-health/.test(tabKey)) {
    return "inbox-directives";
  }
  if (tabKey === "phase4b-executive-directives" || tabKey === "decisions") {
    return "inbox-directives";
  }
  if (
    tabKey === "screening-autonomy"
    || tabKey === "phase4b-release-retention"
    || tabKey === "phase4a-anchors"
    || tabKey === "phase4a-surgery-mangafx"
    || tabKey === "phase4a-vocal-acoustics"
    || tabKey === "animatic-timeline"
    || tabKey === "vlm-critic"
    || tabKey === "phase3a-stage-blocking"
    || tabKey === "phase3a-soundscape"
    || tabKey === "phase2b-tournament"
    || tabKey === "signoff"
    || tabKey.includes("storyboard")
    || tabKey.includes("subshot")
    || tabKey.includes("comic")
    || tabKey.includes("anim")
    || tabKey.includes("audio")
    || tabKey.includes("lipsync")
  ) {
    return "screening-craft";
  }
  if (
    tabKey === "phase4b-workbench-drift"
    || tabKey === "season-dag"
    || tabKey === "model-router"
    || tabKey === "phase2b-runtime"
    || tabKey === "phase2b-flywheel"
    || tabKey === "observability"
    || tabKey === "gates"
    || tabKey === "bible-prompt"
    || tabKey === "phase3a-narrative"
  ) {
    return "season-radar";
  }
  if (groupKey === "governance") {
    return "inbox-directives";
  }
  if (
    groupKey === "creation-preview"
    || groupKey === "narrative-stage-sound"
    || groupKey === "phase4a-craft-studio"
  ) {
    return "screening-craft";
  }
  return "season-radar";
}

export const primaryTabs: Record<TriModeLaneKey, string[]> = {
  "inbox-directives": ["phase4b-executive-directives", "decisions"],
  "screening-craft": ["phase5b-attention-triage", "screening-autonomy"],
  "season-radar": ["phase5b-studio-vault", "phase4b-workbench-drift", "season-dag"],
};

export function buildTriModeLaneMap(groups: readonly SupervisionGroup[]) {
  const result: Record<TriModeLaneKey, MappedLaneEntry[]> = {
    "inbox-directives": [],
    "screening-craft": [],
    "season-radar": [],
  };
  for (const group of groups) {
    for (const tab of group.tabs) {
      const lane = classifyTabToTriModeLane(tab.key, group.key);
      result[lane].push({
        tab,
        groupKey: group.key,
        groupLabel: group.label,
      });
    }
  }
  // Phase 4 调用方仍按旧属性读取同一数组，枚举时仅暴露三条主航道。
  return Object.defineProperties(result, {
    cockpit: { value: result["inbox-directives"] },
    "season-flywheel": { value: result["season-radar"] },
  }) as typeof result & { cockpit: MappedLaneEntry[]; "season-flywheel": MappedLaneEntry[] };
}

export const WORKBENCH_STAGE_LABELS: Record<WorkbenchStageCode, string> = {
  SCRIPT: "剧本与知情权",
  ASSET_ANCHOR: "资产与圣经锚点",
  SHOT_PLAN: "分镜与舞台走位",
  VIDEO_PROMPT: "8维提示词与路由",
  VIDEO_SUBMIT: "视频生成与预审",
  SURGICAL_REPAIR: "微创返修与重拍",
  MASTER_RELEASE: "母带投放与留存",
};

export const DRIFT_ALERT_META: Record<
  DriftAlertLevel,
  { label: string; badgeVariant: "default" | "secondary" | "destructive" | "outline" }
> = {
  HEALTHY: { label: "画风稳定", badgeVariant: "secondary" },
  WARN: { label: "轻度漂移", badgeVariant: "outline" },
  CIRCUIT_TRIP: { label: "熔断停机", badgeVariant: "destructive" },
};

export const PLATFORM_PROFILE_ITEMS: { value: PlatformProfile; label: string }[] = [
  { value: "DOUYIN_9X16", label: "抖音竖屏 9:16" },
  { value: "HONGGUO_9X16", label: "红果短剧 9:16" },
  { value: "KUAISHOU_9X16", label: "快手竖屏 9:16" },
  { value: "REELSHORT_9X16", label: "ReelShort 9:16" },
  { value: "BILIBILI_16X9", label: "B站横屏 16:9" },
];

export const ATTRIBUTION_CLASS_META: Record<
  AttributionClass,
  { label: string; badgeVariant: "default" | "secondary" | "destructive" | "outline" }
> = {
  VIRAL_HOOK_PEAK: { label: "爆款钩子", badgeVariant: "default" },
  HIGH_HOLD: { label: "高留存承接", badgeVariant: "secondary" },
  DRAG_ZONE: { label: "轻度流失", badgeVariant: "outline" },
  DROP_OFF_SPIKE: { label: "掉人断崖", badgeVariant: "destructive" },
};

export function resolveManagedPreviewUrl(mediaId: string | null | undefined): string | null {
  if (!mediaId) {
    return null;
  }
  const trimmed = mediaId.trim();
  if (!trimmed) {
    return null;
  }
  return `/api/media-content/${encodeURIComponent(trimmed)}`;
}

export function formatPct(rate: number | null | undefined): string {
  if (rate == null || !Number.isFinite(rate)) {
    return "—";
  }
  return `${Math.round(rate * 1000) / 10}%`;
}

export function formatDurationDeltaMs(deltaMs: number | null | undefined): string {
  if (deltaMs == null || !Number.isFinite(deltaMs)) {
    return "0.0s";
  }
  const sec = Math.round(deltaMs / 100) / 10;
  return `${sec > 0 ? "+" : ""}${sec.toFixed(1)}s`;
}

export function parseCsvList(raw: string): string[] {
  return raw
    .split(/[,，\n]+/)
    .map((item) => item.trim())
    .filter((item) => item.length > 0);
}
