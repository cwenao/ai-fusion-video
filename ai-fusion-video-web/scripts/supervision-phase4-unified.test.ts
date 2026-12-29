import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import type * as NavModule from "../lib/supervision-navigation";
import type * as HelpersModule from "../lib/supervision-phase4b-helpers";

const webRoot = path.resolve(import.meta.dirname, "..");
const repoRoot = path.resolve(webRoot, "..");

async function loadNavigation(): Promise<typeof NavModule> {
  const url = new URL("../lib/supervision-navigation.ts", import.meta.url).href;
  return (await import(url)) as typeof NavModule;
}

async function loadHelpers(): Promise<typeof HelpersModule> {
  const url = new URL("../lib/supervision-phase4b-helpers.ts", import.meta.url).href;
  return (await import(url)) as typeof HelpersModule;
}

test("unified Phase 4 supervision workspace registers all 22 panels across 7 groups with no duplicates", async () => {
  const { SUPERVISION_GROUPS, ALL_SUPERVISION_TABS, findGroupForTab } = await loadNavigation();
  // BEGIN PHASE 5A
  // BEGIN PHASE 5B
  assert.ok(SUPERVISION_GROUPS.length >= 7);
  assert.ok(ALL_SUPERVISION_TABS.length >= 22);
  assert.ok(new Set(ALL_SUPERVISION_TABS).size >= 22);
  assert.equal(new Set(ALL_SUPERVISION_TABS).size, ALL_SUPERVISION_TABS.length);
  // END PHASE 5B
  // END PHASE 5A

  assert.equal(findGroupForTab("phase4a-anchors"), "phase4a-craft-studio");
  assert.equal(findGroupForTab("phase4a-surgery-mangafx"), "phase4a-craft-studio");
  assert.equal(findGroupForTab("phase4a-vocal-acoustics"), "phase4a-craft-studio");
  assert.equal(findGroupForTab("phase4b-executive-directives"), "phase4b-showrunner");
  assert.equal(findGroupForTab("phase4b-workbench-drift"), "phase4b-showrunner");
  assert.equal(findGroupForTab("phase4b-release-retention"), "phase4b-showrunner");

  const pageSource = fs.readFileSync(
    path.join(webRoot, "app/(dashboard)/projects/[id]/supervision/page.tsx"),
    "utf8",
  );
  for (const panel of [
    "DecisionInboxPanel",
    "SignOffLineagePanel",
    "GatesPrecheckPanel",
    "ObservabilityPanel",
    "ShowrunnerScreeningAutonomyPanel",
    "ModelTierCapabilityRouterPanel",
    "SeasonBatchDagSimulatorPanel",
    "SeriesBiblePromptPanel",
    "VlmContinuityCriticPanel",
    "AnimaticTimelinePanel",
    "NarrativeBeatEpistemicPanel",
    "SpatialStageBlockingPanel",
    "PerformanceSoundscapeMasteringPanel",
    "TournamentSurgicalRepairPanel",
    "AgentRuntimeEventBusPanel",
    "TrajectoryRecipeFlywheelPanel",
    "TurnaroundAnchorMatrixPanel",
    "SubShotMangaFxStudioPanel",
    "VocalProsodyAcousticPanel",
    "AgentWorkbenchWorldDriftPanel",
    "ExecutiveDirectiveCockpitPanel",
    "ReleaseSafeZoneRetentionPanel",
    "ShowrunnerTriModeShell",
  ]) {
    assert.ok(pageSource.includes(panel), `supervision/page.tsx missing ${panel}`);
  }
  assert.ok(!pageSource.includes("<img"), "supervision/page.tsx must not use raw <img>");
});

test("ShowrunnerTriModeShell maps all 22 panels accurately across the 3 main lanes", async () => {
  const { SUPERVISION_GROUPS, ALL_SUPERVISION_TABS } = await loadNavigation();
  const { buildTriModeLaneMap } = await loadHelpers();

  const laneMap = buildTriModeLaneMap(SUPERVISION_GROUPS);
  const allMapped = [
    ...laneMap.cockpit,
    ...laneMap["screening-craft"],
    ...laneMap["season-flywheel"],
  ].map((entry) => entry.tab.key);

  assert.equal(allMapped.length, ALL_SUPERVISION_TABS.length);
  // BEGIN PHASE 5A
  // BEGIN PHASE 5B
  assert.ok(new Set(allMapped).size >= 22);
  assert.equal(new Set(allMapped).size, allMapped.length);
  // END PHASE 5B
  // END PHASE 5A

  // Phase 4A 全部 3 个面板精准归入「沉浸看片与漫剧微创台」
  for (const tab of ["phase4a-anchors", "phase4a-surgery-mangafx", "phase4a-vocal-acoustics"]) {
    assert.ok(
      laneMap["screening-craft"].some((e) => e.tab.key === tab),
      `${tab} must be routed to screening-craft lane`,
    );
  }
  // Phase 4B 全部 3 个面板归入对应主航道
  assert.ok(laneMap.cockpit.some((e) => e.tab.key === "phase4b-executive-directives"));
  assert.ok(laneMap["screening-craft"].some((e) => e.tab.key === "phase4b-release-retention"));
  assert.ok(laneMap["season-flywheel"].some((e) => e.tab.key === "phase4b-workbench-drift"));

  // 验证工程深潜检查器动态遍历 SUPERVISION_GROUPS
  const shellSource = fs.readFileSync(
    path.join(webRoot, "app/(dashboard)/projects/[id]/supervision/_components/ShowrunnerTriModeShell.tsx"),
    "utf8",
  );
  assert.ok(shellSource.includes("SUPERVISION_GROUPS.map"));
  assert.ok(shellSource.includes("Agent 运行态深潜检查器"));
});

test("Phase 4A (21) and Phase 4B (24) REST controllers match TS API clients verbatim without localFilePath", () => {
  const checks = [
    {
      controller: path.join(
        repoRoot,
        "ai-fusion-video/src/main/java/com/stonewu/fusion/controller/supervision/phase4a/Phase4aSupervisionController.java",
      ),
      apiClient: path.join(webRoot, "lib/api/supervision-phase4a.ts"),
      expectedCount: 21,
    },
    {
      controller: path.join(
        repoRoot,
        "ai-fusion-video/src/main/java/com/stonewu/fusion/controller/supervision/phase4b/Phase4bSupervisionController.java",
      ),
      apiClient: path.join(webRoot, "lib/api/supervision-phase4b.ts"),
      expectedCount: 24,
    },
  ];
  for (const check of checks) {
    const ctrlSource = fs.readFileSync(check.controller, "utf8");
    const apiSource = fs.readFileSync(check.apiClient, "utf8");
    assert.ok(!apiSource.includes("localFilePath"), `${check.apiClient} must never expose localFilePath`);
    const regex = /@(Get|Post|Put|Delete)Mapping\("([^"]+)"\)/g;
    const endpoints: string[] = [];
    let match: RegExpExecArray | null;
    while ((match = regex.exec(ctrlSource)) !== null) {
      endpoints.push(match[2]);
    }
    assert.equal(endpoints.length, check.expectedCount, `endpoint count mismatch for ${check.controller}`);
    for (const endpoint of endpoints) {
      const escaped = endpoint
        .replace(/[.*+?^${}()|[\]\\]/g, "\\$&")
        .replace(/\\\{[^}]+\\\}/g, "\\$\\{[^}]+\\}");
      assert.match(apiSource, new RegExp(escaped), `API client missing endpoint ${endpoint}`);
    }
  }

  // [P2-5] 校验 3 处已修复的前端 DTO 契约字段
  const p4aApi = fs.readFileSync(path.join(webRoot, "lib/api/supervision-phase4a.ts"), "utf8");
  const p4bApi = fs.readFileSync(path.join(webRoot, "lib/api/supervision-phase4b.ts"), "utf8");
  assert.match(p4aApi, /executeSurgerySplice[\s\S]*applyToTimeline\?:\s*boolean/);
  assert.match(p4bApi, /ChooseOptionResult[\s\S]*surgeryPlanId:\s*number\s*\|\s*null/);
  assert.match(p4bApi, /dryRunDirective[\s\S]*panelLayout\?:\s*string[\s\S]*speedlineStyle\?:\s*string[\s\S]*acousticSpacePreset\?:\s*string/);
});

test("SKILL.md is 100% verbatim aligned with all 213/137 MCP tools and 31 Phase2bEventTypes events", () => {
  const toolJava = fs.readFileSync(
    path.join(repoRoot, "ai-fusion-video/src/main/java/com/stonewu/fusion/service/mcp/McpProjectTool.java"),
    "utf8",
  );
  const enumBody = toolJava.split("enum McpProjectTool {")[1].split("final boolean write;")[0];
  const toolRegex = /^\s*([A-Z][A-Z0-9_]+)\s*\(/gm;
  const allTools: string[] = [];
  let m: RegExpExecArray | null;
  while ((m = toolRegex.exec(enumBody)) !== null) {
    allTools.push(`fusion_${m[1].toLowerCase()}`);
  }
  // BEGIN PHASE 5A
  // BEGIN PHASE 5B
  assert.equal(allTools.length, 213);
  assert.ok(new Set(allTools).size >= 213);
  assert.equal(new Set(allTools).size, allTools.length);
  // END PHASE 5B
  // END PHASE 5A
  const allToolSet = new Set(allTools);
  const supervisionTools = allTools.slice(allTools.indexOf("fusion_governance_state_get"));
  // BEGIN PHASE 5A
  // BEGIN PHASE 5B
  assert.equal(supervisionTools.length, 137);
  // END PHASE 5B
  // END PHASE 5A

  const skill = fs.readFileSync(
    path.join(repoRoot, ".agents/skills/fusion-multi-model-orchestration/SKILL.md"),
    "utf8",
  );
  assert.ok(skill.includes("137 个监督与 AI-Native 工具"));
  assert.ok(skill.includes("213 个 MCP 工具"));
  // BEGIN PHASE 5A
  // BEGIN PHASE 5B
  for (const supTool of supervisionTools) {
    assert.ok(skill.includes(supTool), `SKILL.md missing supervision tool ${supTool}`);
  }
  // END PHASE 5B
  // END PHASE 5A
  const endpoint = fs.readFileSync(
    path.join(repoRoot, "ai-fusion-video/src/main/java/com/stonewu/fusion/service/mcp/McpProjectEndpoint.java"),
    "utf8",
  );
  const prompts = new Set(endpoint.match(/fusion_prompt_[a-z_]+/g));
  assert.equal(prompts.size, 3);
  const mentioned = skill.match(/fusion_[a-z0-9_]+/g) ?? [];
  for (const tok of mentioned) {
    if (tok.startsWith("fusion_prompt_") && prompts.has(tok)) {
      continue;
    }
    if (tok.endsWith("_")) {
      assert.ok(
        allTools.some((t) => t.startsWith(tok)),
        `SKILL.md prefix ${tok} matches no tool`,
      );
    } else {
      assert.ok(allToolSet.has(tok), `SKILL.md mentions unknown tool ${tok}`);
    }
  }

  const eventJava = fs.readFileSync(
    path.join(
      repoRoot,
      "ai-fusion-video/src/main/java/com/stonewu/fusion/service/supervision/phase2b/Phase2bEventTypes.java",
    ),
    "utf8",
  );
  const evRegex = /public static final String [A-Z0-9_]+ = "([A-Z0-9_]+)";/g;
  const events: string[] = [];
  while ((m = evRegex.exec(eventJava)) !== null) {
    events.push(m[1]);
  }
  // BEGIN PHASE 5A
  // BEGIN PHASE 5B
  assert.equal(events.length, 31);
  for (const ev of events) {
    assert.ok(skill.includes(ev), `SKILL.md missing event ${ev}`);
  }
  // END PHASE 5B
  // END PHASE 5A
});
