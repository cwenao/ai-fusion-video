import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import type * as NavModule from "../lib/supervision-navigation";

const webRoot = path.resolve(import.meta.dirname, "..");
const repoRoot = path.resolve(webRoot, "..");

async function loadNavigation(): Promise<typeof NavModule> {
  const url = new URL("../lib/supervision-navigation.ts", import.meta.url).href;
  return (await import(url)) as typeof NavModule;
}

test("unified supervision workspace organizes all 16 baseline panels across 5+ domain groups with no duplicate keys", async () => {
  const { SUPERVISION_GROUPS, ALL_SUPERVISION_TABS, findGroupForTab } = await loadNavigation();
  // 保留 Phase 3 五大分组与 16 个面板基线，兼容 Phase 4A/4B 新增分组
  assert.ok(SUPERVISION_GROUPS.length >= 5);
  assert.ok(ALL_SUPERVISION_TABS.length >= 16);
  assert.equal(new Set(ALL_SUPERVISION_TABS).size, ALL_SUPERVISION_TABS.length);

  assert.equal(findGroupForTab("screening-autonomy"), "showrunner-orchestration");
  assert.equal(findGroupForTab("model-router"), "showrunner-orchestration");
  assert.equal(findGroupForTab("season-dag"), "showrunner-orchestration");
  assert.equal(findGroupForTab("phase3a-narrative"), "narrative-stage-sound");
  assert.equal(findGroupForTab("phase3a-stage-blocking"), "narrative-stage-sound");
  assert.equal(findGroupForTab("phase3a-soundscape"), "narrative-stage-sound");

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
  ]) {
    assert.ok(pageSource.includes(panel), `supervision/page.tsx missing panel ${panel}`);
  }
  assert.ok(!pageSource.includes("<img"), "supervision/page.tsx must not use raw <img>");
});

test("Phase 3A and 3B TS API clients match every backend controller endpoint URL verbatim", () => {
  const checks = [
    {
      controller: path.join(
        repoRoot,
        "ai-fusion-video/src/main/java/com/stonewu/fusion/controller/supervision/phase3a/Phase3aSupervisionController.java",
      ),
      apiClient: path.join(webRoot, "lib/api/supervision-phase3a.ts"),
      expectedCount: 26,
    },
    {
      controller: path.join(
        repoRoot,
        "ai-fusion-video/src/main/java/com/stonewu/fusion/controller/supervision/phase3b/Phase3bSupervisionController.java",
      ),
      apiClient: path.join(webRoot, "lib/api/supervision-phase3b.ts"),
      expectedCount: 26,
    },
  ];

  for (const check of checks) {
    const ctrlSource = fs.readFileSync(check.controller, "utf8");
    const apiSource = fs.readFileSync(check.apiClient, "utf8");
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
});

test("screening workspace client and panel surface Loop G mastered LUFS and narrative/dialogue badges", () => {
  const apiSource = fs.readFileSync(path.join(webRoot, "lib/api/supervision-phase3b.ts"), "utf8");
  for (const field of [
    "masteredVideoMediaId",
    "measuredLufs",
    "activePlaybackMediaId",
    "narrativeBeatTypes",
    "dialogueDeliveryMode",
    "lipsyncAlignmentScore",
  ]) {
    assert.ok(apiSource.includes(field), `supervision-phase3b.ts missing Loop G field ${field}`);
  }

  const panelSource = fs.readFileSync(
    path.join(
      webRoot,
      "app/(dashboard)/projects/[id]/supervision/_components/ShowrunnerScreeningAutonomyPanel.tsx",
    ),
    "utf8",
  );
  assert.ok(panelSource.includes("measuredLufs"));
  assert.ok(panelSource.includes("dialogueDeliveryMode"));
  assert.ok(panelSource.includes("narrativeBeatTypes"));
});

test("ShowrunnerScreeningAutonomyPanel defaults alsoCalibrateTaste to false and only sends taste fields when opted in", () => {
  const panelSource = fs.readFileSync(
    path.join(
      webRoot,
      "app/(dashboard)/projects/[id]/supervision/_components/ShowrunnerScreeningAutonomyPanel.tsx",
    ),
    "utf8",
  );
  assert.ok(
    panelSource.includes("useState(false)") && panelSource.includes("alsoCalibrateTaste"),
    "alsoCalibrateTaste must be an explicit boolean state defaulting to false",
  );
  assert.ok(
    panelSource.includes("同步记入 VLM 审美纠偏样本"),
    "ROUTE_REPAIR must render an explicit checkbox label for taste calibration opt-in",
  );
  assert.ok(
    !panelSource.includes('alsoCalibrateTaste: actionType === "ROUTE_REPAIR"'),
    "ROUTE_REPAIR must not unconditionally force alsoCalibrateTaste=true",
  );
  assert.ok(
    panelSource.includes('actionType === "CALIBRATE_TASTE" || (actionType === "ROUTE_REPAIR" && alsoCalibrateTaste)'),
    "taste calibration fields must only be sent for CALIBRATE_TASTE or opted-in ROUTE_REPAIR",
  );
});

test("SKILL.md stays 100% verbatim aligned with McpProjectTool.java and all 16 Event Outbox types", () => {
  const toolJava = fs.readFileSync(
    path.join(repoRoot, "ai-fusion-video/src/main/java/com/stonewu/fusion/service/mcp/McpProjectTool.java"),
    "utf8",
  );
  const enumBody = toolJava.split("enum McpProjectTool {")[1].split("final boolean write;")[0];
  const toolRegex = /^\s*([A-Z][A-Z0-9_]+)\s*\(/gm;
  const allTools = new Set<string>();
  let m: RegExpExecArray | null;
  while ((m = toolRegex.exec(enumBody)) !== null) {
    allTools.add(`fusion_${m[1].toLowerCase()}`);
  }
  // 保留 Phase 3 的 153 个工具基线，兼容 Phase 4A/4B 新增工具
  assert.ok(allTools.size >= 153);

  const skill = fs.readFileSync(
    path.join(repoRoot, ".agents/skills/fusion-multi-model-orchestration/SKILL.md"),
    "utf8",
  );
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
        Array.from(allTools).some((t) => t.startsWith(tok)),
        `SKILL.md prefix ${tok} matches no tool`,
      );
    } else {
      assert.ok(allTools.has(tok), `SKILL.md mentions unknown tool ${tok}`);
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
  const eventTypes: string[] = [];
  while ((m = evRegex.exec(eventJava)) !== null) {
    eventTypes.push(m[1]);
  }
  const phase3BaselineEvents = [
    "RUN_STAGE_UPDATED",
    "REVIEW_REQUESTED",
    "GENERATION_COMPLETED",
    "CRITIC_SELF_HEAL_REQUIRED",
    "DECISION_RESOLVED",
    "TOURNAMENT_RESOLVED",
    "REPAIR_PRESCRIPTION_ISSUED",
    "LINEAGE_DIRTY_PROPAGATED",
    "EPISODE_MASTER_RENDERED",
    "NARRATIVE_EPISTEMIC_BLOCKED",
    "STAGE_AXIS_CROSS_BLOCKED",
    "MODEL_ROUTE_DEGRADED",
    "AUTONOMY_AUTO_APPROVED",
    "TASTE_CALIBRATION_UPDATED",
    "CROSS_EPISODE_CIRCUIT_TRIPPED",
    "CROSS_EPISODE_CIRCUIT_RECOVERED",
  ];
  assert.ok(eventTypes.length >= 16);
  for (const ev of phase3BaselineEvents) {
    assert.ok(eventTypes.includes(ev), `Phase2bEventTypes missing baseline event ${ev}`);
    assert.ok(skill.includes(ev), `SKILL.md missing baseline event type ${ev}`);
  }
});
