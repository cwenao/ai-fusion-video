"use client";

import { useCallback, useEffect, useState, type ComponentProps } from "react";
import { RefreshCw } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue,
} from "@/components/ui/select";
import { supervisionPhase5aApi, type Overview } from "@/lib/api/supervision-phase5a";
import { toastApiError } from "@/lib/api/toast-api-error";

export function Field({ label, ...props }: { label: string } & ComponentProps<"input">) {
  return (
    <label className="flex min-w-0 flex-col gap-2 text-sm">
      {label}
      <Input required {...props} className="user-invalid:border-destructive" />
    </label>
  );
}

export function Choice<T extends string>({ name, label, options, initial, onChange }: {
  name: string;
  label: string;
  options: Record<T, string>;
  initial: NoInfer<T>;
  onChange?: (value: T) => void;
}) {
  const items = (Object.keys(options) as T[]).map((value) => ({ value, label: options[value] }));
  return (
    <div className="flex min-w-0 flex-col gap-2 text-sm">
      {label}
      <Select items={items} name={name} defaultValue={initial} onValueChange={(value) => {
        if (value !== null) {
          onChange?.(value as T);
        }
      }}>
        <SelectTrigger className="w-full" aria-label={label}>
          <SelectValue placeholder="请选择" />
        </SelectTrigger>
        <SelectContent>
          <SelectGroup>
            {items.map((item) => <SelectItem key={item.value} value={item.value}>{item.label}</SelectItem>)}
          </SelectGroup>
        </SelectContent>
      </Select>
    </div>
  );
}

export function usePhase5a(projectId: number) {
  const [data, setData] = useState<Overview>();
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const refresh = useCallback(async () => {
    try {
      setData(await supervisionPhase5aApi.overview(projectId));
      setFailed(false);
    } catch (error) {
      setFailed(true);
      toastApiError(error, "加载监督记录失败");
    }
  }, [projectId]);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  async function run(action: () => Promise<void>) {
    setBusy(true);
    try {
      await action();
      await refresh();
    } catch (error) {
      toastApiError(error, "请核对输入与项目权限");
    } finally {
      setBusy(false);
    }
  }

  const reload = (
    <div className="flex items-center gap-2 text-xs text-muted-foreground" role="status">
      {failed ? "记录加载失败" : !data ? "加载中…" : null}
      <Button variant="ghost" type="button" disabled={busy} onClick={refresh}>
        <RefreshCw />刷新
      </Button>
    </div>
  );
  return { data, busy, run, reload };
}

export function formValues(form: HTMLFormElement) {
  const data = new FormData(form);
  const value = (key: string) => String(data.get(key) ?? "").trim();
  const number = (key: string) => {
    const raw = value(key);
    if (!raw || !Number.isFinite(Number(raw))) {
      throw new Error("请检查数值输入");
    }
    return Number(raw);
  };
  return { value, number, optional: (key: string) => value(key) ? number(key) : null };
}
