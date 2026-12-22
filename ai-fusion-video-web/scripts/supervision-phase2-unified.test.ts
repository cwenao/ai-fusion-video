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

test("supervision workspace organizes all 10 panels across 3 clear domain groups", async () => {
  const { SUPERVISION_GROUPS, ALL_SUPERVISION_TABS, findGroupForTab } = await loadNavigation();
  assert.ok(SUPERVISION_GROUPS.length >= 3);
  assert.ok(ALL_SUPERVISION_TABS.length >= 10);
  assert.equal(new Set(ALL_SUPERVISION_TABS).size, ALL_SUPERVISION_TABS.length);

  assert.equal(findGroupForTab("decisions"), "governance");
  assert.equal(findGroupForTab("signoff"), "governance");
  assert.equal(findGroupForTab("gates"), "governance");
  assert.equal(findGroupForTab("observability"), "governance");
  assert.equal(findGroupForTab("bible-prompt"), "creation-preview");
  assert.equal(findGroupForTab("vlm-critic"), "creation-preview");
  assert.equal(findGroupForTab("animatic-timeline"), "creation-preview");
  assert.equal(findGroupForTab("phase2b-tournament"), "exploration-flywheel");
  assert.equal(findGroupForTab("phase2b-runtime"), "exploration-flywheel");
  assert.equal(findGroupForTab("phase2b-flywheel"), "exploration-flywheel");

  const pageSource = fs.readFileSync(
    path.join(webRoot, "app/(dashboard)/projects/[id]/supervision/page.tsx"),
    "utf8",
  );
  for (const panel of [
    "DecisionInboxPanel",
    "SignOffLineagePanel",
    "GatesPrecheckPanel",
    "ObservabilityPanel",
    "SeriesBiblePromptPanel",
    "VlmContinuityCriticPanel",
    "AnimaticTimelinePanel",
    "TournamentSurgicalRepairPanel",
    "AgentRuntimeEventBusPanel",
    "TrajectoryRecipeFlywheelPanel",
  ]) {
    assert.ok(pageSource.includes(panel), `supervision/page.tsx missing panel ${panel}`);
  }
});

test("cross-phase synergy APIs and L1 timeline apply action are wired in frontend clients", () => {
  const p2aApi = fs.readFileSync(path.join(webRoot, "lib/api/supervision-phase2a.ts"), "utf8");
  assert.ok(p2aApi.includes("recommendedRecipes: RecommendedRecipeSummary[]"));
  assert.ok(p2aApi.includes("recipeGuidance?: RecipeGuidance | null"));
  assert.ok(p2aApi.includes("recipeId?: number"));

  const p2bApi = fs.readFileSync(path.join(webRoot, "lib/api/supervision-phase2b.ts"), "utf8");
  assert.ok(p2bApi.includes("applyL1PrescriptionToTimeline("));
  assert.ok(p2bApi.includes("autoApplyL1ToTimeline?: boolean"));

  const repairSection = fs.readFileSync(
    path.join(
      webRoot,
      "app/(dashboard)/projects/[id]/supervision/_components/Phase2bSurgicalRepairSection.tsx",
    ),
    "utf8",
  );
  assert.ok(repairSection.includes("handleApplyL1ToTimeline"));
  assert.ok(repairSection.includes("应用至时间线"));
});

test("upgraded fusion-multi-model-orchestration SKILL.md covers round 1 + phase 2a + phase 2b contracts", () => {
  const skillPath = path.join(
    repoRoot,
    ".agents/skills/fusion-multi-model-orchestration/SKILL.md",
  );
  assert.ok(fs.existsSync(skillPath), "SKILL.md must exist in repo");
  const skill = fs.readFileSync(skillPath, "utf8");
  for (const token of [
    "fusion_run_create_or_get",
    "fusion_run_bind_reviewer",
    "fusion_context_pack_get",
    "fusion_shot_recipe_recommend",
    "fusion_shot_plan_validate",
    "TAIL_TO_HEAD_FRAME",
    "AXIS_EYELINE_MATCH_CUT",
    "AUDIO_JL_BRIDGE",
    "fusion_video_prompt_compile",
    "fusion_video_prompt_completeness_gate",
    "fusion_animatic_render",
    "ANIMATIC_PRE_VIZ",
    "fusion_vlm_critic_evaluate",
    "fusion_timeline_hot_swap_shot",
    "fusion_timeline_render_rough_cut",
    "fusion_tournament_",
    "fusion_repair_",
    "fusion_event_outbox_pull",
    "requestId",
  ]) {
    assert.ok(skill.includes(token), `SKILL.md missing required token: ${token}`);
  }
});
