import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import type * as HelpersModule from "../lib/supervision-phase2b-helpers";

const root = path.resolve(import.meta.dirname, "..");

async function loadHelpers(): Promise<typeof HelpersModule> {
  const url = new URL("../lib/supervision-phase2b-helpers.ts", import.meta.url).href;
  return (await import(url)) as typeof HelpersModule;
}

test("Phase 2B API client exports all tournament, repair, runtime, outbox, trajectory and recipe endpoints", () => {
  const apiSource = fs.readFileSync(path.join(root, "lib/api/supervision-phase2b.ts"), "utf8");
  assert.ok(!apiSource.includes("localFilePath"), "Phase 2B API must never expose localFilePath");
  for (const method of [
    "getBudgetPools",
    "updateBudgetPools",
    "listTournaments",
    "createTournament",
    "submitTournamentCandidate",
    "resolveTournament",
    "annotateAndCompileRepair",
    "listRepairPrescriptions",
    "ackRepairPrescription",
    "listRuns",
    "createOrGetRun",
    "bindReviewer",
    "advanceRunStage",
    "listEventSubscriptions",
    "upsertEventSubscription",
    "pullOutboxEvents",
    "listDeliveryLogs",
    "replayOutboxEvent",
    "dispatchOutboxEvents",
    "recordTrajectoryStep",
    "getTrajectoryDiff",
    "listRecentTrajectory",
    "distillShotRecipe",
    "recommendShotRecipes",
    "feedbackShotRecipe",
    "getFlywheelMetrics",
  ]) {
    assert.ok(apiSource.includes(`${method}(`), `missing supervisionPhase2bApi.${method}`);
  }
});

test("supervision page mounts all 3 independent Phase 2B panels", () => {
  const pageSource = fs.readFileSync(
    path.join(root, "app/(dashboard)/projects/[id]/supervision/page.tsx"),
    "utf8",
  );
  for (const panel of [
    "TournamentSurgicalRepairPanel",
    "AgentRuntimeEventBusPanel",
    "TrajectoryRecipeFlywheelPanel",
  ]) {
    assert.ok(pageSource.includes(panel), `supervision page missing ${panel}`);
  }
});

test("computeDualPoolProgress isolates exploration and production budget pool thresholds", async () => {
  const { computeDualPoolProgress } = await loadHelpers();
  const result = computeDualPoolProgress(255, 300, 350, 700);
  assert.equal(result.explorationPct, 85);
  assert.equal(result.explorationWarning, true);
  assert.equal(result.productionPct, 50);
  assert.equal(result.productionWarning, false);

  const clamped = computeDualPoolProgress(400, 300, 0, 700);
  assert.equal(clamped.explorationClampedPct, 100);
  assert.equal(clamped.productionClampedPct, 0);
});

test("normalizeRegionBox validates normalized [0,1] bounds and rejects out-of-frame boxes", async () => {
  const { normalizeRegionBox } = await loadHelpers();
  const valid = normalizeRegionBox({ x: 0.12345, y: 0.25, width: 0.5, height: 0.5 });
  assert.deepEqual(valid, { x: 0.1235, y: 0.25, width: 0.5, height: 0.5 });
  assert.equal(normalizeRegionBox({ x: -0.1, y: 0.2, width: 0.3, height: 0.3 }), null);
  assert.equal(normalizeRegionBox({ x: 0.8, y: 0.2, width: 0.3, height: 0.3 }), null);
  assert.equal(normalizeRegionBox({ x: 0.2, y: 0.2, width: 0, height: 0.3 }), null);
});

test("buildResolveTournamentPayload excludes winner self-absorption and trims notes", async () => {
  const { buildResolveTournamentPayload } = await loadHelpers();
  const payload = buildResolveTournamentPayload(
    20,
    [
      { candidateId: 20, dimension: "sceneLighting", traitNote: "ignored self" },
      { candidateId: 21, dimension: " sceneLighting ", traitNote: " 吸收A分支雨夜霓虹冷光 " },
      { candidateId: 22, dimension: "   " },
    ],
    " 以B分支为主体 ",
  );
  assert.equal(payload.winnerCandidateId, 20);
  assert.equal(payload.directorNote, "以B分支为主体");
  assert.deepEqual(payload.absorbedTraits, [
    {
      sourceCandidateId: 21,
      dimension: "sceneLighting",
      traitNote: "吸收A分支雨夜霓虹冷光",
    },
  ]);
});

test("formatTimestampMs, smoothed win rate and flywheel trend delta compute accurately", async () => {
  const { formatTimestampMs, computeSmoothedWinRatePct, summarizeFlywheelDelta } =
    await loadHelpers();
  assert.equal(formatTimestampMs(1250), "00:01.25");
  assert.equal(formatTimestampMs(65000), "01:05.00");
  assert.equal(formatTimestampMs(null), "—");

  assert.equal(computeSmoothedWinRatePct(1, 0), 75);
  assert.ok(computeSmoothedWinRatePct(5, 0) > computeSmoothedWinRatePct(1, 0));
  assert.ok(computeSmoothedWinRatePct(1, 4) < computeSmoothedWinRatePct(1, 0));

  const delta = summarizeFlywheelDelta([
    { episodeNumber: 2, oneShotApprovalRatePct: 80, avgCostPerApprovedShot: 40 },
    { episodeNumber: 1, oneShotApprovalRatePct: 50, avgCostPerApprovedShot: 80 },
  ]);
  assert.equal(delta.hasTrend, true);
  assert.equal(delta.approvalGainPct, 30);
  assert.equal(delta.costReductionPct, 50);
});
