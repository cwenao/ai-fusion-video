import { accessMedia, displayMedia } from "@/lib/api/media";
import { getApiBaseUrl, resolveMediaUrl } from "@/lib/api/client";
import { getApiErrorMessage, getApiErrorStatus } from "@/lib/api/api-error";
import { objectStoragePlayback } from "@/lib/object-storage-playback";

export type MediaAccessMode = "link" | "download" | "playback" | "asset";

export interface MediaAccessSnapshot { url: string | null; error: string | null; loading: boolean; deleted?: boolean }
export const EMPTY_MEDIA_ACCESS: MediaAccessSnapshot = { url: null, error: null, loading: false };
const PENDING: MediaAccessSnapshot = { url: null, error: null, loading: true };
interface Entry {
  id: string;
  snapshot: MediaAccessSnapshot;
  listeners: Set<() => void>;
  controller: AbortController;
  timer?: ReturnType<typeof setTimeout>;
  release?: () => void;
}
const active = new Map<string, Entry>();

export function unmanagedMediaAccess(source: string | null | undefined, mode: MediaAccessMode): MediaAccessSnapshot {
  if (!source) {
    return EMPTY_MEDIA_ACCESS;
  }
  if (mode !== "asset") {
    return { url: resolveMediaUrl(source), error: null, loading: false };
  }
  if (!directAssetUrl(source)) {
    return { url: null, error: "资产文件尚未转入对象存储，请稍后刷新", loading: false };
  }
  return { url: source, error: null, loading: false };
}

// 只在可展示的候选中按业务顺序选图，避免待迁移的缩略图遮住已有的对象存储原图。
export function assetImageSource(...sources: unknown[]) {
  return sources.find((source): source is string =>
    typeof source === "string" && (source.startsWith("media://") || directAssetUrl(source)),
  );
}

// 旧字段在后台完成导入前不请求项目静态目录或应用内容接口。外部直链保持原样。
function directAssetUrl(source: string) {
  if (!URL.canParse(source)) {
    return false;
  }
  const url = new URL(source);
  if (typeof window !== "undefined") {
    const origin = window.location.origin;
    const localMedia = new URL(`${getApiBaseUrl()}/media/`, origin);
    if (url.href.startsWith(localMedia.href) || url.href.startsWith(`${origin}/media/`)) {
      return false;
    }
  }
  return (url.protocol === "https:" || url.protocol === "http:")
    && !url.username && !url.password
    && !url.pathname.startsWith("/api/media-content/")
    && url.pathname !== "/_afv/media-playback";
}

export function mediaAccessSnapshot(key: string) {
  return key ? active.get(key)?.snapshot ?? PENDING : EMPTY_MEDIA_ACCESS;
}

async function issueUrl(id: string, mode: MediaAccessMode, signal: AbortSignal) {
  if (mode === "link" || mode === "download") {
    const access = await accessMedia(id, mode === "download", signal);
    return { url: resolveMediaUrl(access.url), expiresAt: access.expiresAt };
  }
  const display = await displayMedia(id, mode === "asset", signal);
  if (display.object) {
    return { ...await objectStoragePlayback(display.object), expiresAt: display.object.expiresAt };
  }
  if (mode === "asset") {
    throw new Error("资产文件尚未保存到对象存储");
  }
  return { url: resolveMediaUrl(display.localUrl), expiresAt: display.expiresAt };
}

function close(entry: Entry) {
  entry.controller.abort();
  clearTimeout(entry.timer);
  entry.release?.();
  entry.release = undefined;
}

export function subscribeMediaAccess(key: string, id: string | null, mode: MediaAccessMode, notify: () => void) {
  if (!key || !id) {
    return () => {};
  }
  let entry = active.get(key);
  if (!entry) {
    entry = { id, snapshot: PENDING, listeners: new Set(), controller: new AbortController() };
    active.set(key, entry);
  }
  entry.listeners.add(notify);
  const current = entry;
  const issue = async () => {
    try {
      const result = await issueUrl(id, mode, current.controller.signal);
      const release = "release" in result ? result.release : undefined;
      if (current.controller.signal.aborted) {
        release?.();
        return;
      }
      current.release?.();
      current.release = release;
      const remaining = Date.parse(result.expiresAt) - Date.now();
      if (!result.url || !Number.isFinite(remaining) || remaining <= 1000) {
        throw new Error("媒体访问凭据已失效");
      }
      current.snapshot = { url: result.url, loading: false, error: null };
      current.timer = setTimeout(issue, Math.max(1000, remaining - 30000));
    } catch (error) {
      if (current.controller.signal.aborted) {
        return;
      }
      current.release?.();
      current.release = undefined;
      const status = getApiErrorStatus(error);
      current.snapshot = { url: null, loading: false, error: getApiErrorMessage(error), deleted: status === 410 };
      if (status === null || status >= 500 || status === 429) {
        current.timer = setTimeout(issue, 30000);
      }
    }
    current.listeners.forEach((listener) => listener());
  };
  if (entry.listeners.size === 1) {
    void issue();
  }
  return () => {
    current.listeners.delete(notify);
    if (current.listeners.size !== 0) {
      return;
    }
    close(current);
    active.delete(key);
  };
}

export function markMediaAccessDeleted(id: string) {
  for (const entry of active.values()) {
    if (entry.id === id) {
      close(entry);
      entry.snapshot = { url: null, error: "素材已永久删除", loading: false, deleted: true };
      entry.listeners.forEach((notify) => notify());
    }
  }
}
