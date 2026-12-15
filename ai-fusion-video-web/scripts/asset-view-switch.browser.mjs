import assert from "node:assert/strict";
import { createCipheriv, randomBytes, randomUUID } from "node:crypto";
import test from "node:test";
import { chromium } from "playwright-core";

// 启动本地前端后运行 pnpm test:asset-view [端口]。使用本机 Chrome，接口和存储均为测试数据。
const app = `http://127.0.0.1:${Number(process.argv[2] ?? 3000)}`;
const mediaId = randomUUID();
const objectUrl = `https://bucket.example.test/${mediaId}.afvblob`;

// 让页面和真实 Service Worker 完成授权交接、跨域读取和解密。
function encryptedCover() {
  const png = Buffer.from(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
    "base64",
  );
  const key = randomBytes(16);
  const nonce = randomBytes(7);
  const iv = Buffer.alloc(12);
  nonce.copy(iv);
  iv[11] = 1;
  const cipher = createCipheriv("aes-128-gcm", key, iv);
  const body = Buffer.concat([cipher.update(png), cipher.final(), cipher.getAuthTag()]);
  const grant = {
    key: key.toString("base64url"),
    noncePrefix: nonce.toString("base64url"),
    size: png.length,
    ciphertextSize: body.length + 24,
    mimeType: "image/png",
    expiresAt: new Date(Date.now() + 300_000).toISOString(),
  };
  return { body, grant };
}

test("切换资产视图时保留进行中的读取和已加载封面，不产生 403 或重复授权", async (t) => {
  const browser = await chromium.launch({ channel: "chrome" });
  t.after(() => browser.close());
  const context = await browser.newContext();
  await context.addCookies([{ name: "auth-token", value: "fixture", url: app }]);
  const page = await context.newPage();
  await page.addInitScript(() => {
    localStorage.setItem("auth-storage", JSON.stringify({
      state: { user: { id: 1, username: "fixture", roles: [] }, token: "fixture" },
      version: 0,
    }));
    // 在浏览器向页面索取首张图授权的瞬间切换，稳定覆盖旧视图释放授权的竞态。
    function switchView(event) {
      if (event.data?.type === "afv-media-grant") {
        navigator.serviceWorker.removeEventListener("message", switchView);
        document.querySelector('button[aria-label="列表视图"]').click();
      }
    }
    navigator.serviceWorker.addEventListener("message", switchView);
  });

  const { grant, body } = encryptedCover();
  const asset = {
    id: 1, projectId: 2, type: "scene", name: "测试封面",
    coverUrl: `media://${mediaId}`, updateTime: new Date().toISOString(),
  };
  let grants = 0;
  let reads = 0;
  const statuses = [];
  await context.route("**/api/**", (route) => {
    const { pathname, searchParams } = new URL(route.request().url());
    let data = [];
    if (pathname === "/api/asset/all") {
      data = { records: [asset], total: 1, typeCounts: { scene: 1 } };
    } else if (pathname === `/api/media-resources/${mediaId}/display` && searchParams.get("asset") === "true") {
      grants++;
      data = { object: { ...grant, url: `${objectUrl}?signature=${grants}` } };
    }
    return route.fulfill({ json: { code: 0, data } });
  });
  await context.route(`${objectUrl}*`, (route) => {
    reads++;
    return route.fulfill({
      status: 206,
      headers: {
        "Content-Range": `bytes 24-${grant.ciphertextSize - 1}/${grant.ciphertextSize}`,
        "Access-Control-Allow-Origin": app,
        "Access-Control-Expose-Headers": "Content-Range",
      },
      body,
    });
  });
  page.on("response", (response) => {
    if (response.url().startsWith(objectUrl)) {
      statuses.push(response.status());
    }
  });

  await page.goto(`${app}/assets`, { waitUntil: "domcontentloaded", timeout: 90_000 });
  await page.waitForFunction(() => document.querySelector('main img[alt="测试封面"]')?.naturalWidth === 1);
  const list = page.getByRole("radio", { name: "列表视图" });
  const grid = page.getByRole("radio", { name: "网格视图" });
  assert.equal(await list.getAttribute("aria-checked"), "true");
  const cover = await page.getByRole("img", { name: asset.name }).elementHandle();
  await grid.click();
  assert.equal(await grid.getAttribute("aria-checked"), "true");
  await list.click();
  assert.equal(await list.getAttribute("aria-checked"), "true");
  assert.deepEqual(statuses, [200]);
  assert.equal(grants, 1);
  assert.equal(reads, 1);
  assert.ok(await cover.evaluate((img) => img.isConnected && img.complete && img.naturalWidth === 1));
});
