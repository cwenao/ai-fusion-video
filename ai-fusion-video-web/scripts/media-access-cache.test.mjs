import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";
import ts from "typescript";

const compiled = ts.transpileModule(
  readFileSync(new URL("../lib/media-access-cache.ts", import.meta.url), "utf8"),
  { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS } },
).outputText;

function fixture(t, display) {
  const release = t.mock.fn();
  const displayMedia = t.mock.fn(display);
  const accessMedia = t.mock.fn();
  const modules = {
    "@/lib/api/media": { displayMedia, accessMedia },
    "@/lib/api/client": {
      resolveMediaUrl: (url) => url.startsWith("/") ? "https://api.example.org" + url : url,
      getApiBaseUrl: () => "https://api.example.org",
    },
    "@/lib/api/api-error": {
      getApiErrorStatus: (error) => error.status ?? null,
      getApiErrorMessage: (error) => error.message,
    },
    "@/lib/object-storage-playback": {
      objectStoragePlayback: async (grant) => ({ url: grant.url, release }),
    },
  };
  const api = {};
  vm.runInThisContext(`(function(require,exports,window){${compiled}\n})`)(
    (name) => modules[name], api, { location: { origin: "https://app.example.org" } },
  );
  const subscribe = (notify) => api.subscribeMediaAccess("owner:asset", "cover", "asset", notify);
  return { ...api, subscribe, displayMedia, accessMedia, release };
}

function direct() {
  return {
    object: {
      url: "https://objects.example.org/cover.afvblob?signature=temporary",
      expiresAt: new Date(Date.now() + 120000).toISOString(),
    },
  };
}

test("asset thumbnails and zoom share one direct grant until deletion revokes all views", async (t) => {
  const cache = fixture(t, direct);
  const ready = Promise.withResolvers();
  const unsubscribe = cache.subscribe(ready.resolve);
  const closeZoom = cache.subscribe(() => {});
  t.after(closeZoom);
  t.after(unsubscribe);
  await ready.promise;
  assert.equal(cache.displayMedia.mock.callCount(), 1);
  assert.deepEqual(cache.displayMedia.mock.calls[0].arguments.slice(0, 2), ["cover", true]);
  assert.equal(cache.accessMedia.mock.callCount(), 0);
  assert.equal(cache.mediaAccessSnapshot("owner:asset").url, direct().object.url);
  closeZoom();
  assert.equal(cache.release.mock.callCount(), 0);
  cache.markMediaAccessDeleted("cover");
  assert.equal(cache.release.mock.callCount(), 1);
  assert.equal(cache.mediaAccessSnapshot("owner:asset").url, null);
  assert.equal(cache.mediaAccessSnapshot("owner:asset").deleted, true);
});

test("an application content URL cannot be used as the source for an asset", async (t) => {
  const cache = fixture(t, () => ({
    localUrl: "/api/media-content/cover?ticket=private",
    expiresAt: new Date(Date.now() + 120000).toISOString(),
  }));
  const ready = Promise.withResolvers();
  t.after(cache.subscribe(ready.resolve));
  await ready.promise;
  assert.equal(cache.mediaAccessSnapshot("owner:asset").url, null);
  assert.match(cache.mediaAccessSnapshot("owner:asset").error, /对象存储/);
  assert.equal(cache.accessMedia.mock.callCount(), 0);
});

test("a late grant for a closed asset preview is released without publishing it", async (t) => {
  const result = Promise.withResolvers();
  const cache = fixture(t, () => result.promise);
  const listener = t.mock.fn();
  const close = cache.subscribe(listener);
  close();
  assert.equal(cache.displayMedia.mock.calls[0].arguments[2].aborted, true);
  result.resolve(direct());
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(listener.mock.callCount(), 0);
  assert.equal(cache.release.mock.callCount(), 1);
});

test("asset fields never load legacy app files or ticket routes, while external object URLs stay intact", (t) => {
  const { unmanagedMediaAccess } = fixture(t, direct);
  for (const source of [
    "/media/old.png",
    "https://api.example.org/media/old.png",
    "https://app.example.org/media/old.png",
    "https://api.example.org/api/media-content/cover?ticket=private",
    "https://app.example.org/_afv/media-playback?grant=private",
  ]) {
    assert.equal(unmanagedMediaAccess(source, "asset").url, null);
  }
  const cdn = "https://objects.example.org/media/cover.png?signature=signed";
  assert.equal(unmanagedMediaAccess(cdn, "asset").url, cdn);
  assert.equal(unmanagedMediaAccess("/media/old.png", "playback").url, "https://api.example.org/media/old.png");
});

test("a pending disk thumbnail cannot displace a usable object image", (t) => {
  const { assetImageSource } = fixture(t, direct);
  const image = "media://d56629fc-84ec-4d21-856b-966045da69cf";
  assert.equal(assetImageSource("/media/thumb.png", null, image), image);
  assert.equal(assetImageSource("/media/thumb.png", "/media/original.png"), undefined);
});
