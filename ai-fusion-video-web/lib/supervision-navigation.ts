export type SupervisionGroupKey =
  | "governance"
  | "creation-preview"
  | "exploration-flywheel"
  // === BEGIN PHASE 3A ===
  | "narrative-stage-sound";
  // === END PHASE 3A ===

export type SupervisionTabKey =
  | "decisions"
  | "signoff"
  | "gates"
  | "observability"
  | "bible-prompt"
  | "vlm-critic"
  | "animatic-timeline"
  | "phase2b-tournament"
  | "phase2b-runtime"
  | "phase2b-flywheel"
  // === BEGIN PHASE 3A ===
  | "phase3a-narrative"
  | "phase3a-stage-blocking"
  | "phase3a-soundscape";
  // === END PHASE 3A ===

export interface SupervisionTabItem {
  key: SupervisionTabKey;
  label: string;
}

export interface SupervisionGroup {
  key: SupervisionGroupKey;
  label: string;
  description: string;
  tabs: readonly SupervisionTabItem[];
}

export const SUPERVISION_GROUPS: readonly SupervisionGroup[] = [
  {
    key: "governance",
    label: "治理与签收",
    description: "里程碑拍板、镜头签收与血缘重跑、Gate 预检和算力护栏",
    tabs: [
      { key: "decisions", label: "监督决策台" },
      { key: "signoff", label: "审片与血缘重跑" },
      { key: "gates", label: "Gate 与预检租约" },
      { key: "observability", label: "审美回流与算力护栏" },
    ],
  },
  {
    key: "creation-preview",
    label: "圣经与视觉预剪",
    description: "角色变体与 8 维提示词门禁、VLM 连续性预审、Animatic 与多轨粗剪",
    tabs: [
      { key: "bible-prompt", label: "圣经与提示词门禁" },
      { key: "vlm-critic", label: "视觉连续性预审" },
      { key: "animatic-timeline", label: "Animatic 与多轨粗剪" },
    ],
  },
  {
    key: "exploration-flywheel",
    label: "赛马与事件飞轮",
    description: "多变体探索赛马、L1-L3 微创返修、Production Run 事件总线与镜头配方",
    tabs: [
      { key: "phase2b-tournament", label: "赛马与微创返修" },
      { key: "phase2b-runtime", label: "运行时与事件总线" },
      { key: "phase2b-flywheel", label: "轨迹与配方飞轮" },
    ],
  },
  // === BEGIN PHASE 3A ===
  {
    key: "narrative-stage-sound",
    label: "叙事走位与声景母带",
    description: "钩子爽点与知情权防穿越、2.5D 舞台 180° 轴线双关键帧、口型门禁与 -14 LUFS 母带成片",
    tabs: [
      { key: "phase3a-narrative", label: "叙事图谱与知情权" },
      { key: "phase3a-stage-blocking", label: "2.5D舞台与双关键帧" },
      { key: "phase3a-soundscape", label: "口型表演与声景母带" },
    ],
  },
  // === END PHASE 3A ===
] as const;

export const ALL_SUPERVISION_TABS: readonly SupervisionTabKey[] = SUPERVISION_GROUPS.flatMap((group) =>
  group.tabs.map((tab) => tab.key),
);

export function findGroupForTab(tabKey: SupervisionTabKey): SupervisionGroupKey {
  for (const group of SUPERVISION_GROUPS) {
    if (group.tabs.some((tab) => tab.key === tabKey)) {
      return group.key;
    }
  }
  return "governance";
}
