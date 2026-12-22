import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import ts from "typescript";
import type * as Phase3aHelpers from "../lib/supervision-phase3a-helpers";

const root = path.resolve(import.meta.dirname, "..");

function loadPhase3aHelpers(): typeof Phase3aHelpers {
  const filePath = path.join(root, "lib/supervision-phase3a-helpers.ts");
  const compiled = ts.transpileModule(fs.readFileSync(filePath, "utf8"), {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
      esModuleInterop: true,
    },
  }).outputText;
  const mod = { exports: {} as typeof Phase3aHelpers };
  const fn = vm.runInNewContext(`(function(exports, module) { ${compiled} })`);
  fn(mod.exports, mod);
  return mod.exports;
}

const {
  buildHeartbeatSvgPolyline,
  classifyRetentionReadiness,
  describePropSide,
  evaluateLoudnessTargetStatus,
  formatMsRange,
  parseCsvTokens,
} = loadPhase3aHelpers();

test("Phase 3A API client exposes all endpoints and never leaks localFilePath", () => {
  const apiSource = fs.readFileSync(path.join(root, "lib/api/supervision-phase3a.ts"), "utf8");
  assert.ok(!apiSource.includes("localFilePath"), "Phase 3A API must never expose localFilePath");
  for (const method of [
    "listContracts",
    "upsertContract",
    "listBeats",
    "upsertBeat",
    "listForeshadows",
    "upsertForeshadow",
    "listEpistemicStates",
    "upsertEpistemicState",
    "evaluateNarrativeGate",
    "getSeasonHeartbeat",
    "upsertBlockingPlan",
    "getBlockingDetail",
    "validateSceneSpatial",
    "composeKeyframes",
    "listDialogues",
    "routeDialogue",
    "verifyLipsync",
    "searchCues",
    "registerCue",
    "listMixPlans",
    "upsertMixPlan",
    "listMasterJobs",
    "renderMastered",
  ]) {
    assert.ok(apiSource.includes(`${method}(`), `missing supervisionPhase3aApi.${method}`);
  }
});

test("supervision page mounts all 3 Phase 3A panels inside isolated Phase 3A block", () => {
  const pageSource = fs.readFileSync(
    path.join(root, "app/(dashboard)/projects/[id]/supervision/page.tsx"),
    "utf8",
  );
  for (const panel of [
    "NarrativeBeatEpistemicPanel",
    "SpatialStageBlockingPanel",
    "PerformanceSoundscapeMasteringPanel",
  ]) {
    assert.ok(pageSource.includes(panel), `supervision page missing ${panel}`);
  }
});

test("buildHeartbeatSvgPolyline maps tension scores within SVG viewport bounds", () => {
  const poly = buildHeartbeatSvgPolyline(
    [
      { beatOrder: 1, tensionScore: 0 },
      { beatOrder: 2, tensionScore: 50 },
      { beatOrder: 3, tensionScore: 100 },
    ],
    220,
    60,
    10,
  );
  assert.equal(poly, "10.0,50.0 110.0,30.0 210.0,10.0");
  assert.equal(buildHeartbeatSvgPolyline([], 220, 60), "");
});

test("classifyRetentionReadiness and evaluateLoudnessTargetStatus evaluate thresholds", () => {
  assert.equal(classifyRetentionReadiness(90).level, "STRONG");
  assert.equal(classifyRetentionReadiness(72).level, "WATCH");
  assert.equal(classifyRetentionReadiness(40).level, "CRITICAL");

  assert.equal(evaluateLoudnessTargetStatus(-14.2, -14.0).passed, true);
  assert.equal(evaluateLoudnessTargetStatus(-20.5, -14.0).passed, false);
  assert.equal(evaluateLoudnessTargetStatus(null).passed, false);
});

test("formatMsRange, describePropSide, and parseCsvTokens format values cleanly", () => {
  assert.equal(formatMsRange(400, 2650), "0.40s - 2.65s");
  assert.equal(describePropSide("VIEWER_LEFT_SIDE"), "画面左侧");
  assert.equal(describePropSide("VIEWER_RIGHT_SIDE"), "画面右侧");
  assert.deepEqual(Array.from(parseCsvTokens("玄字七号，黑钥, 内鬼")), ["玄字七号", "黑钥", "内鬼"]);
});
