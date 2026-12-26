import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
  buildBatchApprovePayload,
  buildBatchRejectPayload,
  computeBudgetProgress,
  filterDecisions,
  resolveDecisionTypeForCategory,
} from "../lib/supervision-helpers.ts";

const root = path.resolve(import.meta.dirname, "..");

test("supervision API client exports all 5 capability endpoints without exposing host localFilePath", () => {
  const apiSource = fs.readFileSync(path.join(root, "lib/api/supervision.ts"), "utf8");
  assert.ok(!apiSource.includes("localFilePath"), "supervision API must never expose localFilePath");
  for (const method of [
    "listGovernanceTargets",
    "transitionTarget",
    "listLeases",
    "releaseLease",
    "evaluateGates",
    "listPrechecks",
    "listDecisions",
    "submitDecision",
    "decide",
    "listDefectTags",
    "batchSignOff",
    "getTargetDiff",
    "syncLineage",
    "getRerunManifest",
    "getAestheticContext",
    "listAestheticMemory",
    "createAestheticRule",
    "getPipelineFunnel",
    "updateBudget",
  ]) {
    assert.ok(apiSource.includes(`${method}(`), `missing supervisionApi.${method}`);
  }
});

test("project sidebar registers supervision navigation entry and page mounts all 4 panels", () => {
  const sidebarSource = fs.readFileSync(path.join(root, "components/dashboard/sidebar-nav.tsx"), "utf8");
  assert.ok(sidebarSource.includes('href: "/supervision"'), "sidebar missing /supervision route");

  const pageSource = fs.readFileSync(
    path.join(root, "app/(dashboard)/projects/[id]/supervision/page.tsx"),
    "utf8",
  );
  for (const panel of [
    "DecisionInboxPanel",
    "SignOffLineagePanel",
    "GatesPrecheckPanel",
    "ObservabilityPanel",
  ]) {
    assert.ok(pageSource.includes(panel), `supervision page missing ${panel}`);
  }
});

test("filterDecisions narrows inbox items by status and decisionType accurately", () => {
  const items = [
    { id: 1, status: "PENDING", decisionType: "MILESTONE_LOCK" },
    { id: 2, status: "PENDING", decisionType: "EXCEPTION_ESCALATION" },
    { id: 3, status: "APPROVED_LOCKED", decisionType: "MILESTONE_LOCK" },
  ];
  assert.equal(filterDecisions(items, { status: "ALL", decisionType: "ALL" }).length, 3);
  assert.deepEqual(
    filterDecisions(items, { status: "PENDING", decisionType: "EXCEPTION_ESCALATION" }).map((i) => i.id),
    [2],
  );
  assert.deepEqual(
    filterDecisions(items, { status: "APPROVED_LOCKED", decisionType: "ALL" }).map((i) => i.id),
    [3],
  );
});

test("batch sign-off payload builders normalize defect tags, timecode and lock flag", () => {
  const approve = buildBatchApprovePayload([
    { targetKind: "shot", targetId: 10, targetVersion: 3, dependencyDigest: "review-10" },
    { targetKind: "shot", targetId: 11, targetVersion: 3, dependencyDigest: "review-11" },
  ]);
  assert.equal(approve.lockApproved, true);
  assert.equal(approve.approvals.length, 2);
  assert.equal(approve.approvals[1].dependencyDigest, "review-11");
  assert.equal(approve.approvals[1].targetVersion, 3);
  assert.equal(approve.rejections.length, 0);

  const reject = buildBatchRejectPayload(
    [{ targetKind: "shot", targetId: 12, targetVersion: 3, dependencyDigest: "review-12" }],
    ["CHARACTER_COLLAPSE", "CHARACTER_COLLAPSE", "  "],
    " 00:01.5 ",
    " 角色侧脸漂移 ",
  );
  assert.equal(reject.lockApproved, false);
  assert.equal(reject.rejections[0].dependencyDigest, "review-12");
  assert.equal(reject.rejections[0].targetVersion, 3);
  assert.deepEqual(reject.rejections[0].defectTags, ["CHARACTER_COLLAPSE"]);
  assert.equal(reject.rejections[0].timecode, "00:01.5");
  assert.equal(reject.rejections[0].note, "角色侧脸漂移");
});

test("budget progress and decision category mapping preserve exact thresholds", () => {
  const warning = computeBudgetProgress(850, 1000, 80);
  assert.equal(warning.remainingUnits, 150);
  assert.equal(warning.usagePct, 85);
  assert.equal(warning.warningTriggered, true);
  assert.equal(warning.budgetExceeded, false);

  const exceeded = computeBudgetProgress(1200, 1000, 80);
  assert.equal(exceeded.remainingUnits, 0);
  assert.equal(exceeded.clampedPct, 100);
  assert.equal(exceeded.budgetExceeded, true);

  assert.equal(resolveDecisionTypeForCategory("SYNOPSIS"), "MILESTONE_LOCK");
  assert.equal(resolveDecisionTypeForCategory("BUDGET_EXCEEDED"), "EXCEPTION_ESCALATION");
  assert.equal(resolveDecisionTypeForCategory("LOCKED_OVERRIDE"), "EXCEPTION_ESCALATION");
});
