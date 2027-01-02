import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { renderToStaticMarkup as render } from "react-dom/server";
import { AxiosError, type InternalAxiosRequestConfig } from "axios";
import ProjectPage from "@/app/(dashboard)/projects/[id]/page";
import { ProjectContext } from "@/app/(dashboard)/projects/[id]/project-context";
import type { Project } from "@/lib/api/project";
import { http } from "@/lib/api/client";
import {
  cockpitApi,
  type Pulse,
  type Draft,
  type Compliance,
  type EpisodeAudit,
  type Cast,
  type Finding,
} from "@/lib/api/season-cockpit";
import type { DecisionView } from "@/lib/api/supervision";
import type { Triage } from "@/lib/api/supervision-phase5b";
import { ALL_SUPERVISION_TABS } from "@/lib/supervision-navigation";
import { LegacyMenu, legacyRoutes } from "@/components/dashboard/sidebar-nav";
import { PulseBar } from "@/app/(dashboard)/projects/[id]/_components/cockpit/pulse";
import { CastWall, Exceptions } from "@/app/(dashboard)/projects/[id]/_components/cockpit/exceptions";
import {
  BatchPanel,
  CompliancePanel,
  downgradeLocked,
  eligible,
} from "@/app/(dashboard)/projects/[id]/_components/cockpit/compliance";
import { targetedPreview } from "@/app/(dashboard)/projects/[id]/_components/cockpit/repair";
import { problem } from "@/app/(dashboard)/projects/[id]/_components/cockpit/shared";

const api = cockpitApi(41);
const base = "/api/supervision/projects/41/cockpit";
const episodes = Array.from({ length: 10 }, (_, i) => ({
  episodeId: 101 + i,
  episodeNumber: i + 1,
  title: "序章",
  batchId: 1,
  stages: [],
  phase: "REVIEW",
  completed: 1,
  total: 3,
  wallet: { episodeNumber: i + 1, spent: 6, allocated: 10, remaining: 4, settled: 4, accrued: 2 },
  modality: {
    cloudVideoShots: 3,
    bTier25dShots: 1,
    unverifiedShots: 1,
    cloudVideoRatio: 0.75,
    bTier25dRatio: 0.25,
    cloudVideoSeconds: 90,
    bTier25dSeconds: 30,
  },
}));
const target = { episodeId: 110, shotId: 95, version: 3 };
const finding: Finding = {
  ...target,
  severity: "HARD_RED",
  category: "HARD_RED_SUBTITLE_DEFECT",
  status: "OPEN",
  startMs: 101000,
  endMs: 102000,
  mediaId: null,
  previewId: 12,
};
const status: Compliance = {
  complianceTrack: "ENTERPRISE_COMPLIANCE",
  csoStatus: "VETO",
  autoEscalated: false,
  rulePackMissing: true,
  csoVetoActive: true,
  targetVersion: 0,
  dependencyDigest: "v0",
  reviewer: 23,
  contentDigest: "内容",
  requiredGates: ["SHOWRUNNER"],
  boundDecision: { decision: "VETO", targetVersion: 0, dependencyDigest: "v0" },
  escalation: null,
};
const noop = () => undefined;

test("十集脉冲区分双轨费用、熔断、未核验镜头和视频来源", () => {
  const pulse: Pulse = {
    episodes,
    modality: episodes[0].modality,
    compliance: status,
    hourlyBurn: { projectUnits: 51, projectLimit: 50, tripped: true, globalLimit: 500 },
    billing: {
      watermark: { SETTLED: 42, ACCRUED_PENDING_RECONCILE: 21 },
      allocated: 100,
      spent: 60,
      remaining: 40,
      wallets: episodes.map((e) => e.wallet),
      projectLimit: 120,
      unbucketedSpent: 3,
      conserved: true,
    },
  };
  const html = render(<PulseBar pulse={pulse} findings={[finding]} select={noop} />);
  for (const text of [
    "账单实扣 · SETTLED",
    "应计待对账 · ACCRUED_PENDING_RECONCILE",
    "小时消耗已熔断",
    "纯云视频占比 75.0%",
    "B 档 2.5D 占比 25.0%",
    "未核验 1 镜",
    "第 10 集",
    "已用 6 / 10 · 余 4",
    "红 1",
  ]) {
    assert.ok(html.includes(text), text);
  }
  assert.match(html, /SETTLED[^]*?>42<[^]*?ACCRUED_PENDING_RECONCILE[^]*?>21</);
});

test("跨集异常保留第十集 101 秒以后的红黄条目并可按集选择", () => {
  const findings: Finding[] = [
    finding,
    { ...finding, episodeId: 101, severity: "SOFT_YELLOW", category: "SOFT_YELLOW_AESTHETIC" },
  ];
  const props = { findings, episodes, repair: noop, select: noop, promote: noop };
  const all = render(<Exceptions {...props} episode="all" />);
  assert.match(all, /101 – 102 秒/);
  assert.match(all, /红 · 阻断/);
  assert.match(all, /黄 · 提醒/);
  const one = render(<Exceptions {...props} episode="110" />);
  assert.match(one, /字幕缺陷/);
  assert.doesNotMatch(one, /审美偏差/);
});

test("角色墙按分集显示漂移告警，画框只绑定所选镜头和版本", () => {
  const sample = {
    ...target,
    firstFrame: null,
    lastFrame: null,
    renderedMediaId: null,
    contactSheet: null,
    renderedFrame: null,
    consistencyScore: 60,
    warnings: ["HARD_RED_IDENTITY_OR_VOICE_MISMATCH"],
    previewId: 12,
  };
  const cast: Cast[] = [
    {
      name: "阿云",
      itemId: 4,
      assetId: 2,
      reference: null,
      front: null,
      side: null,
      back: null,
      samples: [sample],
    },
  ];
  const html = render(<CastWall episodes={episodes} cast={cast} repair={noop} />);
  assert.match(html, /第 10 集/);
  assert.match(html, /角色或声音不符/);
  assert.match(html, /返修镜头 #95/);
  const triage = {
    episodeId: 110,
    shots: [target],
    previews: [
      { shotId: 2, id: 5, humanDecision: "PENDING" },
      { shotId: 95, id: 12, humanDecision: "PENDING" },
    ],
  } as unknown as Triage;
  assert.equal(targetedPreview(triage, sample).red.id, 12);
  assert.throws(() => targetedPreview(triage, { ...sample, version: 4 }), /镜头已变化/);
  assert.throws(() => targetedPreview(triage, { ...sample, episodeId: 101 }), /镜头已变化/);
  assert.throws(() => targetedPreview({ ...triage, previews: [] }, sample), /没有可画框/);
});

test("历史否决已放行、自动升级或现行规则包均锁住降级，否决期间禁用冻结", () => {
  assert.equal(downgradeLocked({ ...status, csoVetoActive: false, csoStatus: "CLEAR" }), true);
  const plain = { ...status, csoVetoActive: false, csoStatus: "NOT_REQUIRED" as const, boundDecision: null };
  assert.equal(downgradeLocked(plain), false);
  assert.equal(downgradeLocked({ ...plain, autoEscalated: true }), true);
  assert.equal(downgradeLocked({ ...plain, rulePackMissing: false }), true);
  const html = render(<CompliancePanel api={api} data={status} refresh={noop} />);
  assert.match(html, /无法降级/);
  const batch = render(<BatchPanel api={api} rows={[]} data={status} refresh={noop} />);
  assert.match(batch, /普通签署无法覆盖/);
  assert.match(batch, /<input[^>]*disabled/);
});

function failure(config: InternalAxiosRequestConfig, status: number, code: string) {
  return new AxiosError("拒绝", undefined, config, undefined, {
    config,
    status,
    statusText: "",
    headers: {},
    data: { msg: "请重新核对", data: { errorCode: code } },
  });
}

test("真实客户端的画框三步、推广 409、签署版本、盲审释放和证据导出契约", async (t) => {
  const calls: { path: string; body: Record<string, unknown> }[] = [];
  const previous = http.defaults.adapter;
  t.after(() => {
    http.defaults.adapter = previous;
  });
  http.defaults.adapter = async (config) => {
    const path = config.url?.slice(base.length) ?? "";
    assert.ok(config.url?.startsWith(base + "/"));
    calls.push({ path, body: JSON.parse(config.data) });
    if (path === "/orca/evidence/v1") {
      throw failure(config, 503, "EVIDENCE_SIGNER_UNAVAILABLE");
    }
    if (path === "/rules/promote" && JSON.parse(config.data).blastRadiusDigest === "old") {
      throw failure(config, 409, "BLAST_RADIUS_CONFIRMATION_REQUIRED");
    }
    return { status: 200, headers: {}, statusText: "OK", config, data: { code: 0, data: true } };
  };
  await api.preview(110);
  await api.redline(110, 12, 101000, [0, 0, 1, 1], "IDENTITY_BLEED");
  await api.submit({ episodeId: 110, revision: "r3" } as Triage, 12);
  assert.deepEqual(calls.splice(0), [
    { path: "/repairs/preview", body: { episodeId: 110 } },
    {
      path: "/repairs/redline",
      body: {
        episodeId: 110,
        previewId: 12,
        frameTimeMs: 101000,
        box: [0, 0, 1, 1],
        defect: "IDENTITY_BLEED",
      },
    },
    {
      path: "/repairs/submit",
      body: {
        episodeId: 110,
        revision: "r3",
        decision: "AUTHORIZE_PAID_L15",
        humanAction: true,
        previewId: 12,
      },
    },
  ]);
  const draft: Draft = {
    sourceKind: "CANVAS_REDLINE",
    sourceId: 37,
    constraintText: "维持眼神方向",
    positiveExamples: ["向左"],
    negativeExamples: ["向右"],
    characterIds: [51],
    sceneIds: [],
    effectiveFromEpisode: 4,
    effectiveToEpisode: 10,
  };
  await api.dryRun(draft);
  assert.deepEqual(calls.splice(0), [{ path: "/rules/dry-run", body: draft }]);
  await assert.rejects(api.promote(draft, "old"), (e) => problem(e).startsWith("409"));
  assert.equal(calls.length, 1);
  await api.promote(draft, "new");
  assert.deepEqual(calls.pop(), {
    path: "/rules/promote",
    body: { draft, blastRadiusDigest: "new", confirmBlastRadius: true },
  });
  const pending = [1, 2].map(
    (id) =>
      ({
        id,
        status: "PENDING",
        version: id + 3,
        category: "FREEZE_DELIVERY",
        evidence: { targetVersion: id - 1, dependencyDigest: "digest" + id },
      }) as unknown as DecisionView,
  );
  assert.ok(pending.every((d) => eligible(d, true) && !eligible(d, false)));
  await api.batch(pending, true);
  assert.deepEqual(calls.pop(), {
    path: "/decisions",
    body: {
      action: "freezeDelivery",
      scopeIds: [
        { id: 1, expectedVersion: 4, targetVersion: 0, dependencyDigest: "digest1" },
        { id: 2, expectedVersion: 5, targetVersion: 1, dependencyDigest: "digest2" },
      ],
    },
  });
  await api.batch(
    pending.map((row) => ({ ...row, category: "MILESTONE" })),
    false,
  );
  assert.equal(calls.pop()?.body.action, "APPROVE_AND_LOCK");
  await api.rule("VETO", status);
  assert.deepEqual(calls.pop()?.body, { decision: "VETO", targetVersion: 0, dependencyDigest: "v0" });
  const ep = { episodeId: 110, review: { jobId: 13, digest: "immutable" } } as EpisodeAudit;
  for (const action of ["BLIND_START", "BLIND_ABORT", "BLIND_START", "BLIND_SIGN"] as const) {
    await api.event(ep, action);
    assert.deepEqual(calls.pop(), {
      path: "/episodes/110/events",
      body: { action, jobId: 13, digest: "immutable", playbackRate: 1 },
    });
  }
  const input = { callback: '{ "id": 5 }', ticket: { deliverySnapshotId: 9, snapshotDigest: "abc" } };
  await assert.rejects(api.exportEvidence(input), (e) => problem(e).includes("503 · 导出签署密钥"));
  assert.deepEqual(calls.pop(), { path: "/orca/evidence/v1", body: input });
});

test("保留原路由，默认折叠十个旧工作区和四种外部地址输入", () => {
  const root = "app/(dashboard)/projects/[id]";
  const legacy = [
    "overview",
    "scripts",
    "scripts/episodes/[episodeId]/edit",
    "storyboards",
    "assets",
    "canvases",
    "canvases/[canvasId]",
    "studio",
    "studio/production",
    "supervision",
  ];
  const all = readdirSync(root, { recursive: true, encoding: "utf8" })
    .filter((f) => f.endsWith("/page.tsx"))
    .map((f) => f.slice(0, -9));
  assert.deepEqual(all.sort(), [...legacy, "members", "settings"].sort());
  assert.equal(ALL_SUPERVISION_TABS.length, 26);
  const project = { id: 41, name: "季播" } as Project;
  const landing = render(
    <ProjectContext.Provider value={{ project, loading: false, refresh: async () => undefined }}>
      <ProjectPage />
    </ProjectContext.Provider>,
  );
  assert.match(landing, /总导演异常指挥舱/);
  assert.doesNotMatch(landing, /type="url"|<input|<textarea/);
  const html = render(
    <LegacyMenu projectId={41} pathname="/projects/41" navigate={noop} collapsed={false} />,
  );
  assert.match(html, /aria-expanded="false"/);
  assert.doesNotMatch(html, /type="url"|<input/);
  const hidden = legacy.filter((path) =>
    legacyRoutes.some(
      ({ href, label }) =>
        (href === "/" + path || ("/" + path).startsWith(href + "/")) && !html.includes(label),
    ),
  );
  assert.equal(hidden.length, 10);
  const forms = [
    [
      root + "/supervision/_components/AgentRuntimeEventBusPanel.tsx",
      /<Advanced[^]*?id="sub-url"[^]*?<\/Advanced>/,
    ],
    [
      "app/(dashboard)/supervision/fleet/[projectId]/external-approvals/page.tsx",
      /<Advanced[^]*?<ChannelForm[^]*?<\/Advanced>/,
    ],
    ["components/dashboard/image-input.tsx", /useState<"url" \| "upload">\("upload"\)[^]*?mode === "url" &&/],
    [
      "components/dashboard/generation/generation-reference-field.tsx",
      /\[showUrl, setShowUrl\] = useState\(false\)[^]*?showUrl \?/,
    ],
  ] as const;
  for (const [path, guard] of forms) {
    assert.match(readFileSync(path, "utf8"), guard);
  }
  assert.ok((hidden.length + forms.length) / (legacy.length + forms.length) >= 0.7);
});
