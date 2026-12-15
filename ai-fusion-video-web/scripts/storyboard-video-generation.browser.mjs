import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import test from "node:test";
import { chromium } from "playwright-core";

// 启动本地前端后运行 node scripts/storyboard-video-generation.browser.mjs [端口]。
// 拦截模型目录和流水线请求，核对实际提交给后端的镜头和模型，不消耗生成额度。
const app = `http://127.0.0.1:${Number(process.argv[2] ?? 3000)}`;
const button = (scope, name) => scope.getByRole("button", { name, exact: true });
const model = (id, name, modelType, defaultModel = false) => ({ id, name, modelType, defaultModel, status: 1 });

async function workspace(t, video) {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_EXECUTABLE_PATH });
  t.after(() => browser.close());
  const context = await browser.newContext({ viewport: { width: 1550, height: 960 } });
  await context.addCookies([{ name: "auth-token", value: "fixture", url: app }]);
  const page = await context.newPage();
  await page.addInitScript(() => {
    localStorage.setItem("auth-storage", JSON.stringify({
      state: { user: { id: 1, username: "fixture", roles: [] }, token: "fixture" },
      version: 0,
    }));
  });
  const episode = { id: 20, storyboardId: 10, version: 2, episodeNumber: 1, title: "第一幕", composeStatus: 0 };
  const shots = [40, 41, 42].map((id) => ({
    id, version: 4, storyboardId: 10, storyboardEpisodeId: 20, storyboardSceneId: 30,
    shotNumber: String(id), videoPrompt: "镜头拉远", characterIds: [], propIds: [],
  }));
  if (video) {
    shots[0].generatedVideoUrl = video;
    shots[0].duration = 14;
  }
  const catalog = {
    1: [model(11, "备用编排", 1), model(12, "常用编排", 1, true)],
    3: [model(31, "备用视频", 3), model(32, "常用视频", 3, true)],
  };
  const responses = {
    "/api/project/2": { id: 2, version: 0, name: "片场", ownerId: 1, ownerType: 1, status: 1 },
    "/api/storyboard/project/2": { id: 10, projectId: 2, version: 1, title: "分镜" },
    "/api/storyboard/10/episodes": [episode],
    "/api/storyboard/episode/20": episode,
    "/api/storyboard/episode/20/scenes": [{ id: 30, episodeId: 20, storyboardId: 10, version: 3, sceneNumber: "1" }],
    "/api/storyboard/scene/30/items": shots,
    "/api/generation/reviews/models": [{ id: 13, name: "专项审查" }, { id: 12, name: "常用编排" }],
    "/api/ai/assistant/conversations": { list: [], total: 0 },
    "/api/execution-records": { items: [], total: 0, matchedTotal: 0, hasMore: false },
  };
  const running = [];
  let run = 0;
  await context.route("**/api/**", (route) => {
    const { pathname, searchParams } = new URL(route.request().url());
    if (pathname === "/api/resource-events") {
      const data = {
        cursor: 0, head: 0, scope: "fixture", reset: !searchParams.has("scope"), hasMore: false, events: [],
      };
      return route.fulfill({ json: { code: 0, data } });
    }
    if (pathname === "/api/ai/pipeline/run") {
      const event = { runId: `run-${++run}`, sequence: 1, schemaVersion: 1, outputType: "DONE" };
      return route.fulfill({
        contentType: "text/event-stream",
        body: `id: ${event.runId}:1\ndata: ${JSON.stringify(event)}\n\n`,
      });
    }
    if (pathname === "/api/ai/pipeline/running") {
      return route.fulfill({ json: { code: 0, data: running } });
    }
    if (pathname === "/api/ai/pipeline/status") {
      const current = running.find((item) => item.runId === searchParams.get("runId"));
      return route.fulfill({ json: { code: 0, data: current } });
    }
    const data = pathname === "/api/ai/model/list-by-type"
      ? catalog[searchParams.get("type")]
      : responses[pathname] ?? [];
    return route.fulfill({ json: { code: 0, data } });
  });
  await page.goto(`${app}/projects/2/storyboards`, { waitUntil: "domcontentloaded", timeout: 90_000 });
  const dialog = page.getByRole("dialog");
  const field = (label) => dialog.getByRole("combobox", { name: label, exact: true });
  const choose = async (label, option) => {
    await field(label).click();
    await page.getByRole("option", { name: option, exact: true }).click();
  };
  const submit = async (name) => {
    const sent = page.waitForRequest("**/api/ai/pipeline/run");
    await button(dialog, name).click();
    const request = (await sent).postDataJSON();
    await dialog.waitFor({ state: "hidden" });
    return request;
  };
  return { page, dialog, catalog, choose, field, submit, running, responses };
}

function mcpRun(title) {
  return {
    runId: `mcp-${randomBytes(30).toString("hex")}`,
    conversationId: randomBytes(16).toString("hex"),
    projectId: 2,
    category: "pipeline",
    title,
    status: "WAITING_EXTERNAL",
    lastSequence: 4,
    startedAt: new Date().toISOString(),
  };
}

test("MCP 单次和批量生图、生视频在同一队列按运行计数，同名任务互不覆盖", async (t) => {
  const { page, dialog, running, responses } = await workspace(t);
  await button(page.locator('[data-shot-id="40"]'), "生成镜头视频").waitFor();
  const video = mcpRun("生成分镜视频");
  running.push(video);
  responses["/api/ai/assistant/conversations"] = {
    list: [{ ...video, status: "running", agentType: "storyboard_video_gen" }],
    total: 1,
  };

  const bell = page.getByTitle("运行与通知", { exact: true });
  await bell.click();
  await dialog.getByText("运行中 (1)", { exact: true }).waitFor({ timeout: 4000 });
  await dialog.getByText(video.title, { exact: true }).waitFor();
  assert.equal(await bell.getAttribute("aria-label"), "运行与通知，1 个任务进行中");

  // 批量和单次请求的标题相同，后端每次只返回一个根运行。保持面板打开，等待下一次同步。
  running.push(mcpRun("生成资产图片"), mcpRun("生成资产图片"), mcpRun("生成分镜视频"));
  await dialog.getByText("运行中 (4)", { exact: true }).waitFor({ timeout: 6000 });
  assert.equal(await dialog.getByText("生成资产图片", { exact: true }).count(), 2);
  assert.equal(await dialog.getByText("生成分镜视频", { exact: true }).count(), 2);
  assert.equal(await bell.getAttribute("aria-label"), "运行与通知，4 个任务进行中");
});

test("单镜头改选模型，批量重新使用系统默认项，并且只提交选中镜头", async (t) => {
  const { page, dialog, choose, field, submit } = await workspace(t);
  await button(page.locator('[data-shot-id="40"]'), "生成镜头视频").click();
  await field("视频模型").getByText("常用视频（系统默认）").waitFor();
  await field("编排模型（文本）").getByText("常用编排（系统默认）").waitFor();
  await choose("视频模型", "备用视频");
  await choose("编排模型（文本）", "备用编排");
  await dialog.getByRole("checkbox", { name: "生成后 AI 审查" }).click();
  await field("审查模型").getByText("常用编排").waitFor();
  await choose("审查模型", "专项审查");
  const single = await submit("生成视频 (1)");
  assert.equal(single.modelId, 11);
  assert.equal(single.generationReviewModelId, 13);
  assert.deepEqual(single.context, {
    storyboardId: 10, selectedStoryboardItemIds: [40], promptOnly: false, videoModelId: 31,
  });

  await button(page, "批量生视频").click();
  await dialog.getByText("#41").click();
  const batch = await submit("生成视频 (2)");
  assert.equal(batch.modelId, 12);
  assert.equal(batch.generationReviewModelId, undefined);
  assert.deepEqual(batch.context, {
    storyboardId: 10, selectedStoryboardItemIds: [40, 42], promptOnly: false, videoModelId: 32,
  });
});

test("不可用的默认视频模型不替换为第一项，批量可手选，卡片只生提示词仅提交文本模型", async (t) => {
  const { page, dialog, catalog, choose, field, submit } = await workspace(t);
  catalog[3][1].capabilityError = "工作流已停用";
  await button(page, "批量生视频").click();
  await field("视频模型").getByText("选择视频模型").waitFor();
  assert.equal(await button(dialog, "生成视频 (3)").isDisabled(), true);
  await choose("视频模型", "备用视频");
  const batch = await submit("生成视频 (3)");
  assert.equal(batch.context.videoModelId, 31);
  assert.deepEqual(batch.context.selectedStoryboardItemIds, [40, 41, 42]);

  catalog[3] = [];
  await page.getByTitle("卡片视图").click();
  await button(page.locator('[data-shot-id="41"]'), "生成视频").click();
  await dialog.getByText("请先在模型设置中启用视频模型。").waitFor();
  await choose("编排模型（文本）", "备用编排");
  await dialog.getByRole("checkbox", { name: "生成后 AI 审查" }).click();
  const prompts = await submit("只生提示词 (1)");
  assert.equal(prompts.modelId, 11);
  assert.equal(prompts.generationReviewModelId, undefined);
  assert.deepEqual(prompts.context, { storyboardId: 10, selectedStoryboardItemIds: [41], promptOnly: true });
});

test("局部补拍只在确认后提交 6 帧选区的短片方案，保留预检参数与原分镜", async (t) => {
  const base = { mediaId: "11111111-1111-4111-8111-111111111111", version: 1 };
  const { page, dialog } = await workspace(t, `media://${base.mediaId}`);
  const index = {
    frames: 345, audio: null,
    format: { width: 1216, height: 688, rate: { numerator: 24, denominator: 1 }, pixels: "yuv420p", aspect: "1:1" },
  };
  const draft = {
    base, index, draftId: "22222222-2222-4222-8222-222222222222", draftVersion: 1, expectedVersion: 4,
    cuts: [], edits: [], candidates: [], submittedSeconds: 0, generationMillis: 0, composeMillis: 0, adoptedFrames: 0,
  };
  const requests = [];
  const confirmation = "a".repeat(64);
  await page.route("**/api/ai/pipeline/run", (route) => {
    requests.push("整条重跑");
    return route.abort();
  });
  await page.route("**/api/storyboard/retakes/*", (route) => {
    const operation = route.request().url().split("/").at(-1);
    const args = route.request().postDataJSON();
    const ok = (data) => route.fulfill({ json: { code: 0, data } });
    if (operation === "INSPECT") {
      return ok({ base, index, expectedVersion: 4, history: [], draftIds: [], planned: [],
        models: [{ id: "7", name: "短片模型", defaultModel: true }] });
    }
    if (operation === "OPEN") {
      draft.work = args.work;
      return ok(draft);
    }
    if (operation === "OPTIONS") {
      return ok({
        model: "short", references: [], minDuration: 5, maxDuration: 15, defaultResolution: "720P",
        supportedResolutions: ["720P"], supportSeed: true, capability: { supportsReferenceImages: true },
        comfyuiWorkflowVersionId: 39, comfyuiWorkflowVersionNo: 5,
      });
    }
    requests.push([operation, args]);
    if (operation === "PLAN") {
      return ok({ takes: [{ ...args, model: "short", guides: [59, 66], seconds: 5 }], totalSeconds: 5,
        confirmation, noSaving: false });
    }
    return ok({ ...draft, draftVersion: 2 });
  });

  await button(page.locator('[data-shot-id="40"]'), "局部修订").click();
  await button(dialog, "选前 336 帧").click();
  await button(dialog, "确认工作区间").click();
  await button(dialog, "标记切点").waitFor();
  assert.deepEqual(draft.work, { start: 0, end: 336 });
  await dialog.getByLabel("入点（含）").fill("60");
  await dialog.getByLabel("出点（不含）").fill("66");
  await button(dialog, "局部补拍").click();
  await dialog.getByPlaceholder("描述选区内需要修正的动作和运镜").fill("食指轻轻蜷动");
  await dialog.getByLabel("随机种子").fill("123");
  await button(dialog, "查看补拍方案").click();
  const confirm = button(dialog, "确认补拍 1 条 · 共 5 秒");
  await confirm.waitFor();
  assert.deepEqual(requests.map(([op]) => op), ["PLAN"]);
  const planned = requests[0][1];
  assert.deepEqual(planned.target, { start: 60, end: 66 });
  assert.equal(planned.seed, 123);
  assert.equal(planned.resolution, "720P");
  assert.equal(planned.workflowVersionId, "39");
  assert.equal(planned.shotId, "40");
  const sent = page.waitForResponse("**/api/storyboard/retakes/GENERATE");
  await confirm.click();
  await sent;
  assert.deepEqual(requests.map(([op]) => op), ["PLAN", "GENERATE"]);
  const { requestId, ...actual } = requests[1][1];
  assert.ok(requestId);
  assert.deepEqual(actual, { ...planned, confirmation });
});
