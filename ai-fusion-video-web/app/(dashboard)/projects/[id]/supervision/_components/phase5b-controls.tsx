"use client";

import { useEffect, useState } from "react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { supervisionPhase5bApi, type Overview } from "@/lib/api/supervision-phase5b";
import { toastApiError } from "@/lib/api/toast-api-error";

export function StudioPicker<T extends string | number>({ value, items, onChange, label, disabled }: {
  value: T | null;
  items: { label: string; value: T }[];
  onChange: (item: T) => void;
  label: string;
  disabled?: boolean;
}) {
  return (
    <Select
      items={items}
      value={value}
      disabled={disabled}
      onValueChange={(next) => {
        if (next !== null) {
          onChange(next);
        }
      }}
    >
      <SelectTrigger aria-label={label} className="w-full">
        <SelectValue placeholder={label} />
      </SelectTrigger>
      <SelectContent>
        <SelectGroup>
          {items.map((item) => <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>)}
        </SelectGroup>
      </SelectContent>
    </Select>
  );
}

export function useStudioOverview(projectId: number, withEpisode = false, initialEpisode?: number, snapshot?: Overview) {
  const [data, setData] = useState<Overview>();
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [episode, setEpisode] = useState(initialEpisode);
  const [version, setVersion] = useState(0);
  useEffect(() => {
    if (snapshot) {
      return;
    }
    const controller = new AbortController();
    const { signal } = controller;
    const load = async () => {
      const result = await supervisionPhase5bApi.overview(projectId, episode, signal);
      if (!signal.aborted) {
        if (withEpisode && episode === undefined && result.episodes.length) {
          setEpisode(result.episodes[0].id);
        } else {
          setData(result);
        }
      }
    };
    void load().catch((error) => {
      if (!signal.aborted) {
        setFailed(true);
        toastApiError(error);
      }
    });
    return () => controller.abort();
  }, [projectId, episode, version, withEpisode, snapshot]);

  function reload(next = episode) {
    setFailed(false);
    setData(undefined);
    setEpisode(next);
    setVersion((v) => v + 1);
  }

  async function run(action: () => Promise<unknown>, success: string) {
    setBusy(true);
    try {
      await action();
      toast.success(success);
      reload();
    } catch (error) {
      toastApiError(error);
    } finally {
      setBusy(false);
    }
  }

  const status = failed
    ? <Button variant="outline" onClick={() => reload()}>加载失败，重试</Button>
    : <span role="status" className="text-sm text-muted-foreground">正在读取项目…</span>;
  return { data: snapshot ?? data, episode, busy, run, reload, status };
}
