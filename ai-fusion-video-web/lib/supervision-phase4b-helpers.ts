import type {
  AttributionClass,
  DriftAlertLevel,
  PlatformProfile,
  WorkbenchStageCode,
} from "./api/supervision-phase4b";
import type { SupervisionGroup, SupervisionTabItem } from "./supervision-navigation";

export type TriModeLaneKey = "cockpit" | "screening-craft" | "season-flywheel";

export interface TriModeLaneMeta {
  key: TriModeLaneKey;
  label: string;
  shortLabel: string;
  description: string;
}

export const TRI_MODE_LANES: readonly TriModeLaneMeta[] = [
  {
    key: "cockpit",
    label: "拍板与手令舱",
    shortLabel: "拍板与手令",
    description: "十秒拍板简报舱、三选一量化方案卡、全局导演手令与 Decision Inbox 升级队列",
  },
  {
    key: "screening-craft",
    label: "沉浸看片与漫剧微创台",
    shortLabel: "看片与微创",
    description: "沉浸看片室、投放安全区预览、分镜走位与漫剧动效/听审微创面板",
  },
  {
    key: "season-flywheel",
    label: "全季自动驾驶、防漂移与留存飞轮舱",
    shortLabel: "全季与飞轮",
    description: "全季 DAG 调度、跨集世界状态与画风防漂移雷达、留存热力归因与精简工作台协议",
  },
] as const;

export interface MappedLaneEntry {
  tab: SupervisionTabItem;
  groupKey: string;
  groupLabel: string;
}

/**
 * 动态读取 SUPERVISION_GROUPS 全部 groups 与 panels 归位至三条总导演主航道：
 * 后续合并 Phase 4A 面板时无需修改壳层代码，将自动归位到对应航道与深潜检查器。
 */
export function classifyTabToTriModeLane(tabKey: string, groupKey: string): TriModeLaneKey {
  if (tabKey === "phase4b-executive-directives" || tabKey === "decisions") {
    return "cockpit";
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
    return "season-flywheel";
  }
  if (groupKey === "governance") {
    return "cockpit";
  }
  if (
    groupKey === "creation-preview"
    || groupKey === "narrative-stage-sound"
    || groupKey === "phase4a-craft-studio"
  ) {
    return "screening-craft";
  }
  return "season-flywheel";
}

export function buildTriModeLaneMap(groups: readonly SupervisionGroup[]): Record<TriModeLaneKey, MappedLaneEntry[]> {
  const result: Record<TriModeLaneKey, MappedLaneEntry[]> = {
    cockpit: [],
    "screening-craft": [],
    "season-flywheel": [],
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
  return result;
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
