import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import type { Motion } from "../lib/api/supervision-phase5a";

const helpers = await import(new URL("../lib/supervision-phase5a-helpers.ts", import.meta.url).href) as typeof import("../lib/supervision-phase5a-helpers");

test("asset declarations retain category boundaries and remove repeated names", () => {
  assert.deepEqual(helpers.declarations({ character: "霜， 霜", scene: "山门、桥", prop: "霜" }), [
    { type: "character", name: "霜" }, { type: "scene", name: "山门" },
    { type: "scene", name: "桥" }, { type: "prop", name: "霜" },
  ]);
});

test("review targets are typed and keep equal ids from separate tables", () => {
  assert.deepEqual(helpers.targetKeys("shot:1, ASSET:1，SHOT:1"), ["SHOT:1", "ASSET:1"]);
  for (const malformed of ["", "1", "SHOT:0", "SHOT:-3", "SHOT:1.2", "OTHER:1"]) {
    assert.throws(() => helpers.targetKeys(malformed));
  }
});

test("timing accepts physical boundaries without silently rounding or clamping", () => {
  const spec = { slowMoFactor: 0.45, fastStepFactor: 2.4, hitStopFreezeMs: 80, animeStepCadence: "TWOS" } as const;
  assert.ok(helpers.validTiming(spec));
  assert.ok(helpers.validTiming({ ...spec, slowMoFactor: 0.6, fastStepFactor: 1.8, hitStopFreezeMs: 160 }));
  for (const invalid of [NaN, Infinity, 0.44, 0.61]) {
    assert.ok(!helpers.validTiming({ ...spec, slowMoFactor: invalid }));
  }
  assert.ok(!helpers.validTiming({ ...spec, hitStopFreezeMs: 120.3 }));
});

test("a render chain has one or more impacts and does not repeat a shot", () => {
  const shot: Motion = {
    shotId: 1, phase: "WIND_UP", entryVectorDeg: 0, exitVectorDeg: 30,
    momentumLevel: 10, pose: "弓步", cutBridgeType: "NONE",
  };
  const dash: Motion = { ...shot, shotId: 2, phase: "DASH" };
  const impact: Motion = { ...shot, shotId: 3, phase: "CLASH" };
  assert.throws(() => helpers.validateChain([shot, shot, impact]));
  assert.throws(() => helpers.validateChain([shot, dash, { ...dash, shotId: 3 }]));
  assert.doesNotThrow(() => helpers.validateChain([shot, dash, impact]));
});

test("both panels can be found in the navigation and the page mounts their tabs", async () => {
  const nav = await import(new URL("../lib/supervision-navigation.ts", import.meta.url).href);
  const page = readFileSync(new URL("../app/(dashboard)/projects/[id]/supervision/page.tsx", import.meta.url), "utf8");
  for (const key of ["phase5a-script-ir", "phase5a-action-hitstop"]) {
    assert.equal(nav.findGroupForTab(key), "phase5a-script-action");
    assert.ok(page.includes(`<TabsContent value="${key}">`));
  }
});

test("client verbs and routes match the Phase 5A controller including detail reads", () => {
  const controller = readFileSync(new URL(
    "../../ai-fusion-video/src/main/java/com/stonewu/fusion/controller/supervision/phase5a/Phase5aSupervisionController.java",
    import.meta.url,
  ), "utf8");
  const client = readFileSync(new URL("../lib/api/supervision-phase5a.ts", import.meta.url), "utf8");
  const routes = Array.from(controller.matchAll(/@(Get|Post)Mapping\("([^"]+)"\)/g),
    ([, verb, path]) => verb.toLowerCase() + " " + path);
  const requests = Array.from(client.matchAll(/http\.(get|post)<[^>]+>\(`\$\{base\(projectId\)\}([^`]+)`/g),
    ([, verb, path]) => verb + " " + path.replace("$", ""));
  assert.equal(routes.length, 8);
  assert.deepEqual(requests.sort(), routes.sort());
});
