"use client";

import { useCallback, useEffect, useState } from "react";
import { Loader2, RefreshCw, Terminal } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Dialog, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DialogContent } from "@/components/shared/dialog-content";
import { localAgentApi, type CodexDiscovery } from "@/lib/api/local-agent";

interface LocalAgentDialogProps {
  configuredId: number | undefined;
  onClose: () => void;
  onLocate: (id: number) => void;
  onAdded: (id: number) => Promise<void>;
}

export function LocalAgentDialog({ configuredId, onClose, onLocate, onAdded }: LocalAgentDialogProps) {
  const [discovery, setDiscovery] = useState<CodexDiscovery | null>(null);
  const [reading, setReading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const status = discovery?.status === "ready" && configuredId !== undefined
    ? "已添加到文本模型"
    : discovery?.message;

  const discover = useCallback(async (signal?: AbortSignal) => {
    try {
      const result = await localAgentApi.discoverCodex(signal);
      if (!signal?.aborted) {
        setDiscovery(result);
      }
    } catch (failure) {
      if (!signal?.aborted) {
        setError(failure instanceof Error ? failure.message : "检测失败，请重试");
      }
    } finally {
      if (!signal?.aborted) {
        setReading(false);
      }
    }
  }, []);

  useEffect(() => {
    const request = new AbortController();
    void discover(request.signal);
    return () => request.abort();
  }, [discover]);

  const refresh = () => {
    setDiscovery(null);
    setError(null);
    setReading(true);
    void discover();
  };

  const addCodex = async () => {
    setSaving(true);
    setError(null);
    try {
      const result = await localAgentApi.addCodex();
      await onAdded(result.apiConfigId);
      toast.success(result.createdModels > 0 ? "已添加本地 Codex" : "本地 Codex 已添加");
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "添加失败，请重试");
      setSaving(false);
    }
  };

  return (
    <Dialog open onOpenChange={(open) => {
      if (!open && !saving) {
        onClose();
      }
    }}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>发现本地 Agent</DialogTitle>
          <DialogDescription>检测融光后端运行环境中的 Codex CLI。</DialogDescription>
        </DialogHeader>

        <div className="flex items-start gap-3 rounded-lg border border-border/20 bg-background/70 p-3">
          <Terminal className="mt-0.5 size-4 shrink-0 text-muted-foreground" aria-hidden />
          <div className="flex min-w-0 flex-col gap-1">
            <div className="flex flex-wrap items-baseline gap-2">
              <p className="text-sm font-medium">Codex</p>
              {discovery?.version && <span className="text-xs text-muted-foreground">v{discovery.version}</span>}
            </div>
            {(reading || status) && (
              <p className="text-sm text-muted-foreground" role="status">
                {reading ? "正在检测…" : status}
              </p>
            )}
          </div>
        </div>

        {error && <p className="text-sm text-destructive" role="alert">{error}</p>}

        <DialogFooter>
          <Button type="button" variant="outline" onClick={refresh} disabled={reading || saving}>
            <RefreshCw />
            重新检测
          </Button>
          {configuredId !== undefined ? (
            <Button type="button" onClick={() => onLocate(configuredId)}>查看配置</Button>
          ) : (
            <Button type="button" onClick={() => void addCodex()} disabled={discovery?.status !== "ready" || saving}>
              {saving && <Loader2 className="animate-spin motion-reduce:animate-none" />}
              {saving ? "正在添加…" : "添加到模型"}
            </Button>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
