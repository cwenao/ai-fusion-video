import test from "node:test";
import assert from "node:assert/strict";
import type * as Helpers from "../lib/supervision-phase5b-helpers";
import type * as Lanes from "../lib/supervision-phase4b-helpers";
import type * as Nav from "../lib/supervision-navigation";

const helpers = await import(new URL("../lib/supervision-phase5b-helpers.ts", import.meta.url).href) as typeof Helpers;
const lanes = await import(new URL("../lib/supervision-phase4b-helpers.ts", import.meta.url).href) as typeof Lanes;
const nav = await import(new URL("../lib/supervision-navigation.ts", import.meta.url).href) as typeof Nav;

test("拖框支持反向和越界松手，归一化后能以四位小数保存", () => {
  assert.deepEqual(helpers.normalizedBox({ x: 0.75, y: 0.8 }, { x: 0.25, y: 0.1 }), [0.25, 0.1, 0.5, 0.7]);
  assert.deepEqual(helpers.normalizedBox({ x: 0.23, y: 0.1 }, { x: 1.1, y: -0.01 }), [0.23, 0, 0.77, 0.1]);
  assert.equal(helpers.normalizedBox({ x: 0.2, y: 0.1 }, { x: 0.200001, y: 0.4 }), null);
  assert.equal(helpers.normalizedBox({ x: NaN, y: 0.1 }, { x: 0.2, y: 0.4 }), null);
});

test("三条主航道覆盖全部面板，后合入的剧本门禁和武指节奏自动分流", () => {
  const map = lanes.buildTriModeLaneMap(nav.SUPERVISION_GROUPS);
  assert.deepEqual(Object.keys(map), ["inbox-directives", "screening-craft", "season-radar"]);
  const mapped = Object.values(map).flat().map((entry) => entry.tab.key);
  assert.equal(mapped.length, nav.ALL_SUPERVISION_TABS.length);
  assert.deepEqual(new Set(mapped), new Set(nav.ALL_SUPERVISION_TABS));
  assert.ok(map["screening-craft"].some(({ tab }) => tab.key === "phase5b-attention-triage"));
  assert.ok(map["season-radar"].some(({ tab }) => tab.key === "phase5b-studio-vault"));
  for (const key of ["phase5a-script-physics", "phase5a-incremental-review", "phase5a-channel-health"]) {
    assert.equal(lanes.classifyTabToTriModeLane(key, "phase5a"), "inbox-directives");
  }
  assert.equal(lanes.classifyTabToTriModeLane("phase5a-hit-stop", "phase5a"), "screening-craft");
});

test("续季正史绑定拒绝精度丢失、跨类型和重复覆盖", () => {
  assert.deepEqual(helpers.parseBindings("SHOT:1=SHOT:2\nASSET:1 = ASSET:3"), { "SHOT:1": "SHOT:2", "ASSET:1": "ASSET:3" });
  for (const value of ["SHOT:1=ASSET:2", "SHOT:1=SHOT:2\nSHOT:3=SHOT:2", "ASSET:0=ASSET:2"]) {
    assert.equal(helpers.parseBindings(value), null);
  }
  for (const value of ["-1", "1.5", "0", "1e2", "Infinity", "9007199254740992"]) {
    assert.equal(helpers.positiveId(value), null);
  }
});
