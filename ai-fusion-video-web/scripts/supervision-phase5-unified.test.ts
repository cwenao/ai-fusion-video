import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import type * as Navigation from "../lib/supervision-navigation";
import type * as Lanes from "../lib/supervision-phase4b-helpers";
import type * as Helpers from "../lib/supervision-phase5b-helpers";

const root = resolve(import.meta.dirname, "../..");
const read = (path: string) => readFileSync(resolve(root, path), "utf8");
const backend = "ai-fusion-video/src/main/java/com/stonewu/fusion/service";
const route = "ai-fusion-video-web/app/(dashboard)/projects/[id]/supervision";
const nav = await import(new URL("../lib/supervision-navigation.ts", import.meta.url).href) as typeof Navigation;
const lanes = await import(new URL("../lib/supervision-phase4b-helpers.ts", import.meta.url).href) as typeof Lanes;
const helpers = await import(new URL("../lib/supervision-phase5b-helpers.ts", import.meta.url).href) as typeof Helpers;

test("三个主航道直达四个新面板，检查器保留所有 26 个工程入口", () => {
  const map = lanes.buildTriModeLaneMap(nav.SUPERVISION_GROUPS);
  assert.equal(new Set(nav.SUPERVISION_GROUPS.map((group) => group.key)).size, 9);
  assert.equal(nav.SUPERVISION_GROUPS.length, 9);
  assert.equal(nav.ALL_SUPERVISION_TABS.length, 26);
  const mapped = Object.values(map).flat().map(({ tab }) => tab.key);
  assert.equal(mapped.length, 26);
  assert.equal(new Set(mapped).size, 26);
  assert.deepEqual(new Set(mapped), new Set(nav.ALL_SUPERVISION_TABS));
  const page = read(`${route}/page.tsx`);
  for (const [lane, tab, component] of [
    ["inbox-directives", "phase5a-script-ir", "ScriptIrPhysicalGatePanel"],
    ["screening-craft", "phase5a-action-hitstop", "KinematicHitStopGatewayPanel"],
    ["screening-craft", "phase5b-attention-triage", "AttentionTriageCanvasRedlinePanel"],
    ["season-radar", "phase5b-studio-vault", "StudioIpVaultCanonHandoverPanel"],
  ] as const) {
    assert.ok(map[lane].some((entry) => entry.tab.key === tab));
    assert.ok(lanes.primaryTabs[lane].includes(tab));
    if (tab === "phase5b-attention-triage") {
      const tools = read(`${route}/_components/ShowrunnerTriModeShell.tsx`);
      assert.match(tools, /activeTab === "phase5b-attention-triage"[\s\S]*<AttentionTriageCanvasRedlinePanel[\s\S]*onDraft=/);
      continue;
    }
    assert.match(page, new RegExp(`<TabsContent value="${tab}">\\s*<${component}\\b`));
  }
  assert.match(read(`${route}/_components/ScriptIrPhysicalGatePanel.tsx`), /<ReviewAndGatewayForms\b/);
  assert.match(read(`${route}/_components/ShowrunnerTriModeShell.tsx`), /<SheetContent[\s\S]*SUPERVISION_GROUPS\.map/);
  assert.match(read(`${route}/_components/AttentionTriageCanvasRedlinePanel.tsx`), /<canvas\b/);
});

test("动作预设只接受包含动效目标的有序、唯一、精确镜头编号", () => {
  assert.deepEqual(helpers.actionTargets("9，7, 12", 7), [9, 7, 12]);
  for (const raw of ["1,2", "1,7,7", "1,2,3", "1,7,1.5", "7,8,9007199254740992"]) {
    assert.equal(helpers.actionTargets(raw, 7), null);
  }
});

test("技能文档逐项覆盖 137 个监督工具与 31 个事件，工具总数无重名", () => {
  const tools = [...read(`${backend}/mcp/McpProjectTool.java`).matchAll(/^    ([A-Z][A-Z0-9_]+)\(/gm)]
    .map((match) => "fusion_" + match[1].toLowerCase());
  assert.equal(tools.length, 213);
  assert.equal(new Set(tools).size, 213);
  const supervision = tools.slice(tools.indexOf("fusion_governance_state_get"));
  assert.equal(supervision.length, 137);
  const events = [...read(`${backend}/supervision/phase2b/Phase2bEventTypes.java`)
    .matchAll(/public static final String (\w+) = "\1";/g)].map((match) => match[1]);
  assert.equal(events.length, 31);
  assert.equal(new Set(events).size, 31);
  const skill = read(".agents/skills/fusion-multi-model-orchestration/SKILL.md");
  const tokens = new Set([...skill.matchAll(/`(\w+)`/g)].map((match) => match[1]));
  for (const name of [...supervision, ...events]) {
    assert.ok(tokens.has(name), `SKILL.md 遗漏 ${name}`);
  }
});
