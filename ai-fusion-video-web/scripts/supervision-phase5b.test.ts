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
  assert.equal(lanes.classifyTabToTriModeLane("phase5a-script-ir", "phase5a-script-action"), "inbox-directives");
  assert.equal(lanes.classifyTabToTriModeLane("phase5a-action-hitstop", "phase5a-script-action"), "screening-craft");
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

test("续季候选按个人或团队空间隔离，即使两个空间的编号相同", () => {
  const target = { id: 8, ownerType: 2, ownerId: 1 };
  const candidate = { ...target, id: 9 };
  const personal = { ...candidate, ownerType: 1 };
  assert.equal(helpers.isPreviousSeasonCandidate(target, candidate), true);
  assert.equal(helpers.isPreviousSeasonCandidate(target, personal), false);
  assert.equal(helpers.isPreviousSeasonCandidate(personal, { ...target, ownerType: 1 }), true);
  assert.equal(helpers.isPreviousSeasonCandidate(target, { ...candidate, ownerId: 2 }), false);
  assert.equal(helpers.isPreviousSeasonCandidate(target, target), false);
});

test("分集锁稿禁止全部画框，场次或镜头锁稿仅禁止受保护的红灯镜头", () => {
  const protection = { episodeLocked: false, lockedShotIds: [3, 5] };
  assert.equal(helpers.redlineLocked(protection, 3), true);
  assert.equal(helpers.redlineLocked(protection, 4), false);
  assert.equal(helpers.redlineLocked({ ...protection, episodeLocked: true }, 4), true);
});
