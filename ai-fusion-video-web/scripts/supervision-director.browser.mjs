import test from "node:test";
import assert from "node:assert/strict";
import { mkdirSync, readFileSync, unlinkSync } from "node:fs";
import { createHash, randomUUID } from "node:crypto";
import { execFileSync } from "node:child_process";
import { chromium } from "playwright-core";

// 仅连接本地 Next，浏览器内拦截全部 API；媒体由本机 FFmpeg 生成，测试真实解码与时间轴。
const origin = "http://127.0.0.1:" + Number(process.argv[2] ?? 41638);
const folder = new URL("../../.local/verification/20261229-wave73b/", import.meta.url);
mkdirSync(folder, { recursive: true });
const source = new URL(randomUUID() + ".webm", folder);
execFileSync("ffmpeg", ["-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=s=240x136:r=12:d=3",
  "-f", "lavfi", "-i", "sine=duration=3", "-c:v", "libvpx", "-c:a", "libopus", "-f", "webm", source.pathname]);
const clip = readFileSync(source);
unlinkSync(source);
const media = [randomUUID(), randomUUID()];
const catalog = JSON.parse(readFileSync(new URL("../lib/editor/catalog.json", import.meta.url), "utf8"));
const wav = execFileSync("ffmpeg", ["-loglevel", "error", "-f", "lavfi", "-i", "sine=duration=2:sample_rate=48000",
  "-f", "wav", "pipe:1"]);
const sound = { mediaId: randomUUID(), mediaVersion: 1, sha256: createHash("sha256").update(wav).digest("hex") };
const scene = { episode: { id: "6", version: 1 }, scene: { id: "7", version: 1 }, actions: ["开场"],
  shots: [{ shot: { id: "1", version: 4 }, startMs: 0, endMs: 3000 }] };
const deskData = { stages: {}, scene, plans: [], selections: [], timelines: [], exports: [],
  sequence: { total: 1, missing: 1, clips: [], adjustable: [], shots: {} },
  takes: [{ takeId: "take-one", revision: 1, state: "READY", source: { mediaId: media[0] }, sourceFrames: 36,
    maps: [], index: { cutFrames: [], peaks20ms: [], audioSampleRates: [48000], averageFrameRate: 12, timeBase: "1/12",
      pts: Array.from({ length: 36 }, (_, i) => String(i)), videoStartMs: 0 } }] };

const button = (page, name) => page.getByRole("button", { name, exact: true });
const members = [1, 2].map(targetId => ({ targetId, targetKind: "shot", targetVersion: 4,
  dependencyDigest: "proof-" + targetId, shotNumber: "S-" + targetId, lockState: "DRAFT", lockVersion: 0 }));
const groups = members.map(m => ({ groupKey: "group-" + m.targetId, shots: [m] }));
const candidates = ["A", "B"].map((branchLabel, i) => ({
  candidateId: i + 40, audioUrl: "/api/media-content/" + media[1 - i], branchLabel, videoUrl: "/api/media-content/" + media[i], durationMs: 3000,
  model: "FFmpeg", dialect: "LOCAL_FILTER", evidenceGrade: i ? "HEURISTIC_DEGRADED" : "REAL_VLM_AUDIO",
  qualityScore: i ? null : 95, actualUnits: 2, quoteUpperBound: 3, hasAudio: true, width: 240, height: 136, promptDiff: branchLabel,
}));

async function setup(t, query, narrow = false, manage = true, admin = false) {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH ?? "/usr/bin/chromium" });
  t.after(() => browser.close());
  const context = await browser.newContext({ viewport: narrow ? { width: 390, height: 844 } : { width: 1366, height: 900 } });
  await context.addCookies([{ name: "auth-token", value: "fixture", url: origin }]);
  const page = await context.newPage();
  page.setDefaultTimeout(35000);
  const state = { calls: [], streams: [], decisions: [], sign: [], compiled: 0, reads: 0, rule: null, mode: "READY", errors: [] };
  page.on("pageerror", err => state.errors.push(err.message));
  await page.addInitScript(isAdmin => {
    localStorage.setItem("auth-storage", JSON.stringify({ version: 0,
      state: { user: { id: 1, username: "desk", roles: isAdmin ? ["admin"] : [] }, token: "fixture", refreshToken: "fixture" } }));
  }, admin);
  const configuration = { targetUrl: null, enabled: false, secretConfigured: false, bindings: [] };
  const order = { id: 3, submissionKey: "job-1", targetKey: "dialogue:5", status: "FROZEN_UNKNOWN_CHARGE",
    modality: "AUDIO", quoteUpperBound: 3, actualUnits: null };
  await context.route("**/api/**", async route => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    state.calls.push(path);
    const payload = request.postData() ? request.postDataJSON() : null;
    let data = [];
    if (path.endsWith("/events/stream")) {
      state.streams.push(url.searchParams.get("afterCursor"));
      return route.fulfill({ contentType: "text/event-stream", body: state.streams.length === 1
        ? 'event:SNAPSHOT_REBUILD_REQUIRED\nid:22\ndata:{"rebuiltCursorId":22}\n\n'
        : 'id:22\ndata:{}\n\n' });
    }
    if (path.includes("/api/production/v1/")) {
      if (path.endsWith("/editor-installation")) {
        data = { mode: "ENABLED", canEdit: true, canManage: true, epoch: 1 };
      } else if (path.endsWith("/editors")) {
        data = { editors: catalog };
      } else if (path.endsWith("/production/scenes/7")) {
        data = deskData;
      } else if (path.endsWith("/production/media")) {
        data = { items: [{ name: "对白", source: sound, kind: "AUDIO", durationMs: 2000, bytes: wav.length }] };
      } else if (path.endsWith("/take-one/tracks")) {
        data = { items: [{ id: "ocr", sequence: 1, result: { cues: [{ start: 6, end: 10, text: "错字" }] } }] };
      } else {
        data = { models: [], items: [] };
      }
      return route.fulfill({ json: data });
    }
    if (path.endsWith("/episode/6/scenes")) {
      data = [{ id: 7, version: 1, sceneHeading: "山门" }];
    } else if (path.endsWith("/members")) {
      data = { list: [], total: 0 };
    } else if (path.endsWith("/access")) {
      data = { resourceId: sound.mediaId, download: true, url: "data:audio/wav;base64," + wav.toString("base64") };
    } else if (path.endsWith("/fleet/overview")) {
      const budget = { maxUnits: 100, consumedUnits: 50, stopped: false };
      const risk = { tier: 2, costImpact: 10, affectedCount: 2, slackSeconds: 90 };
      data = { projects: [{ projectId: 7, name: "山门", budget, slackSeconds: 90 }], globalBudget: admin ? budget : null,
        groups: [{ risk, count: 2, causeGroupKey: "REWORK_LIMIT:same", items: members.map(m => ({
          decision: { ...m, title: "同因故障" }, projectId: 7, projectName: "山门",
          deepLink: "/projects/7/supervision?task=decide&decisionId=" + m.targetId })) }] };
    } else if (path.endsWith("/external-approvals/channel")) {
      if (payload) {
        configuration.targetUrl = payload.targetUrl;
        configuration.enabled = payload.enabled;
        configuration.secretConfigured = !!payload.secretKey;
      }
      data = configuration;
    } else if (path.endsWith("/external-approvals/bindings")) {
      configuration.bindings = [payload];
      data = true;
    } else if (path.endsWith("/channel/test")) {
      data = true;
    } else if (path.endsWith("/phase2b/charges")) {
      if (state.supplement) {
        Object.assign(order, { status: "SETTLED", reviewedBy: null, terminalState: "CHARGED",
          actualUnits: 4, externalBillingId: "check-1", evidence: "订单级凭据", auditNote: "订单级备注" });
      }
      state.filter = url.searchParams;
      data = order.status === "SETTLED" && !state.supplement ? [] : [order];
    } else if (path.endsWith("/budget")) {
      data = { consumedUnits: order.actualUnits ?? 3, maxComputeUnits: 4 };
    } else if (path.endsWith("/charges/job-1/review")) {
      data = { order, price: { sampleCount: 2, effectiveUnitPrice: 4 },
        audits: order.actualUnits ? [{ id: 5, actorId: 1, createdAt: "2026-12-29", evidence: "独立凭据", note: "第一条" },
          { id: 4, actorId: 2, createdAt: "2026-12-28", evidence: "旧凭据", note: "第二条" }] : [] };
    } else if (path.endsWith("/charges/job-1/verify")) {
      data = { externalBillingId: "check-1", actualUnits: 5, terminalState: "CHARGED" };
    } else if (path.endsWith("/charges/job-1/reconcile")) {
      state.supplement = false;
      state.receipt = payload;
      Object.assign(order, payload.bill, { status: "SETTLED", reviewedBy: 1, evidence: payload.evidence, auditNote: payload.note });
      data = order;
    } else if (path.endsWith("/project/7")) {
      data = { id: 7, name: "山门", ownerId: 1, type: 1 };
    } else if (path.endsWith("/director/bootstrap")) {
      state.reads++;
      const progress = { runId: 7, runEpoch: 2, status: "RUNNING", budget: { spentActualUnits: 5, reservedUnits: 8, frozenCount: 1 },
        latestEventCursor: "22", latestStartAt: {}, deadlineBreach: true };
      const cards = [{ causeGroupKey: "REWORK_LIMIT:same", items: members.map(m => ({
        ...m, title: "同因故障", summary: "前后帧色温漂移", evidenceGrade: "DEGRADED",
        evidence: { faultCode: "LOW" }, decisionId: m.targetId, decisionVersion: 3, orcaStatus: "DELIVERED",
      })).filter(m => !state.decisions.includes(m.decisionId)) },
      { causeGroupKey: "TOURNAMENT_SELECTION:12", items: [{ ...members[0], sessionId: 12, title: "对播",
        decisionId: state.mode === "READY" ? 11 : null, decisionVersion: state.mode === "READY" ? 0 : null }] }]
        .filter(c => c.items.length);
      const review = { sessionIds: [12], groups: state.sign.length ? [groups[1]] : groups, overrides: [] };
      const overview = { episodes: [{ id: 6, number: 1, title: "入山" }], canEdit: true, canManage: manage,
        redlineProtection: { episodeLocked: false, lockedShotIds: [1], targetsByShot: { 1: [members[0]] } },
        triage: { episodeId: 6, revision: "r4", shots: [{ shotId: 1, mediaId: media[0], durationMs: 3000, reasons: [], color: "RED" }],
          previews: [{ id: 10, shotId: 1, previewMediaId: media[1], humanDecision: "PENDING", zeroCostStrategy: "L1_TAIL_TRIM",
            defectWindowStartMs: 1000, defectWindowEndMs: 2600, linkedAnnotationId: state.compiled ? 72 : null }] } };
      data = { progress, overview, episode: 6, cards, review, rules: state.rule ? [state.rule] : [] };
    } else if (path.endsWith("/overrides/preview")) {
      state.preview = payload;
      data = { previewDigest: "preview-1", dependencyDigest: "proof-1", incrementalUnits: 5,
        affectedShots: [{ shotId: 1, units: 5 }], invalidatedSignatures: ["镜头锁稿签名"] };
    } else if (path.endsWith("/overrides/confirm")) {
      assert.equal(manage, true);
      assert.equal(payload.previewDigest, "preview-1");
      assert.deepEqual(payload.target, state.preview);
      data = { overrideGrantId: "grant-browser-fixture" };
    } else if (path.endsWith("/history")) {
      data = [{ id: 1, attempt: 1, timecodeStartMs: 10, timecodeEndMs: 100, faultCode: "LOW", strategy: ["RECOLOR"], status: "LIMIT_REACHED",
        comparison: { checks: { previous: "PASS", next: "FAIL" } }, costUnits: 0, cumulativeUnits: 0 }];
    } else if (path.endsWith("/signoff/groups")) {
      state.sign.push(payload);
      data = [{ ...groups[0], status: "SIGNED", conflicts: [] }, { ...groups[1], status: "REOPENED",
        conflicts: [{ expected: members[1], current: { ...members[1], dependencyDigest: "updated", targetVersion: 5 } }] }];
    } else if (path.endsWith("/display")) {
      data = { localUrl: "data:video/webm;base64," + clip.toString("base64"), expiresAt: new Date(Date.now() + 120000).toISOString() };
    } else if (path.endsWith("/lineage/impact")) {
      assert.equal(payload.runEpoch, 2);
      data = { source: payload, scopeDigest: "scope", representativeRequired: true,
        estimatedIncrementalMinUnits: 3, estimatedIncrementalMaxUnits: 10, spentActualUnits: 5,
        affectedShots: [{ ...members[0], shotId: 1, minUnits: 3, maxUnits: 10 }], latestStartAt: {}, deadlineBreach: true };
    } else if (path.endsWith("/tournaments/representative")) {
      assert.deepEqual(payload.variants, ["WARM", "COOL"]);
      assert.equal(payload.dependencyDigest, "proof-1");
      data = { sessionId: 12, representativeShotId: 1, decisionId: 11, targetVersion: 4,
        dependencyDigest: "proof-1", scopeDigest: "scope", status: state.mode, candidates };
    } else if (path.endsWith("/screening/workspace")) {
      data = { recentNotes: [{ id: 72, directorComment: "保持暖光" }] };
    } else if (path.endsWith("/compare")) {
      data = { sessionId: 12, representativeShotId: 1, decisionId: 11, targetVersion: 4, dependencyDigest: "proof-1",
        scopeDigest: "scope", status: state.mode, candidates, winnerCandidateId: state.mode !== "READY" ? 41 : null };
    } else if (path.endsWith("/decisions") && payload) {
      state.requested = payload;
      data = { id: 9, version: 0, evidence: { targetVersion: 4 } };
    } else if (path.endsWith("/decide")) {
      if (payload.action === "GRANT_OVERRIDE") {
        assert.equal(payload.allowedAction, "CANVAS_REDLINE");
        assert.equal(manage, true);
        data = { overrideGrantId: "grant-browser-fixture" };
      } else if (payload.action === "SELECT_WINNER") {
        assert.equal(payload.winnerCandidateId, 41);
        state.mode = "SELECTED";
      } else {
        assert.equal(payload.expectedVersion, 3);
        state.decisions.push(Number(path.split("/").at(-2)));
      }
    } else if (path.endsWith("/approve-representative")) {
      assert.equal(payload.scopeDigest, "scope");
      state.mode = "APPROVED";
      data = { affectedShots: [], latestStartAt: {}, scopeDigest: "scope", source: {} };
    } else if (path.endsWith("/to-prescription")) {
      assert.equal(request.headers()["x-fusion-override-grant-id"], "grant-browser-fixture");
      assert.equal(request.postData().includes("ovr-"), false);
      state.compiled++;
    } else if (path.endsWith("/critique-rules") && !payload) {
      data = state.rule ? [state.rule] : [];
    } else if (path.includes("/critique-rules")) {
      if (path.endsWith("/activate")) {
        assert.equal(payload.replayDigest, "replay-7");
        state.rule = { ...state.rule, status: "ACTIVE", version: 1 };
      } else if (path.endsWith("/revoke")) {
        assert.equal(payload.version, 1);
        state.rule = { ...state.rule, status: "REVOKED", version: 2 };
      } else {
        assert.equal(payload.sourceId, 72);
        state.rule = { ...payload, id: 4, status: "DRAFT_REPLAYED", version: 0 };
      }
      data = { rule: state.rule, replayDigest: "replay-7",
        potentialFalseImpactShots: [{ ...members[0], shotId: 1, lockState: "LOCKED", reason: "色温相近" }] };
    }
    if (!path.endsWith("/to-prescription")) {
      assert.equal(request.headers()["x-fusion-override-grant-id"], undefined);
    }
    return route.fulfill({ json: { code: 0, data } });
  });
  await page.goto(origin + "/projects/7/supervision" + query, { waitUntil: "domcontentloaded" });
  await page.getByRole("heading", { name: "总导演台" }).waitFor();
  return { page, state };
}

test("默认待办、同因整组决策、游标断流补拉和明暗键盘焦点", async t => {
  const { page, state } = await setup(t, "");
  await button(page, "整组批准并锁稿").waitFor();
  assert.equal(await page.getByText("同因故障 · 2 项").count(), 1);
  await page.getByText(/同因明细/).first().click();
  await page.getByText("前后帧色温漂移").first().waitFor();
  await button(page, "自愈回放").first().click();
  await page.getByText(/已达尝试上限/).waitFor();
  await page.keyboard.press("Escape");
  await button(page, "整组批准并锁稿").click();
  await button(page, "整组批准并锁稿").waitFor({ state: "hidden" });
  assert.deepEqual(state.decisions.sort(), [1, 2]);
  await button(page, "看进度").click();
  await page.getByText(/游标 22 \/ 22/).waitFor();
  await page.waitForFunction(() => document.body.innerText.includes("2 秒后重连"));
  assert.deepEqual(state.streams.slice(0, 2), ["0", "22"]);
  assert.equal(state.calls.filter(path => path.endsWith("/director/bootstrap")).length, state.reads);
  assert.ok(state.reads >= 2);
  await page.reload();
  await page.waitForFunction(() => document.body.innerText.includes("游标 22 / 22"));
  assert.equal(state.streams.at(-1), "22");
  for (const dark of [false, true]) {
    await page.evaluate(value => document.documentElement.classList.toggle("dark", value), dark);
    await button(page, "看进度").focus();
    await page.keyboard.press("Tab");
    assert.ok(await page.evaluate(() => {
      const e = document.activeElement;
      const style = getComputedStyle(e);
      return e.matches(":focus-visible") && style.boxShadow !== "none" && style.color !== style.backgroundColor;
    }));
  }
  const count = state.calls.length;
  await button(page, "工具与诊断").click();
  await button(page, "模型策略与盲标校准").waitFor();
  assert.equal(state.calls.slice(count).some(path => /governance|leases|funnel|prechecks/.test(path)), false);
  assert.equal(state.calls.some(path => /director\/(progress|decisions|review)/.test(path)), false);
  assert.deepEqual(state.errors, []);
});

test("局部漂移只重开冲突组，保留其他签收", async t => {
  const { page, state } = await setup(t, "?task=review&group=group-1");
  await page.getByText(/当前目标 · .*group-1/).waitFor();
  await page.getByText(/依赖组 group-2/).click();
  for (const checkbox of await page.getByRole("checkbox").all()) {
    await checkbox.check();
  }
  await button(page, "签收并锁定 2 组").click();
  await page.getByText("已签收 · S-1").waitFor();
  await page.getByText(/v5 · updated/).waitFor();
  assert.equal(state.sign[0].groups.length, 2);
  assert.equal(await page.getByText(/冲突重开/).count(), 1);
  assert.deepEqual(state.errors, []);
});

test("深链定位试制，实际双路播放、跳转、独听、胜出及放量", async t => {
  const { page, state } = await setup(t, "?task=review&sessionId=12&targetKind=shot&targetId=1&targetVersion=4");
  await button(page, "同步播放").click();
  await page.waitForFunction(() => Array.from(document.querySelectorAll("video[aria-label]"))
    .every(video => video.currentTime > .15 && !video.paused));
  await button(page, "同步暂停").click();
  await page.getByLabel("主时间码").press("ArrowRight");
  await button(page, "独听 A").click();
  await button(page, "独听 B").click();
  const players = await page.locator("video[aria-label]").evaluateAll(list => list.map(v => [v.currentTime, v.muted, v.paused]));
  assert.equal(players.length, 2);
  assert.ok(Math.abs(players[0][0] - players[1][0]) < .08);
  assert.deepEqual(players.map(p => p.slice(1)), [[true, true], [true, true]]);
  const tracks = await page.locator("audio[aria-label]").evaluateAll(list => list.map(a => [a.currentTime, a.muted]));
  assert.deepEqual(tracks.map(track => track[1]), [true, false]);
  assert.ok(Math.abs(tracks[1][0] - players[0][0]) < .08);
  await button(page, "选定 B").click();
  await button(page, "确认代表镜并解锁整批重拍").click();
  await page.getByText(/代表镜已确认/).waitFor();
  assert.equal(state.mode, "APPROVED");
  assert.deepEqual(state.errors, []);
});

test("窄屏锁稿画框只发一次令牌，历史误伤确认前无效，确认后能撤销", async t => {
  const { page, state } = await setup(t, "?task=review", true);
  await button(page, "试算破锁影响").click();
  await page.getByText(/镜头锁稿签名/).waitFor();
  await button(page, "确认单次破锁").click();
  await button(page, "暂停画框").click();
  const canvas = page.locator("canvas[aria-label]");
  await canvas.scrollIntoViewIfNeeded();
  const box = await canvas.boundingBox();
  await page.mouse.move(box.x + 15, box.y + 15);
  await page.mouse.down();
  await page.mouse.move(box.x + 110, box.y + 65);
  await page.mouse.up();
  await button(page, "生成处方").click();
  await button(page, "草拟为规则").click();
  assert.equal(state.compiled, 1);
  assert.equal(await page.getByRole("timer").count(), 0);
  assert.equal(await page.evaluate(() => (JSON.stringify(localStorage) + JSON.stringify(sessionStorage)
    + document.body.innerText).includes("grant-browser-fixture")), false);
  await button(page, "保存草稿并回放历史镜").click();
  await page.waitForFunction(() => document.querySelector("input[name=constraintText]").matches(":invalid"));
  for (const [name, value] of Object.entries({ constraintText: "保持暖光", positive: "晚霞", negative: "冷光", from: "1", to: "3" })) {
    const input = page.locator(`input[name=${name}]`);
    await input.fill(value);
    assert.ok(await input.evaluate(e => e.getBoundingClientRect().right < window.innerWidth - 3));
  }
  await button(page, "保存草稿并回放历史镜").click();
  await page.getByText(/LOCKED · 色温相近/).waitFor();
  assert.equal(state.rule.status, "DRAFT_REPLAYED");
  await button(page, "确认加版生效（仅约束后续）").click();
  await button(page, "一键撤销").click();
  await button(page, "一键撤销").waitFor({ state: "hidden" });
  assert.equal(state.rule.status, "REVOKED");
  assert.deepEqual(state.errors, []);
});

test("大范围改向展示交期风险与费用上界，按当前代次试制无声片可用的冷暖调", async t => {
  const { page, state } = await setup(t, "?task=review");
  await button(page, "预估影响").click();
  await page.getByText(/请先选择代表镜/).waitFor();
  await page.getByText(/预计逾期/).waitFor();
  await page.getByText(/3–10 单元/).waitFor();
  await button(page, "本地预演").click();
  await button(page, "同步播放").waitFor();
  assert.deepEqual(state.errors, []);
});

test("编辑者只能申请本人无权签发，版本过期的试制深链拒绝选优", async t => {
  const { page, state } = await setup(t, "?task=review&sessionId=12&targetKind=shot&targetId=1&targetVersion=3", false, false);
  await page.getByText(/链接与试制版本不一致/).waitFor();
  assert.equal(await button(page, "选定 A").count(), 0);
  await button(page, "申请单次覆写令").click();
  await page.getByText(/请由管理员或总导演签发并提交/).waitFor();
  assert.equal(state.requested.evidence.revision, 4);
  assert.equal(state.requested.category, "LOCKED_OVERRIDE");
  assert.equal(await button(page, "确认单次破锁").count(), 0);
  assert.equal(state.compiled, 0);
});

test("看片批注填入草稿，桌面与窄屏首末及中间字段保持完整键盘焦点", async t => {
  const { page, state } = await setup(t, "?task=review");
  await button(page, "读取看片批注").click();
  await button(page, "草拟为规则").click();
  assert.equal(await page.locator("input[name=constraintText]").inputValue(), "保持暖光");
  for (const width of [1366, 390]) {
    await page.setViewportSize({ width, height: 844 });
    for (const dark of [false, true]) {
      await page.evaluate(theme => document.documentElement.classList.toggle("dark", theme), dark);
      for (const name of ["constraintText", "negative", "to"]) {
        const control = page.locator(`input[name=${name}]`);
        await control.evaluate(e => e.scrollIntoView({ block: "center" }));
        await control.focus();
        await control.press("Tab");
        await page.keyboard.press("Shift+Tab");
        assert.ok(await control.evaluate(e => {
          const rect = e.getBoundingClientRect();
          const style = getComputedStyle(e);
          return e.matches(":focus-visible") && style.boxShadow !== "none"
            && rect.left >= 4 && rect.top >= 4 && rect.right <= innerWidth - 4 && rect.bottom <= innerHeight - 4;
        }));
      }
    }
  }
  assert.deepEqual(state.errors, []);
});

test("扣费核销只向系统管理员开放，重查后核对账单并刷新超额提示", async t => {
  const manager = await setup(t, "?task=decide");
  await manager.page.getByText("扣费核销仅限", { exact: false }).waitFor();
  assert.equal(manager.state.filter, undefined);
  assert.equal(await button(manager.page, "实扣核销").count(), 0);
  const { page, state } = await setup(t, "?task=decide", false, true, true);
  assert.equal(state.filter, undefined);
  await button(page, "打开核销台").click();
  const desk = page.getByRole("region", { name: "扣费核销" });
  await page.getByText("内部双签不替代法定广告审查").waitFor();
  await desk.getByLabel("目标标识").fill("dialogue:5");
  await button(desk, "查询").click();
  await button(desk, "详情").click();
  assert.equal(state.filter.get("targetKey"), "dialogue:5");
  assert.equal(state.filter.get("status"), "FROZEN_UNKNOWN_CHARGE");
  await button(desk, "重查账单").click();
  await desk.getByText("已查到账单，请核对后提交").waitFor();
  assert.equal(await desk.getByLabel("外部账单号").inputValue(), "check-1");
  await desk.getByLabel("账单凭据").fill("发票");
  await desk.getByLabel("核销备注").fill("已对账");
  await desk.getByLabel("实扣单元").fill("0");
  await button(desk, "实扣核销").click();
  await desk.getByText("实扣单元须为正整数").waitFor();
  assert.equal(state.receipt, undefined);
  for (const width of [1366, 390]) {
    await page.setViewportSize({ width, height: 844 });
    for (const dark of [false, true]) {
      await page.evaluate(theme => document.documentElement.classList.toggle("dark", theme), dark);
      for (const label of ["目标标识", "外部账单号", "实扣单元", "核销备注"]) {
        const field = desk.getByLabel(label);
        await field.evaluate(e => e.scrollIntoView({ block: "center" }));
        await field.focus();
        await field.press("Tab");
        await page.keyboard.press("Shift+Tab");
        assert.ok(await field.evaluate(e => {
          const rect = e.getBoundingClientRect();
          return e.matches(":focus-visible") && getComputedStyle(e).boxShadow !== "none"
            && rect.left >= 4 && rect.top >= 4 && rect.right <= innerWidth - 4 && rect.bottom <= innerHeight - 4;
        }), label);
      }
    }
  }
  await desk.getByLabel("实扣单元").fill("5");
  await button(desk, "实扣核销").click();
  await desk.getByText(/已暂停新订单/).waitFor();
  await desk.getByText(/管理员 #1/).waitFor();
  assert.deepEqual(state.receipt.bill, { actualUnits: 5, externalBillingId: "check-1", terminalState: "CHARGED" });
  assert.deepEqual(state.errors, []);
});

test("组合台同因逐镜定位、项目审批配置、测试和成员入口重定向", async t => {
  const { page, state } = await setup(t, "", false, true, true);
  await page.goto(origin + "/supervision/fleet");
  await page.getByText(/证据降级 · 同因故障/).click();
  await page.getByLabel(/上限点数/).fill("80");
  await button(page, "保存上限").click();
  await button(page, "保存上限").waitFor();
  assert.ok(state.calls.includes("/api/supervision/fleet/budget"));
  assert.equal(await page.getByText(/进入总导演台/).count(), 2);
  await page.getByText(/shot #1 · 进入总导演台/).click();
  await page.locator("article[data-selected=true]").waitFor();
  await page.goto(origin + "/supervision/fleet");
  await button(page, "审批渠道").click();
  for (const width of [390, 1366]) {
    await page.setViewportSize({ width, height: 820 });
    for (const dark of [true, false]) {
      await page.evaluate(value => document.documentElement.classList.toggle("dark", value), dark);
      for (const label of ["通知地址", /签名密钥/, "外部身份", "审批人编号"]) {
        const field = page.getByLabel(label);
        await field.evaluate(element => element.scrollIntoView({ block: "center" }));
        await field.focus();
        assert.ok(await field.evaluate(element => {
          const rect = element.getBoundingClientRect();
          return rect.left >= 4 && rect.right <= innerWidth - 4 && rect.top >= 4 && rect.bottom <= innerHeight - 4
            && element.matches(":focus") && getComputedStyle(element).borderRadius !== "0px" && !element.checkValidity();
        }), String(label));
      }
    }
  }
  await page.getByLabel("通知地址").fill("https://example.org/approval");
  await page.getByLabel(/签名密钥/).fill(randomUUID());
  await button(page, "保存渠道").click();
  await page.getByText(/签名密钥 · 已配置/).waitFor();
  assert.equal(await page.getByLabel(/签名密钥/).inputValue(), "");
  await button(page, "测试连接").click();
  await page.getByText("连接成功").waitFor();
  await page.getByLabel("外部身份").fill("approver");
  await page.getByLabel("审批人编号").fill("2");
  await button(page, "绑定审批人").click();
  await page.getByText(/approver · 项目管理/).waitFor();
  await button(page, "停用").click();
  await button(page, "启用").waitFor();
  await page.goto(origin + "/projects/7/members");
  await page.waitForURL(/projects\/7\/settings/);
  assert.deepEqual(state.errors, []);
});

test("补签沿用已入账金额，各行只展示对应审计快照", async t => {
  const { page, state } = await setup(t, "?task=decide", false, true, true);
  state.supplement = true;
  assert.equal(state.filter, undefined);
  await button(page, "打开核销台").click();
  const desk = page.getByRole("region", { name: "扣费核销" });
  await button(desk, "查询").click();
  await button(desk, "详情").click();
  await desk.getByText(/独立凭据 · 第一条/).waitFor();
  await desk.getByText(/旧凭据 · 第二条/).waitFor();
  assert.equal(await desk.getByText(/订单级凭据/).count(), 0);
  assert.ok(await desk.getByLabel("实扣单元").isDisabled());
  await desk.getByLabel("账单凭据").fill("补签凭据");
  await desk.getByLabel("核销备注").fill("复核通过");
  await button(desk, "补签审计").click();
  await button(desk, "补签审计").waitFor({ state: "hidden" });
  assert.equal(state.receipt.bill.actualUnits, 4);
});

test("验成片原位调音、定位字幕和旧制作页", async t => {
  const { page, state } = await setup(t, "?task=review");
  await button(page, "64 轨混音").click();
  await button(page, "添加音轨").click();
  await page.getByText("独立音轨 · 1 / 64").waitFor();
  await page.getByLabel("音轨 1 选择音频").click();
  await page.getByRole("option", { name: "对白" }).click();
  await page.getByLabel("音轨 1 源出点").fill("48000");
  await button(page, "试听独立音轨").press("Enter");
  await page.getByLabel("独立音轨混音波形").waitFor();
  await page.keyboard.press("Escape");
  await button(page, "字幕 OCR 校对").click();
  await page.getByText(/第 1 次识别/).click();
  await page.getByText("校对 1 句字幕").click();
  await button(page, "查看原片帧 6").click();
  await page.getByLabel("第 1 句").fill("正确字幕");
  assert.ok(await button(page, "下载 SRT").isEnabled());
  await page.keyboard.press("Escape");
  await page.goto(origin + "/projects/7/studio/production?scene=7&version=1");
  await button(page, "时间线与交付").click();
  await page.getByText("整集时间线", { exact: true }).waitFor();
  assert.deepEqual(state.errors, []);
});
