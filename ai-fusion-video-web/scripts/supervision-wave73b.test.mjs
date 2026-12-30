import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import vm from "node:vm";
import ts from "typescript";
import { renderToStaticMarkup } from "react-dom/server";
import { createElement } from "react";

const require = createRequire(import.meta.url);
const desk = "app/(dashboard)/projects/[id]/supervision/_components/";
const fleet = "app/(dashboard)/supervision/fleet/";

function load(file, dependencies) {
  const source = readFileSync(new URL("../" + file, import.meta.url), "utf8");
  const js = ts.transpileModule(source, { fileName: file, compilerOptions: {
    target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX,
  } }).outputText;
  const exports = {};
  vm.runInThisContext(`(function(require, exports) { ${js}\n })`, { filename: file })(
    name => dependencies[name] ?? require(name), exports,
  );
  return exports;
}

test("分集再多也只读取一次导演台，深链保留目标、集号与批次", async () => {
  const calls = [];
  const http = { get(path) {
    calls.push(path);
    return { overview: { episodes: Array.from({ length: 100 }, (_, id) => ({ id })) } };
  } };
  const { directorApi } = load("lib/api/supervision-director.ts", {
    "./client": { http }, "../approval-evidence": load("lib/approval-evidence.ts", {}),
  });
  const api = directorApi(7);
  const query = new URLSearchParams("targetKind=shot&targetId=91&group=越界&task=review");
  await api.snapshot(undefined, 15, query);
  assert.equal(calls.length, 1);
  const url = new URL(calls[0], "http://localhost");
  assert.equal(url.pathname, "/api/supervision/projects/7/director/bootstrap");
  assert.deepEqual(Object.fromEntries(url.searchParams), {
    group: "越界", targetKind: "shot", targetId: "91", runId: "15", auto: "false",
  });
});

test("试算不申请令牌，第二段将原目标和摘要一起送审，冲突不会触发签收或放量", async () => {
  const calls = [];
  const http = { async post(path, body) {
    calls.push([path, body]);
    if (path.endsWith("/confirm")) {
      throw new Error("409");
    }
    return { previewDigest: "v3" };
  } };
  const { directorApi } = load("lib/api/supervision-director.ts", {
    "./client": { http }, "../approval-evidence": load("lib/approval-evidence.ts", {}),
  });
  const api = directorApi(7);
  const target = { targetKind: "shot", targetId: 8, targetVersion: 3 };
  const preview = await api.preview(target);
  assert.deepEqual(calls, [["/api/supervision/projects/7/overrides/preview", target]]);
  await assert.rejects(api.confirm(target, preview.previewDigest), /409/);
  assert.deepEqual(calls[1], ["/api/supervision/projects/7/overrides/confirm", { target, previewDigest: "v3" }]);
  assert.equal(calls.length, 2);
});

test("组合台保留服务端风险顺序，同因组内每个镜头有独立跳转地址", () => {
  const { RiskQueue } = load(fleet + "_components/risk-queue.tsx", { "next/link": { default: "a" } });
  const items = [1, 2].map(targetId => ({
    projectName: "山门", deepLink: "/review/" + targetId, decision: { targetId, title: "镜头", targetKind: "shot" },
  }));
  const groups = [0, 2].map(tier => ({
    count: 2, causeGroupKey: String(tier), risk: { tier, affectedCount: 2, costImpact: 9, slackSeconds: -90 }, items,
  }));
  const view = renderToStaticMarkup(createElement(RiskQueue, { groups }));
  assert.ok(view.indexOf("合规否决") < view.indexOf("证据降级"));
  assert.equal(view.match(/<details/g).length, 2);
  assert.match(view, /预计逾期 2 分钟/);
  assert.match(view, /href="\/review\/1"/);
  assert.match(view, /href="\/review\/2"/);
});

test("独立音轨使用自身的托管媒体编号，真实小样与本地预演具有不同标识", () => {
  const { SynchronizedTrial } = load(desk + "synchronized-trial.tsx", {
    "@/components/media/managed-video": { ManagedVideo: "video" },
    "@/components/media/managed-audio": { ManagedAudio: "audio" },
    "@/components/ui/button": { Button: "button" },
    "@/lib/supervision-director": {},
  });
  const candidates = [1, 2].map(id => ({
    candidateId: id, videoUrl: "/api/media-content/film-" + id, audioUrl: "/api/media-content/sound-" + id,
    durationMs: 2000, hasAudio: true, branchLabel: String(id),
  }));
  const view = trialMode => renderToStaticMarkup(createElement(SynchronizedTrial,
    { comparison: { trialMode, candidates, status: "READY" } }));
  assert.match(view("REAL_TRIAL"), /真实小样/);
  assert.match(view("LOCAL_PREVIEW"), /本地预演 · 0 点/);
  assert.match(view("REAL_TRIAL"), /<audio[^>]*src="media:\/\/sound-2"/);
});

test("审批渠道探测只使用已保存配置，密钥留空不覆盖，角色绑定按项目隔离", async () => {
  const requests = [];
  const http = {
    put: (path, body) => requests.push([path, JSON.parse(JSON.stringify(body))]),
    post: (...args) => requests.push(args),
  };
  const { externalApi } = load("lib/api/supervision-fleet.ts", { "./client": { http } });
  const api = externalApi(9);
  await api.save("https://example.org/approval", true);
  await api.probe();
  const binding = { externalId: "reviewer", roleCode: "COMPLIANCE", userId: 42, enabled: true };
  await api.bind(binding);
  const base = "/api/supervision/projects/9/external-approvals";
  assert.deepEqual(requests, [
    [base + "/channel", { targetUrl: "https://example.org/approval", enabled: true }],
    [base + "/channel/test"], [base + "/bindings", binding],
  ]);
});

test("同一跳转地址的代表镜按会话和影响范围区分，文案变化不重建行", () => {
  const { riskKey } = load(fleet + "_components/risk-queue.tsx", { "next/link": { default: "a" } });
  const item = { projectId: 7, deepLink: "/same", decision: {
    targetKind: "shot", targetId: 1, sessionId: 4, decisionId: null, title: "原稿",
  } };
  const key = (changes, group = "TRIAL:abc") => riskKey({ ...item, decision: { ...item.decision, ...changes } }, group);
  const keys = [key({}), key({ sessionId: 5 }), key({ targetId: 2 }), key({ decisionId: 7 }),
    key({}, "TRIAL:def"), riskKey({ ...item, projectId: 8 }, "TRIAL:abc")];
  assert.equal(new Set(keys).size, keys.length);
  assert.equal(key({ title: "换文案" }), keys[0]);
});
