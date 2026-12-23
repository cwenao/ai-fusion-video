import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import type * as HelpersModule from "../lib/supervision-phase3b-helpers";

const webRoot = path.resolve(import.meta.dirname, "..");

async function loadHelpers(): Promise<typeof HelpersModule> {
  const url = new URL("../lib/supervision-phase3b-helpers.ts", import.meta.url).href;
  return (await import(url)) as typeof HelpersModule;
}

test("Phase 3B API client exposes all router, autonomy, screening, and season DAG endpoints without host paths", () => {
  const apiSource = fs.readFileSync(path.join(webRoot, "lib/api/supervision-phase3b.ts"), "utf8");
  assert.ok(!apiSource.includes("localFilePath"), "Phase 3B API must never expose localFilePath");
  for (const method of [
    "listModelProfiles",
    "upsertModelProfile",
    "getRoutingSummary",
    "listRoutingPlans",
    "classifyAndRouteShot",
    "reportRouteOutcome",
    "renderBTier25d",
    "getAutonomyPolicy",
    "upsertAutonomyPolicy",
    "evaluateAutonomyGate",
    "listAutonomyAudits",
    "recordTasteCalibration",
    "toggleTasteCalibration",
    "getTasteCalibrationPack",
    "getScreeningWorkspace",
    "submitScreeningAction",
    "simulateDryRun",
    "listDryRuns",
    "listBatches",
    "getBatch",
    "createAndStartBatch",
    "claimNextReadyNode",
    "completeDagNode",
    "tripCircuitBreaker",
    "recoverCircuitBreaker",
  ]) {
    assert.ok(apiSource.includes(`${method}(`), `missing supervisionPhase3bApi.${method}`);
  }
});

test("supervision page mounts all 3 independent Phase 3B panels and uses next/image unoptimized", () => {
  const pageSource = fs.readFileSync(
    path.join(webRoot, "app/(dashboard)/projects/[id]/supervision/page.tsx"),
    "utf8",
  );
  for (const panel of [
    "ModelTierCapabilityRouterPanel",
    "ShowrunnerScreeningAutonomyPanel",
    "SeasonBatchDagSimulatorPanel",
  ]) {
    assert.ok(pageSource.includes(panel), `supervision/page.tsx missing ${panel}`);
  }

  const screeningSource = fs.readFileSync(
    path.join(
      webRoot,
      "app/(dashboard)/projects/[id]/supervision/_components/ShowrunnerScreeningAutonomyPanel.tsx",
    ),
    "utf8",
  );
  assert.ok(screeningSource.includes("<Image"), "screening panel must use next/image");
  assert.ok(screeningSource.includes("unoptimized"), "dynamic preview image must set unoptimized");
});

test("Phase 3B pure helpers calculate savings, win rate, timecode, episode parsing, and DAG matrix", async () => {
  const {
    computeSavingsSummary,
    computeLaplaceWinRatePct,
    formatEpisodeTimecode,
    parseEpisodeNumbersInput,
    summarizeDagNodeMatrix,
    resolveManagedPreviewUrl,
  } = await loadHelpers();

  const savings = computeSavingsSummary(154, 10);
  assert.equal(savings.baseline, 385);
  assert.equal(savings.savedUnits, 231);
  assert.equal(savings.savingsPct, 60);

  assert.equal(computeLaplaceWinRatePct(3, 1, 0, 0), 75);
  assert.equal(computeLaplaceWinRatePct(3, 1, 1, 0), 60);
  assert.equal(computeLaplaceWinRatePct(3, 1, 1, 1), 80);

  assert.equal(formatEpisodeTimecode(4250), "00:04.25");
  assert.equal(formatEpisodeTimecode(null), "00:00.00");

  assert.deepEqual(parseEpisodeNumbersInput("1-3, 5 2"), [1, 2, 3, 5]);
  assert.deepEqual(parseEpisodeNumbersInput("  "), []);

  const matrix = summarizeDagNodeMatrix([
    { episodeNumber: 0, stageCode: "SEASON_BIBLE_LOCK", status: "SUCCEEDED" },
    { episodeNumber: 1, stageCode: "EP_VIDEO_GENERATION", status: "RUNNING" },
    { episodeNumber: 2, stageCode: "EP_VIDEO_GENERATION", status: "FROZEN_CIRCUIT_BREAK" },
    { episodeNumber: 3, stageCode: "EP_SCRIPT_STORYBOARD", status: "READY" },
  ]);
  assert.deepEqual(matrix.episodeNumbers, [0, 1, 2, 3]);
  assert.equal(matrix.succeededCount, 1);
  assert.equal(matrix.runningCount, 1);
  assert.equal(matrix.frozenCount, 1);
  assert.equal(matrix.readyCount, 1);

  assert.equal(resolveManagedPreviewUrl("abc-123"), "/api/media-content/abc-123");
  assert.equal(resolveManagedPreviewUrl(" "), null);
});
