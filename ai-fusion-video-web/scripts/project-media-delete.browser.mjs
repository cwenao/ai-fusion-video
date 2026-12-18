import assert from "node:assert/strict";
import test from "node:test";
import { chromium } from "playwright-core";

// 启动本地前端后运行 pnpm test:media-delete [端口]。拦截所有接口，避免操作真实项目和媒体。
const app = `http://127.0.0.1:${Number(process.argv[2] ?? 3000)}`;
const button = (scope, name) => scope.getByRole("button", { name, exact: true });

async function workspace(t, route, responses, update) {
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

  const writes = [];
  await context.route("**/api/**", (intercept) => {
    const request = intercept.request();
    const { pathname } = new URL(request.url());
    if (request.method() === "DELETE") {
      writes.push({ method: "DELETE", pathname });
      return intercept.fulfill({ status: 405 });
    }
    if (request.method() === "PUT") {
      const body = request.postDataJSON();
      writes.push({ pathname, ...body });
      return intercept.fulfill({ json: update(body, writes.length) });
    }
    const project = { id: 2, version: 0, name: "片场", ownerId: 1, ownerType: 1, status: 1 };
    const data = pathname === "/api/project/2" ? project : responses[pathname] ?? [];
    return intercept.fulfill({ json: { code: 0, data } });
  });
  await context.route("https://fixture.example.test/**", (intercept) => intercept.fulfill({
    contentType: "image/svg+xml",
    body: '<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16"/>',
  }));
  await page.goto(`${app}/projects/2/${route}`, { waitUntil: "domcontentloaded", timeout: 90_000 });
  return { page, writes };
}

async function decide(page, target, choice) {
  await target.click();
  const dialog = page.getByRole("dialog").filter({ hasText: "确定删除" });
  await button(dialog, choice).click();
  await dialog.waitFor({ state: "hidden" });
}

test("删除图片可取消、失败可重试，保留同一子资产及提示词", async (t) => {
  const item = {
    id: 60, version: 6, assetId: 50, assetVersion: 5, itemType: "initial", name: "蓝色雨伞",
    imageUrl: "https://fixture.example.test/image.png", thumbnailUrl: "https://fixture.example.test/thumb.png",
    properties: { imagePrompt: "蓝色布面", thumbnailUrl: "https://fixture.example.test/small.png" },
  };
  const asset = { id: 50, version: 5, projectId: 2, type: "prop", name: "雨伞", coverUrl: item.imageUrl, items: [item] };
  const { page, writes } = await workspace(t, "assets", { "/api/asset/list-with-items": [asset] }, (_, attempt) => {
    if (attempt === 1) {
      return { code: 503, msg: "暂时无法删除，请重试" };
    }
    asset.version++;
    asset.coverUrl = null;
    item.assetVersion = asset.version;
    item.version++;
    item.imageUrl = null;
    item.thumbnailUrl = null;
    delete item.properties.thumbnailUrl;
    return { code: 0, data: item };
  });

  const remove = button(page, "删除图片");
  await decide(page, remove, "取消");
  assert.equal(writes.length, 0);
  await decide(page, remove, "确定删除");
  await page.getByText("暂时无法删除，请重试").first().waitFor();
  await decide(page, remove, "确定删除");
  await page.getByText("暂无图片").waitFor();
  assert.equal(writes.length, 2);
  const { requestId, ...payload } = writes[1];
  assert.ok(requestId);
  assert.equal(writes[0].requestId, requestId);
  assert.deepEqual(payload, {
    pathname: "/api/asset/item", id: 60, version: 6, assetVersion: 5,
    patch: { imageUrl: null, thumbnailUrl: null, propertyChanges: { thumbnailUrl: null } },
  });
  assert.equal(await remove.count(), 0);
  await button(page, "生成图片").waitFor();
  await page.getByText("蓝色布面").waitFor();
});

test("表格和卡片只删除目标视频，冲突后再次确认使用最新镜头版本", async (t) => {
  const base = {
    version: 4, storyboardId: 10, storyboardEpisodeId: 20, storyboardSceneId: 30, videoPrompt: "镜头拉远",
    videoUrl: "/media/original.mp4", videoReviewStatus: "PENDING", videoLocked: false, characterIds: [], propIds: [],
  };
  const shots = [
    { ...base, id: 40, shotNumber: "01", generatedVideoUrl: "/media/new.mp4",
      customData: { note: "保留", videoPosterUrl: "/media/poster.png" } },
    { ...base, id: 41, shotNumber: "02", generatedVideoUrl: null, customData: null },
  ];
  const episode = { id: 20, storyboardId: 10, version: 2, episodeNumber: 1, title: "第一幕", composeStatus: 0 };
  const { page, writes } = await workspace(t, "storyboards", {
    "/api/storyboard/project/2": { id: 10, projectId: 2, version: 1, title: "分镜" },
    "/api/storyboard/10/episodes": [episode],
    "/api/storyboard/episode/20": episode,
    "/api/storyboard/episode/20/scenes": [{ id: 30, episodeId: 20, storyboardId: 10, version: 3, sceneNumber: "1" }],
    "/api/storyboard/scene/30/items": shots,
    "/api/storyboard/item/40": shots[0],
  }, ({ id }, attempt) => {
    const shot = shots.find((row) => row.id === id);
    shot.version++;
    if (attempt === 1) {
      shot.videoPrompt = "更新后的提示词";
      return { code: 409, msg: "镜头已更新，请重试" };
    }
    shot.videoUrl = null;
    shot.generatedVideoUrl = null;
    if (shot.customData) {
      delete shot.customData.videoPosterUrl;
    }
    return { code: 0, data: shot };
  });

  const row = (id) => page.locator(`[data-shot-id="${id}"]`);
  const remove = (id) => button(row(id), "删除视频");
  await decide(page, remove(40), "取消");
  assert.equal(writes.length, 0);
  await decide(page, remove(40), "确定删除");
  await row(40).getByText("更新后的提示词").waitFor();
  await decide(page, remove(40), "确定删除");
  await remove(40).waitFor({ state: "hidden" });
  await page.getByTitle("卡片视图").click();
  await button(row(40), "生成视频").waitFor();
  assert.equal(await remove(40).count(), 0);
  await decide(page, remove(41), "确定删除");
  await remove(41).waitFor({ state: "hidden" });
  assert.deepEqual(writes.map(({ pathname, id, version }) => [pathname, id, version]), [
    ["/api/storyboard/item", 40, 4],
    ["/api/storyboard/item", 40, 5],
    ["/api/storyboard/item", 41, 4],
  ]);
  assert.notEqual(writes[0].requestId, writes[1].requestId);
  assert.deepEqual(writes[1].patch, {
    videoUrl: null, generatedVideoUrl: null, customDataChanges: { videoPosterUrl: null },
  });
  assert.deepEqual(writes[2].patch, { videoUrl: null, generatedVideoUrl: null });
  await page.reload({ waitUntil: "domcontentloaded" });
  await button(row(41), "生成视频").waitFor();
  assert.equal(await button(page, "删除视频").count(), 0);
});
