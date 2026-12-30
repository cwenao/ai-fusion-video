"use client";

import { useCallback, useEffect, useRef } from "react";
import { supervisionPhase3aApi } from "@/lib/api/supervision-phase3a";

type RenderKind = "ANIMATIC_2D" | "ROUGH_CUT" | "MASTER" | "TABLE_READ";

export function useRenderStatus(projectId: number) {
  const requests = useRef(new Set<AbortController>());
  useEffect(() => {
    const current = requests.current;
    return () => {
      for (const request of current) {
        request.abort();
      }
      current.clear();
    };
  }, [projectId]);

  return useCallback(async (kind: RenderKind, id: number) => {
    const request = new AbortController();
    requests.current.add(request);
    try {
      while (!request.signal.aborted) {
        await new Promise((resolve) => setTimeout(resolve, 1500));
        const job = await supervisionPhase3aApi.renderStatus(projectId, kind, id, request.signal);
        if (job.status === "FAILED" || job.status === "COMPLETED") {
          return job;
        }
      }
    } catch (error) {
      if (!request.signal.aborted) {
        throw error;
      }
    } finally {
      requests.current.delete(request);
    }
  }, [projectId]);
}
