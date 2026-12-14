import { useCallback, useEffect, useState } from "react";
import { toast } from "sonner";
import { getApiErrorMessage } from "@/lib/api/api-error";
import { localAgentApi, type CodexDeviceCode, type CodexDiscovery } from "@/lib/api/local-agent";

type Action = "reading" | "starting" | "canceling" | "loggingOut" | "adding";

export function useCodexLogin() {
  const [discovery, setDiscovery] = useState<CodexDiscovery | null>(null);
  const [device, setDevice] = useState<CodexDeviceCode | null>(null);
  const [action, setAction] = useState<Action | null>("reading");
  const [error, setError] = useState<string | null>(null);

  const discover = useCallback(async (signal?: AbortSignal) => {
    try {
      const result = await localAgentApi.discoverCodex(signal);
      if (!signal?.aborted) {
        setDiscovery(result);
      }
    } catch (failure) {
      if (!signal?.aborted) {
        setError(getApiErrorMessage(failure));
      }
    } finally {
      if (!signal?.aborted) {
        setAction(null);
      }
    }
  }, []);

  useEffect(() => {
    const request = new AbortController();
    void discover(request.signal);
    return () => request.abort();
  }, [discover]);

  const refresh = useCallback(() => {
    setError(null);
    setDiscovery(null);
    setAction("reading");
    void discover();
  }, [discover]);

  useEffect(() => {
    if (!device || action) {
      return;
    }
    const { loginId } = device;
    const request = new AbortController();
    const { signal } = request;
    let timer: number;
    async function poll() {
      try {
        const { status } = await localAgentApi.loginStatus(loginId, signal);
        if (signal.aborted) {
          return;
        }
        if (status === "pending") {
          timer = window.setTimeout(poll, 2000);
          return;
        }
        setDevice(null);
        if (status === "failed") {
          setError("授权失败，请检查 ChatGPT 设备代码登录权限后重试");
        } else if (status === "expired") {
          setError("设备码已过期，请重新登录");
        } else {
          refresh();
        }
      } catch (failure) {
        if (!signal.aborted) {
          setDevice(null);
          setError(getApiErrorMessage(failure));
        }
      }
    }
    timer = window.setTimeout(poll, 2000);
    return () => {
      request.abort();
      window.clearTimeout(timer);
    };
  }, [action, device, refresh]);

  async function run(next: Action, task: () => Promise<void>) {
    setAction(next);
    setError(null);
    try {
      await task();
    } catch (failure) {
      setError(getApiErrorMessage(failure));
    } finally {
      setAction(null);
    }
  }

  function startLogin() {
    return run("starting", async () => {
      setDevice(await localAgentApi.startLogin());
    });
  }

  function cancelLogin(loginId: string, onCanceled?: () => void) {
    return run("canceling", async () => {
      await localAgentApi.cancelLogin(loginId);
      setDevice(null);
      if (onCanceled) {
        onCanceled();
        return;
      }
      setDiscovery(await localAgentApi.discoverCodex());
    });
  }

  function logout() {
    return run("loggingOut", async () => {
      setDiscovery(await localAgentApi.logout());
    });
  }

  function addCodex(onAdded: (id: number) => Promise<void>) {
    return run("adding", async () => {
      const result = await localAgentApi.addCodex();
      await onAdded(result.apiConfigId);
      toast.success(result.createdModels > 0 ? "已添加本地 Codex" : "本地 Codex 已添加");
    });
  }

  return { discovery, device, action, error, refresh, startLogin, cancelLogin, logout, addCodex };
}
