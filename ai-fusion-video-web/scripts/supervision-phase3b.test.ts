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

test("supervision page mounts all 3 independent Phase 3B panels with managed candidate media", () => {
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
  assert.match(screeningSource, /<SafeImage\b/);
  assert.match(screeningSource, /playbackRef = managedPreviewReference\(workspace\?\.activePlaybackMediaId\)/);
  assert.match(screeningSource, /playbackRef && \([\s\S]*?<ManagedVideo\b[^>]*src=\{playbackRef\}[^>]*controls/);
  assert.match(screeningSource, /<CandidatePreview\b[^>]*source=\{previewCandidateRef\}/);
  assert.doesNotMatch(screeningSource, /\/api\/media-content\//);
});

test("Phase 3B pure helpers calculate savings, win rate, timecode, episode parsing, and DAG matrix", async () => {
  const {
    computeSavingsSummary,
    computeLaplaceWinRatePct,
    formatEpisodeTimecode,
    parseEpisodeNumbersInput,
    summarizeDagNodeMatrix,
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

});

test("screening previews keep the timeline separate from the first distinct managed candidate", async () => {
  const { screeningCandidateMediaId } = await loadHelpers();
  const { managedPreviewReference } = await import(new URL("../lib/supervision-media.ts", import.meta.url).href);
  const timeline = "ec759d38-8307-43ef-a4b0-58d5de6b4f04";
  const other = "b15bb25a-dd31-438f-ae8c-b475aa235e26";
  const same = [{ candidates: [{ mediaResourceId: null }, { mediaResourceId: ` ${timeline} ` }] }];
  assert.equal(managedPreviewReference(timeline), `media://${timeline}`);
  assert.equal(screeningCandidateMediaId(timeline, same), null);
  assert.equal(screeningCandidateMediaId(null, same), timeline);
  const candidate = screeningCandidateMediaId(timeline, [...same, { candidates: [{ mediaResourceId: other }] }]);
  assert.equal(managedPreviewReference(candidate), `media://${other}`);
});

test("看片室切点使用下一镜证据，末帧及后端允许的尾差仍使用末镜证据", async () => {
  const { screeningShotAt } = await loadHelpers();
  const shots = [
    { startTimeMs: 0, endTimeMs: 1000, dependencyDigest: "first" },
    { startTimeMs: 1000, endTimeMs: 3000, dependencyDigest: "last" },
  ];
  assert.equal(screeningShotAt(shots, 999)?.dependencyDigest, "first");
  assert.equal(screeningShotAt(shots, 1000)?.dependencyDigest, "last");
  assert.equal(screeningShotAt(shots, 3000)?.dependencyDigest, "last");
  assert.equal(screeningShotAt(shots, 3050)?.dependencyDigest, "last");
  assert.equal(screeningShotAt(shots, 3051), undefined);
});
