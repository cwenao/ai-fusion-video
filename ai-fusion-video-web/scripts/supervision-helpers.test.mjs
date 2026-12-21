import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";

const root = path.resolve(import.meta.dirname, "..");

test("supervision API client exports all 5 capability endpoints", () => {
  const apiSource = fs.readFileSync(path.join(root, "lib/api/supervision.ts"), "utf8");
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
