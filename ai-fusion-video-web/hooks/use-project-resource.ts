"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { getApiErrorStatus } from "@/lib/api/api-error";
import { toastApiError } from "@/lib/api/toast-api-error";
import type { ResourceArea } from "@/lib/store/resource-change-store";
import { useResourceInvalidation } from "./use-resource-invalidation";

interface Result<T> {
  projectId: number;
  data: T | null;
}

/** 项目切换时立即隔离旧数据。后台刷新保留当前内容，撤权或删除时清空。 */
export function useProjectResource<T>(
  projectId: number | null,
  area: ResourceArea | readonly ResourceArea[],
  load: (id: number, signal: AbortSignal) => Promise<T>,
  errorTitle: string,
) {
  const [result, setResult] = useState<Result<T> | null>(null);
  const activeProject = useRef<number | null>(null);
  const pending = useRef<AbortController | null>(null);
  if (result && result.projectId !== projectId) {
    setResult(null);
  }

  const refresh = useCallback(() => {
    // 旧页面的保存操作可能在切换项目后完成，不能取消新项目的请求。
    if (projectId === null || activeProject.current !== projectId) {
      return Promise.resolve();
    }
    pending.current?.abort();
    const controller = new AbortController();
    pending.current = controller;
    return load(projectId, controller.signal).then(
      (data) => {
        if (!controller.signal.aborted) {
          setResult({ projectId, data });
        }
      },
      (error) => {
        if (controller.signal.aborted) {
          return;
        }
        const status = getApiErrorStatus(error);
        setResult((previous) => {
          if (previous && status !== 403 && status !== 404) {
            return previous;
          }
          return { projectId, data: null };
        });
        toastApiError(error, errorTitle);
      },
    );
  }, [errorTitle, load, projectId]);

  useEffect(() => {
    activeProject.current = projectId;
    void refresh();
    return () => {
      activeProject.current = null;
      pending.current?.abort();
    };
  }, [projectId, refresh]);
  useResourceInvalidation(area, refresh);

  const replace = useCallback((data: T) => {
    if (projectId !== null && activeProject.current === projectId) {
      pending.current?.abort();
      setResult({ projectId, data });
    }
  }, [projectId]);

  return {
    data: result?.projectId === projectId ? result.data : null,
    loading: projectId !== null && result?.projectId !== projectId,
    refresh,
    replace,
  };
}
