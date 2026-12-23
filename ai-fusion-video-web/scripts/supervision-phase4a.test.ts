import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import ts from "typescript";
import type * as Phase4aHelpers from "../lib/supervision-phase4a-helpers";

const root = path.resolve(import.meta.dirname, "..");

function loadPhase4aHelpers(): typeof Phase4aHelpers {
  const filePath = path.join(root, "lib/supervision-phase4a-helpers.ts");
  const compiled = ts.transpileModule(fs.readFileSync(filePath, "utf8"), {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
      esModuleInterop: true,
    },
  }).outputText;
  const mod = { exports: {} as typeof Phase4aHelpers };
  const fn = vm.runInNewContext(`(function(exports, module) { ${compiled} })`);
  fn(mod.exports, mod);
  return mod.exports;
}

const {
  classifyProsodyEnergy,
  formatSavedComputeLabel,
  formatTurnTakingLabel,
  parseTimeRangesInput,
  recommendAnchorSlotForAzimuth,
} = loadPhase4aHelpers();

test("Phase 4A API client exposes all endpoints and never leaks localFilePath", () => {
  const apiSource = fs.readFileSync(path.join(root, "lib/api/supervision-phase4a.ts"), "utf8");
  assert.ok(!apiSource.includes("localFilePath"), "Phase 4A API must never expose localFilePath");
  for (const method of [
    "listAnchors",
    "upsertAnchor",
    "checkAnchorCompleteness",
    "listScaleLineups",
    "composeScaleLineup",
    "compileRefPack",
    "getRefPack",
    "listSurgeryPlans",
    "createSurgeryPlan",
    "executeSurgerySplice",
    "getMangaFxSpec",
    "upsertMangaFxSpec",
    "renderMangaFx",
    "listVocalScores",
    "upsertVocalScore",
    "runProsodyGate",
    "listAcousticRigs",
    "upsertAcousticRig",
    "renderTableRead",
    "getTableRead",
    "approveTableRead",
  ]) {
    assert.ok(apiSource.includes(`${method}(`), `missing supervisionPhase4aApi.${method}`);
  }
});

test("supervision page mounts all 3 Phase 4A panels using next/image", () => {
  const pageSource = fs.readFileSync(
    path.join(root, "app/(dashboard)/projects/[id]/supervision/page.tsx"),
    "utf8",
  );
  const panels = [
    "TurnaroundAnchorMatrixPanel",
    "SubShotMangaFxStudioPanel",
    "VocalProsodyAcousticPanel",
  ];
  for (const panel of panels) {
    assert.ok(pageSource.includes(panel), `supervision page missing ${panel}`);
    const panelSource = fs.readFileSync(
      path.join(root, `app/(dashboard)/projects/[id]/supervision/_components/${panel}.tsx`),
      "utf8",
    );
    assert.ok(!panelSource.includes("<img "), `${panel} must use next/image instead of <img>`);
  }
});

test("recommendAnchorSlotForAzimuth routes camera angles and closeups accurately", () => {
  assert.equal(recommendAnchorSlotForAzimuth(0, 0, "MS"), "FRONT");
  assert.equal(recommendAnchorSlotForAzimuth(35, 0, "MS"), "FRONT");
  assert.equal(recommendAnchorSlotForAzimuth(90, 0, "MS"), "SIDE_3Q");
  assert.equal(recommendAnchorSlotForAzimuth(175, 0, "FS"), "BACK");
  assert.equal(recommendAnchorSlotForAzimuth(10, 0, "CU"), "EXPRESSION_GRID");
  assert.equal(recommendAnchorSlotForAzimuth(120, 0, "ECU"), "EXPRESSION_GRID");
});

test("parseTimeRangesInput, formatSavedComputeLabel, and prosody helpers behave deterministically", () => {
  const parsed = parseTimeRangesInput("2000-3200, 0-1500，bad");
  assert.deepEqual(
    JSON.parse(JSON.stringify(parsed.map((item) => [item.startMs, item.endMs]))),
    [
      [0, 1500],
      [2000, 3200],
    ],
  );
  assert.equal(formatSavedComputeLabel(62.5), "62.5%");
  assert.equal(formatSavedComputeLabel(-5), "0.0%");

  assert.equal(classifyProsodyEnergy(0.85, -28.0, 3.0).status, "MISMATCH");
  assert.equal(classifyProsodyEnergy(0.85, -14.0, 6.2).status, "PASS");
  assert.equal(classifyProsodyEnergy(0.15, -7.5, 4.0).status, "MISMATCH");
  assert.equal(classifyProsodyEnergy(0.5, null, null).status, "PENDING");
  assert.equal(formatTurnTakingLabel("OVERLAP_INTERRUPT", -250), "抢白叠音 (-250ms)");
  assert.equal(formatTurnTakingLabel("TENSION_SILENCE", 800), "压迫留白 (+800ms)");
});
