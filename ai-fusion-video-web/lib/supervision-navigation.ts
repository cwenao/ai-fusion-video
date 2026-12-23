export type SupervisionGroupKey =
  | "governance"
  | "showrunner-orchestration"
  | "creation-preview"
  | "narrative-stage-sound"
  | "exploration-flywheel"
  // === BEGIN PHASE 4A ===
  | "phase4a-craft-studio"
  // === END PHASE 4A ===
  // === BEGIN PHASE 4B ===
  | "phase4b-showrunner"
  // === END PHASE 4B ===
  // BEGIN PHASE 5A
  | "phase5a-script-action"
  // END PHASE 5A
  // BEGIN PHASE 5B
  | "phase5b-showrunner";
  // END PHASE 5B

export type SupervisionTabKey =
  | "decisions"
  | "signoff"
  | "gates"
  | "observability"
  | "screening-autonomy"
  | "model-router"
  | "season-dag"
  | "bible-prompt"
  | "vlm-critic"
  | "animatic-timeline"
  | "phase3a-narrative"
  | "phase3a-stage-blocking"
  | "phase3a-soundscape"
  | "phase2b-tournament"
  | "phase2b-runtime"
  | "phase2b-flywheel"
  // === BEGIN PHASE 4A ===
  | "phase4a-anchors"
  | "phase4a-surgery-mangafx"
  | "phase4a-vocal-acoustics"
  // === END PHASE 4A ===
  // === BEGIN PHASE 4B ===
  | "phase4b-workbench-drift"
  | "phase4b-executive-directives"
  | "phase4b-release-retention"
  // === END PHASE 4B ===
  // BEGIN PHASE 5A
  | "phase5a-script-ir"
  | "phase5a-action-hitstop"
  // END PHASE 5A
  // BEGIN PHASE 5B
  | "phase5b-attention-triage"
  | "phase5b-studio-vault";
  // END PHASE 5B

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
    key: "showrunner-orchestration",
    label: "总导演与整季调度",
    description: "沉浸看片室与分级自动驾驶、S/A/B 多模型方言路由、整季并行 DAG 与跨集熔断",
    tabs: [
      { key: "screening-autonomy", label: "沉浸看片与自动驾驶" },
      { key: "model-router", label: "算力分级与多模型路由" },
      { key: "season-dag", label: "整季并行 DAG 与熔断" },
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
    key: "narrative-stage-sound",
    label: "叙事走位与声景母带",
    description: "钩子爽点与知情权防穿越、2.5D 舞台 180° 轴线双关键帧、口型门禁与 -14 LUFS 母带成片",
    tabs: [
      { key: "phase3a-narrative", label: "叙事图谱与知情权" },
      { key: "phase3a-stage-blocking", label: "2.5D舞台与双关键帧" },
      { key: "phase3a-soundscape", label: "口型表演与声景母带" },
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
  // === BEGIN PHASE 4A ===
  {
    key: "phase4a-craft-studio",
    label: "定妆微创与声学表演",
    description: "多视角定妆锚点与比例板、L1.5 亚镜头微创与漫剧原生分格动效、对白表演谱与声学空间",
    tabs: [
      { key: "phase4a-anchors", label: "定妆锚点与参考装配" },
      { key: "phase4a-surgery-mangafx", label: "亚镜头微创与漫剧动效" },
      { key: "phase4a-vocal-acoustics", label: "对白表演与声学空间" },
    ],
  },
  // === END PHASE 4A ===
  // === BEGIN PHASE 4B ===
  {
    key: "phase4b-showrunner",
    label: "工作台与投放飞轮",
    description: "精简 MCP 工作台与世界状态防漂移、十秒拍板简报与导演手令、安全区封装与留存归因",
    tabs: [
      { key: "phase4b-executive-directives", label: "拍板简报与导演手令" },
      { key: "phase4b-workbench-drift", label: "精简工作台与防漂移" },
      { key: "phase4b-release-retention", label: "安全区投放与留存归因" },
    ],
  },
  // === END PHASE 4B ===
  // BEGIN PHASE 5A
  {
    key: "phase5a-script-action",
    label: "剧本与动作",
    description: "单集锁稿、跨镜动作合成、增量复审与生成通道",
    tabs: [
      { key: "phase5a-script-ir", label: "剧本门禁与复审" },
      { key: "phase5a-action-hitstop", label: "动作与打击顿帧" },
    ],
  },
  // END PHASE 5A
  // BEGIN PHASE 5B
  {
    key: "phase5b-showrunner",
    label: "审片与续季",
    description: "三色审片、画框返修和工作室正史交接",
    tabs: [
      { key: "phase5b-attention-triage", label: "90 秒审片与画框" },
      { key: "phase5b-studio-vault", label: "IP 金库与续季交接" },
    ],
  },
  // END PHASE 5B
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
