export const chargeStates = [
  { value: "FROZEN_UNKNOWN_CHARGE", label: "扣费待确认" },
  { value: "ACCEPTED", label: "已受理" },
  { value: "SUBMITTING", label: "提交中" },
  { value: "RESERVED", label: "已预占" },
  { value: "SETTLED", label: "已核销" },
  { value: "RELEASED", label: "已释放" },
  { value: "ALL", label: "全部状态" },
];

export function chargeQuery(status: string, targetKey: string, beforeId?: number) {
  const query = new URLSearchParams();
  if (status !== "ALL") {
    query.set("status", status);
  }
  if (targetKey.trim()) {
    query.set("targetKey", targetKey.trim());
  }
  if (beforeId !== undefined) {
    query.set("beforeId", String(beforeId));
  }
  return query.toString();
}

export function canReconcile(roles: string[] | undefined, status: string, reviewedBy?: number | null) {
  return Boolean(roles?.includes("admin")) && (["FROZEN_UNKNOWN_CHARGE", "ACCEPTED"].includes(status)
    || status === "SETTLED" && reviewedBy === null);
}

export interface Bill {
  externalBillingId: string;
  actualUnits: number;
  terminalState: "CHARGED" | "CANCELLED_ZERO" | "FAILED_ZERO" | "REFUNDED";
}

export function receipt(external: string, amount: string, evidence: string, note: string, terminal: Bill["terminalState"]) {
  const externalBillingId = external.trim();
  if (!externalBillingId || externalBillingId.length > 191) {
    throw new Error("请填写有效的外部账单号");
  }
  const charged = terminal === "CHARGED";
  if (!/^[0-9]+$/.test(amount) || Number(amount) > 2147483647 || charged !== (Number(amount) > 0)) {
    throw new Error(charged ? "实扣单元须为正整数" : "释放预占前，请确认实扣为 0");
  }
  if (!evidence.trim() || !note.trim()) {
    throw new Error("请填写账单凭据和核销备注");
  }
  return {
    bill: { externalBillingId, actualUnits: Number(amount), terminalState: terminal },
    evidence: evidence.trim(),
    note: note.trim(),
  };
}

export function chargeError(error: unknown, action: string) {
  return error instanceof Error && error.message ? error.message : action + "失败，请稍后重试";
}
