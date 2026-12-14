import type { ObjectMediaGrant } from "@/lib/api/media";

const WORKER_PATH = "/media-playback-worker.js?direct=1";
let registration: Promise<void> | undefined;

// 只在发起播放的标签页保存授权。Worker 可能在两次拖动之间重启，按实际请求向该页面取回解密材料。
const grants = new Map<string, Set<ObjectMediaGrant>>();

function supplyGrant(event: MessageEvent) {
  if (event.source !== navigator.serviceWorker.controller || event.data?.type !== "afv-media-grant") {
    return;
  }
  const active = grants.get(event.data.url);
  const grant = active && [...active].find((item) => Date.parse(item.expiresAt) > Date.now());
  event.ports[0].postMessage(grant);
}

async function registerPlaybackWorker() {
  if (!window.isSecureContext || !("serviceWorker" in navigator)) {
    throw new Error("请通过 HTTPS 打开融光以播放对象存储媒体");
  }
  const workers = navigator.serviceWorker;
  const scriptUrl = new URL(WORKER_PATH, window.location.origin).href;
  await workers.register(scriptUrl, { scope: "/", type: "module", updateViaCache: "none" });
  await new Promise<void>((resolve, reject) => {
    const finish = () => {
      if (workers.controller?.scriptURL === scriptUrl) {
        window.clearTimeout(timeout);
        workers.removeEventListener("controllerchange", finish);
        resolve();
      }
    };
    const timeout = window.setTimeout(() => {
      workers.removeEventListener("controllerchange", finish);
      reject(new Error("对象存储媒体播放器启动超时"));
    }, 10000);
    workers.addEventListener("controllerchange", finish);
    finish();
  });
  workers.addEventListener("message", supplyGrant);
}

export async function objectStoragePlayback(grant: ObjectMediaGrant) {
  const source = new URL(grant.url);
  if (source.protocol !== "https:" || source.username || source.password || source.hash
    || !source.pathname.endsWith(".afvblob")) {
    throw new Error("对象存储媒体地址无效");
  }
  registration ??= registerPlaybackWorker().catch((error: unknown) => {
    registration = undefined;
    throw error;
  });
  await registration;
  const url = source.href;
  const active = grants.get(url) ?? new Set<ObjectMediaGrant>();
  active.add(grant);
  grants.set(url, active);
  return {
    url,
    release() {
      active.delete(grant);
      if (active.size === 0 && grants.get(url) === active) {
        grants.delete(url);
      }
    },
  };
}
