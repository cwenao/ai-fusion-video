import { useEffect, useEffectEvent, useState } from "react";
import { getApiBaseUrl } from "@/lib/runtime-config";
import { readAuthSession, refreshAuthSession } from "@/lib/api/refresh-session";
import { consumeEvents, reconnectDelay, projectCursor } from "@/lib/supervision-director";

export function useSupervisionEventStream(projectId: number, reload: () => Promise<void>) {
  const refresh = useEffectEvent(reload);
  const [stream, setStream] = useState({ state: "连接中", cursor: "0" });
  useEffect(() => {
    const consumerId = "desk-" + crypto.randomUUID();
    const saved = projectCursor(sessionStorage, projectId);
    let cursor = saved.read();
    let retries = 0;
    let timer: number;
    const controller = new AbortController();
    const { signal } = controller;
    async function connect() {
      try {
        const query = new URLSearchParams({ consumerId, afterCursor: cursor });
        const session = readAuthSession();
        if (!session) {
          throw new Error("需要登录");
        }
        const url = `${getApiBaseUrl()}/api/projects/${projectId}/supervision/phase2b/events/stream?${query}`;
        const response = await fetch(url, {
          redirect: "error", cache: "no-store", signal,
          headers: { "Last-Event-ID": cursor, Authorization: "Bearer " + session.accessToken, Accept: "text/event-stream" },
        });
        if (response.status === 401) {
          await refreshAuthSession(session.accessToken, session.userId);
        }
        if (!response.ok || !response.body || !response.headers.get("content-type")?.startsWith("text/event-stream")) {
          throw new Error("事件流不可用");
        }
        const started = Date.now();
        setStream({ state: "已连接", cursor });
        await consumeEvents(response.body, cursor, async (next, rebuild) => {
          if (rebuild) {
            setStream({ state: "重建快照中", cursor });
          }
          await refresh();
          if (!signal.aborted) {
            saved.commit(next);
            cursor = next;
            retries = 0;
            setStream({ state: "已连接", cursor });
          }
        });
        if (Date.now() - started >= 30000) {
          retries = 0;
        }
      } catch {
        // 网络错误、快照读取失败及正常 EOF 均从最后成功应用的游标补拉。
      }
      if (!signal.aborted) {
        const delay = reconnectDelay(retries++);
        setStream({ state: `已断开 · ${delay / 1000} 秒后重连`, cursor });
        timer = window.setTimeout(connect, delay);
      }
    }
    void connect();
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [projectId]);
  return stream;
}
