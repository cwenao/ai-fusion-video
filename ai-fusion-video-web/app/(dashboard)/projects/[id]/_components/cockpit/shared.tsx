import { useState, type ReactNode } from "react";
import axios from "axios";
import { getApiErrorMessage, getApiErrorStatus } from "@/lib/api/api-error";
import { approvalDifference } from "@/lib/approval-evidence";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { DialogScrollBody } from "@/components/shared/dialog-scroll-body";
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";

export const panel = "flex min-w-0 flex-col gap-4 rounded-xl border border-border/30 bg-card p-4";
export const field = "flex min-w-0 flex-col gap-2 text-sm";
export const actions = "flex flex-wrap items-center gap-2";
export const heading = "text-base font-semibold";
export const hint = "text-sm text-muted-foreground";

export function problem(error: unknown) {
  const status = getApiErrorStatus(error);
  let cause = error;
  while (cause instanceof Error && !axios.isAxiosError(cause)) {
    cause = cause.cause;
  }
  const code = axios.isAxiosError(cause) ? cause.response?.data?.data?.errorCode : null;
  if (status === 503 && code === "EVIDENCE_SIGNER_UNAVAILABLE") {
    return "503 · 导出签署密钥未配置或不可用，请联系管理员。";
  }
  return (status ? status + " · " : "") + (approvalDifference(error) ?? getApiErrorMessage(error));
}

export function useTask() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  async function run(work: () => Promise<void>) {
    setError("");
    setBusy(true);
    try {
      await work();
    } catch (e) {
      setError(problem(e));
    } finally {
      setBusy(false);
    }
  }
  return {
    busy,
    run,
    error,
    errorNode: error && (
      <p role="alert" className="break-words text-sm text-destructive">
        {error}
      </p>
    ),
  };
}

export function Modal({
  title,
  description,
  close,
  busy,
  children,
}: {
  title: string;
  description: string;
  close: () => void;
  busy: boolean;
  children: ReactNode;
}) {
  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open && !busy) {
          close();
        }
      }}
    >
      <DialogContent className="flex max-h-[calc(100vh-2rem)] flex-col overflow-hidden sm:max-w-3xl">
        <DialogHeader className="shrink-0">
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription>{description}</DialogDescription>
        </DialogHeader>
        <DialogScrollBody className="flex flex-col gap-4">{children}</DialogScrollBody>
      </DialogContent>
    </Dialog>
  );
}

export function Picker({
  title,
  value,
  items,
  change,
}: {
  title: string;
  value: string;
  items: { value: string; label: string }[];
  change: (value: string) => void;
}) {
  return (
    <Select
      items={items}
      value={value}
      onValueChange={(v) => {
        if (v !== null) {
          change(v);
        }
      }}
    >
      <SelectTrigger aria-label={title} className="w-full text-sm">
        <SelectValue placeholder={title} />
      </SelectTrigger>
      <SelectContent className="text-sm">
        <SelectGroup>
          {items.map((item) => (
            <SelectItem className="text-sm" key={item.value} value={item.value}>
              {item.label}
            </SelectItem>
          ))}
        </SelectGroup>
      </SelectContent>
    </Select>
  );
}

export function downloadJson(name: string, data: unknown) {
  const a = document.createElement("a");
  a.download = name + ".json";
  a.href = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: "application/json" }));
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}
