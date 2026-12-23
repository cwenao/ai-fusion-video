import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import type * as NavModule from "../lib/supervision-navigation";
import type * as HelpersModule from "../lib/supervision-phase4b-helpers";

const webRoot = path.resolve(import.meta.dirname, "..");
const repoRoot = path.resolve(webRoot, "..");

async function loadNavigation(): Promise<typeof NavModule> {
  const url = new URL("../lib/supervision-navigation.ts", import.meta.url).href;
  return (await import(url)) as typeof NavModule;
}

async function loadHelpers(): Promise<typeof HelpersModule> {
  const url = new URL("../lib/supervision-phase4b-helpers.ts", import.meta.url).href;
  return (await import(url)) as typeof HelpersModule;
}

test("Phase 4B TS API client matches every Phase4bSupervisionController endpoint verbatim without host paths", () => {
  const controllerPath = path.join(
    repoRoot,
    "ai-fusion-video/src/main/java/com/stonewu/fusion/controller/supervision/phase4b/Phase4bSupervisionController.java",
  );
  const apiPath = path.join(webRoot, "lib/api/supervision-phase4b.ts");
  const ctrlSource = fs.readFileSync(controllerPath, "utf8");
  const apiSource = fs.readFileSync(apiPath, "utf8");

  assert.ok(!apiSource.includes("localFilePath"), "Phase 4B API client must never expose localFilePath");
  const regex = /@(Get|Post|Put|Delete)Mapping\("([^"]+)"\)/g;
  const endpoints: string[] = [];
  let match: RegExpExecArray | null;
  while ((match = regex.exec(ctrlSource)) !== null) {
    endpoints.push(match[2]);
  }
  assert.equal(endpoints.length, 23, "Phase4bSupervisionController should expose 23 REST endpoints");
  for (const endpoint of endpoints) {
    const escaped = endpoint
      .replace(/[.*+?^${}()|[\]\\]/g, "\\$&")
      .replace(/\\\{[^}]+\\\}/g, "\\$\\{[^}]+\\}");
    assert.match(apiSource, new RegExp(escaped), `API client missing endpoint ${endpoint}`);
  }
});

test("ShowrunnerTriModeShell dynamically maps all registered groups and panels into 3 lanes", async () => {
  const { SUPERVISION_GROUPS, ALL_SUPERVISION_TABS, findGroupForTab } = await loadNavigation();
  const { TRI_MODE_LANES, buildTriModeLaneMap, classifyTabToTriModeLane } = await loadHelpers();

  assert.equal(TRI_MODE_LANES.length, 3);
  assert.equal(findGroupForTab("phase4b-executive-directives"), "phase4b-showrunner");
  assert.equal(findGroupForTab("phase4b-workbench-drift"), "phase4b-showrunner");
  assert.equal(findGroupForTab("phase4b-release-retention"), "phase4b-showrunner");

  const laneMap = buildTriModeLaneMap(SUPERVISION_GROUPS);
  const mappedKeys = [
    ...laneMap.cockpit,
    ...laneMap["screening-craft"],
    ...laneMap["season-flywheel"],
  ].map((entry) => entry.tab.key);

  assert.equal(mappedKeys.length, ALL_SUPERVISION_TABS.length);
  assert.equal(new Set(mappedKeys).size, ALL_SUPERVISION_TABS.length);
  assert.ok(laneMap.cockpit.some((e) => e.tab.key === "phase4b-executive-directives"));
  assert.ok(laneMap["screening-craft"].some((e) => e.tab.key === "phase4b-release-retention"));
  assert.ok(laneMap["season-flywheel"].some((e) => e.tab.key === "phase4b-workbench-drift"));

  // Future Phase 4A panels auto-map without modifying shell code
  assert.equal(classifyTabToTriModeLane("phase4a-subshot-editor", "phase4a-comic"), "screening-craft");
  assert.equal(classifyTabToTriModeLane("phase4a-comic-anim", "phase4a-comic"), "screening-craft");
});

test("supervision page mounts ShowrunnerTriModeShell and all 3 Phase 4B panels with next/image unoptimized", () => {
  const pageSource = fs.readFileSync(
    path.join(webRoot, "app/(dashboard)/projects/[id]/supervision/page.tsx"),
    "utf8",
  );
  for (const symbol of [
    "ShowrunnerTriModeShell",
    "AgentWorkbenchWorldDriftPanel",
    "ExecutiveDirectiveCockpitPanel",
    "ReleaseSafeZoneRetentionPanel",
  ]) {
    assert.ok(pageSource.includes(symbol), `supervision/page.tsx missing ${symbol}`);
  }
  assert.ok(!pageSource.includes("<img"), "supervision/page.tsx must not use raw <img>");

  const releasePanelSource = fs.readFileSync(
    path.join(
      webRoot,
      "app/(dashboard)/projects/[id]/supervision/_components/ReleaseSafeZoneRetentionPanel.tsx",
    ),
    "utf8",
  );
  assert.ok(releasePanelSource.includes("<Image"), "release panel must use next/image");
  assert.ok(releasePanelSource.includes("unoptimized"), "release panel dynamic images must set unoptimized");
  assert.ok(!releasePanelSource.includes("<img"), "release panel must not use raw <img>");
});

test("Phase 4B helpers format percentages, durations, preview URLs, and CSV tokens cleanly", async () => {
  const { formatPct, formatDurationDeltaMs, resolveManagedPreviewUrl, parseCsvList } = await loadHelpers();
  assert.equal(formatPct(0.4567), "45.7%");
  assert.equal(formatPct(null), "—");
  assert.equal(formatDurationDeltaMs(-1500), "-1.5s");
  assert.equal(formatDurationDeltaMs(2200), "+2.2s");
  assert.equal(resolveManagedPreviewUrl("abc-123"), "/api/media-content/abc-123");
  assert.equal(resolveManagedPreviewUrl("  "), null);
  assert.deepEqual(parseCsvList("玉佩，密信, 折扇\n长剑"), ["玉佩", "密信", "折扇", "长剑"]);
});
