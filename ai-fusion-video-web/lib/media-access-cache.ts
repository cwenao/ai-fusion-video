import { accessMedia } from "@/lib/api/media";
import { resolveMediaUrl } from "@/lib/api/client";
import { getApiErrorMessage, getApiErrorStatus } from "@/lib/api/api-error";
import { objectStoragePlaybackUrl } from "@/lib/object-storage-playback";

export type MediaAccessMode = "link" | "download" | "playback";

export interface MediaAccessSnapshot { url: string | null; error: string | null; loading: boolean; deleted?: boolean }
export const EMPTY_MEDIA_ACCESS: MediaAccessSnapshot = { url: null, error: null, loading: false };
const PENDING: MediaAccessSnapshot = { url: null, error: null, loading: true };
interface Entry {
  id: string;
  snapshot: MediaAccessSnapshot;
  listeners: Set<() => void>;
  controller: AbortController;
  timer?: ReturnType<typeof setTimeout>;
}
const active = new Map<string, Entry>();

export function mediaAccessSnapshot(key: string) {
  return key ? active.get(key)?.snapshot ?? PENDING : EMPTY_MEDIA_ACCESS;
}

export function subscribeMediaAccess(key: string, id: string | null, mode: MediaAccessMode, notify: () => void) {
  if (!key || !id) return () => {};
  let entry = active.get(key);
  if (!entry) {
    entry = { id, snapshot: PENDING, listeners: new Set(), controller: new AbortController() };
    active.set(key, entry);
  }
  entry.listeners.add(notify);
  const current = entry;
  const issue = async () => {
    try {
      const access = await accessMedia(id, mode === "download", current.controller.signal);
      const playback = mode === "playback" ? resolveMediaUrl(access.playbackUrl) : null;
      const url = playback ? await objectStoragePlaybackUrl(playback) : resolveMediaUrl(access.url);
      if (current.controller.signal.aborted) {
        return;
      }
      const remaining = Date.parse(access.expiresAt) - Date.now();
      if (!url || !Number.isFinite(remaining) || remaining <= 1000) {
        throw new Error("媒体访问凭据已失效");
      }
      current.snapshot = { url, loading: false, error: null };
      current.timer = setTimeout(issue, Math.max(1000, remaining - 30000));
    } catch (error) {
      if (current.controller.signal.aborted) return;
      const status = getApiErrorStatus(error);
      current.snapshot = { url: null, loading: false, error: getApiErrorMessage(error), deleted: status === 410 };
      if (status === null || status >= 500 || status === 429) {
        current.timer = setTimeout(issue, 30000);
      }
    }
    current.listeners.forEach((listener) => listener());
  };
  if (entry.listeners.size === 1) void issue();
  return () => {
    current.listeners.delete(notify);
    if (current.listeners.size !== 0) return;
    current.controller.abort();
    clearTimeout(current.timer);
    active.delete(key);
  };
}

export function markMediaAccessDeleted(id: string) {
  for (const entry of active.values()) {
    if (entry.id === id) {
      entry.controller.abort();
      clearTimeout(entry.timer);
      entry.snapshot = { url: null, error: "素材已永久删除", loading: false, deleted: true };
      entry.listeners.forEach((notify) => notify());
    }
  }
}
