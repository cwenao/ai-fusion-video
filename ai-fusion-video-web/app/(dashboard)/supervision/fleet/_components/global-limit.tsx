import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { fleetApi, type Pool } from "@/lib/api/supervision-fleet";
import { toastApiError } from "@/lib/api/toast-api-error";
import { BudgetLine } from "./risk-queue";

export function GlobalLimit({ value, reload }: { value: Pool; reload: () => Promise<void> }) {
  const [busy, setBusy] = useState(false);
  return <form className="flex min-w-0 flex-col gap-3 p-1" onSubmit={async event => {
    event.preventDefault();
    const limit = Number(new FormData(event.currentTarget).get("limit"));
    setBusy(true);
    try {
      await fleetApi.budget(limit);
      await reload();
    } catch (error) {
      toastApiError(error, "全局预算保存失败");
    } finally {
      setBusy(false);
    }
  }}>
    <h2 className="text-lg font-semibold">全局预算</h2>
    <BudgetLine pool={value} />
    <label className="flex min-w-0 flex-col gap-2 text-sm">上限点数（设为 0 将停单）
      <Input type="number" name="limit" min={0} max={Number.MAX_SAFE_INTEGER} required disabled={busy}
        key={value.maxUnits} defaultValue={value.maxUnits ?? ""} />
    </label>
    <Button type="submit" disabled={busy}>保存上限</Button>
  </form>;
}
