import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import ts from "typescript";
import type * as Phase2aHelpers from "../lib/supervision-phase2a-helpers";

const root = path.resolve(import.meta.dirname, "..");

function loadPhase2aHelpers(): typeof Phase2aHelpers {
  const filePath = path.join(root, "lib/supervision-phase2a-helpers.ts");
  const compiled = ts.transpileModule(fs.readFileSync(filePath, "utf8"), {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
      esModuleInterop: true,
    },
  }).outputText;
  const mod = { exports: {} as typeof Phase2aHelpers };
  const fn = vm.runInNewContext(`(function(exports, module) { ${compiled} })`);
  fn(mod.exports, mod);
  return mod.exports;
}

const {
  classifyDurationRisk,
  computeLocalPromptFillProgress,
  extractVlmDimensionBars,
  formatSecondsClock,
  resolveLocalTimecodeEntry,
} = loadPhase2aHelpers();

test("Phase 2A API client exports all endpoints and never exposes host localFilePath", () => {
  const apiSource = fs.readFileSync(path.join(root, "lib/api/supervision-phase2a.ts"), "utf8");
  assert.ok(!apiSource.includes("localFilePath"), "Phase 2A API must never expose localFilePath");
  for (const method of [
    "listCharacterVariants",
    "upsertCharacterVariant",
    "listSceneRigs",
    "upsertSceneRig",
    "getContextPack",
    "listContinuityLinks",
    "upsertContinuityLink",
    "validateShotPlan",
    "compilePrompt",
    "evaluateCompletenessGate",
    "evaluateVlmCritic",
    "getLatestVlmCritic",
    "listVlmCriticReports",
    "upsertVoiceCast",
    "bindDialogueAudio",
    "upsertTimelineManifest",
    "renderAnimatic",
    "getPreVideoReadiness",
    "hotSwapShot",
    "renderRoughCut",
    "resolveTimecode",
  ]) {
    assert.ok(apiSource.includes(`${method}(`), `missing supervisionPhase2aApi.${method}`);
  }
});

test("supervision page mounts all 3 Phase 2A panels inside isolated tabs", () => {
  const pageSource = fs.readFileSync(
    path.join(root, "app/(dashboard)/projects/[id]/supervision/page.tsx"),
    "utf8",
  );
  for (const panel of [
    "SeriesBiblePromptPanel",
    "VlmContinuityCriticPanel",
    "AnimaticTimelinePanel",
  ]) {
    assert.ok(pageSource.includes(panel), `supervision page missing ${panel}`);
  }
});

test("classifyDurationRisk identifies optimal, overlong, fragmented, and invalid shot windows", () => {
  assert.equal(classifyDurationRisk(3.5).level, "OPTIMAL");
  assert.equal(classifyDurationRisk(7.2).level, "OVERLONG");
  assert.equal(classifyDurationRisk(1.1).level, "FRAGMENTED");
  assert.equal(classifyDurationRisk(0).level, "INVALID");
});

test("computeLocalPromptFillProgress tracks all 8 mandatory video prompt slots", () => {
  const partial = computeLocalPromptFillProgress({
    subjectVariantAnchors: "林舟[battle_damaged]破损风衣",
    sceneLightingAnchor: "冷蓝雨夜霓虹主光",
    cameraMovement: "SLOW_DOLLY_IN",
  });
  assert.equal(partial.filledCount, 3);
  assert.equal(partial.totalCount, 8);
  assert.equal(partial.pct, 38);
  assert.ok(partial.missing.includes("atomicActionArc"));
  assert.ok(partial.missing.includes("endFrameHandoffState"));
});

test("resolveLocalTimecodeEntry accurately resolves shotId and relative offset on rough cut timeline", () => {
  const entries = [
    {
      clipIndex: 0,
      shotId: 101,
      shotNumber: "1-1",
      sceneId: 10,
      startSec: 0,
      endSec: 3.2,
      durationSec: 3.2,
      transitionMode: "TAIL_TO_HEAD_FRAME",
      mediaResourceId: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
    },
    {
      clipIndex: 1,
      shotId: 102,
      shotNumber: "1-2",
      sceneId: 10,
      startSec: 3.2,
      endSec: 7.0,
      durationSec: 3.8,
      transitionMode: "AUDIO_JL_BRIDGE",
      mediaResourceId: "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
    },
  ];
  const hit1 = resolveLocalTimecodeEntry(entries, 1.5);
  assert.ok(hit1);
  assert.equal(hit1.entry.shotId, 101);
  assert.equal(hit1.relativeOffsetSec, 1.5);

  const hit2 = resolveLocalTimecodeEntry(entries, 5.0);
  assert.ok(hit2);
  assert.equal(hit2.entry.shotId, 102);
  assert.equal(hit2.relativeOffsetSec, 1.8);

  assert.equal(resolveLocalTimecodeEntry(entries, 9.5), null);
  assert.equal(formatSecondsClock(65.4), "01:05.4");
});

test("extractVlmDimensionBars preserves all 5 continuity evaluation dimensions", () => {
  const bars = extractVlmDimensionBars({
    id: 1,
    projectId: 11,
    targetKind: "shot",
    targetId: 301,
    mediaResourceId: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
    contactSheetMediaId: "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
    tailFrameMediaId: "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
    providerMode: "LOCAL_DETERMINISTIC",
    attemptNo: 1,
    consecutiveFailures: 0,
    maxSelfHealAttempts: 3,
    overallScore: 89,
    characterConsistencyScore: 90,
    sceneLightingScore: 88,
    framingCameraScore: 86,
    actionCompletionScore: 91,
    motionAnatomyScore: 90,
    verdict: "PASS",
    defectFrames: [],
    violatedDimensions: [],
    slotRepairSuggestions: [],
    signalMetrics: {},
    decisionId: null,
    summary: "通过",
    createTime: null,
  });
  assert.equal(bars.length, 5);
  assert.equal(bars[0].key, "characterConsistency");
  assert.equal(bars[4].score, 90);
});
