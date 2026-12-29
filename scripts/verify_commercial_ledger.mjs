import { identifier, integer, main, requireData } from "./benchmark_input.mjs";

const routes = ["IMAGE", "VIDEO", "TTS_PRIMARY", "TTS_BACKUP"];

function totals() {
  return { count: 0, estimated: 0n, actual: 0n, absolute: 0n };
}

function summary(group) {
  return { count: group.count, estimated: String(group.estimated), actual: String(group.actual),
    absolute: String(group.absolute), errorPercent: group.actual === 0n ? null :
      Number(group.absolute * 10000000000n / group.actual) / 1e8 };
}

export function verify(rows) {
  requireData(Array.isArray(rows) && rows.length > 0, "账单不能为空");
  const groups = Object.fromEntries(routes.map(key => [key, totals()]));
  const total = totals();
  const intents = new Set();
  const invoices = new Set();
  const reasons = new Set();
  for (const row of rows) {
    requireData(routes.includes(row.route), "通道不属于本次复核范围");
    const key = identifier(row.businessIntentKey, "businessIntentKey");
    const invoice = identifier(row.externalBillingId, "externalBillingId");
    const estimate = BigInt(integer(row.estimated, "estimated"));
    const actual = BigInt(integer(row.actual, "actual"));
    const count = integer(row.debitCount, "debitCount");
    if (intents.has(key) || invoices.has(invoice) || count > 1) {
      reasons.add("重复意图、重复单号或重复扣款");
    }
    if (row.status !== "SETTLED" || typeof row.auditId !== "string" || !row.auditId.trim()) {
      reasons.add("存在未核销订单");
    }
    if (actual > 0n ? count !== 1 || row.terminalState !== "CHARGED"
      : count !== 0 || !["CANCELLED_ZERO", "FAILED_ZERO", "REFUNDED"].includes(row.terminalState)) {
      reasons.add("终态、净扣款次数和金额不符");
    }
    intents.add(key);
    invoices.add(invoice);
    for (const group of [total, groups[row.route]]) {
      group.count++;
      group.estimated += estimate;
      group.actual += actual;
      group.absolute += estimate > actual ? estimate - actual : actual - estimate;
    }
  }
  if (intents.size < 100 || routes.some(key => !groups[key].count)) {
    reasons.add("不足百单或通道未覆盖");
  }
  if (!total.actual || total.absolute * 10n > total.actual) {
    reasons.add("总实扣为零或绝对误差率超过 10%");
  }
  return { result: reasons.size ? "FAIL" : "PASS", reasons: [...reasons], uniqueIntents: intents.size,
    total: summary(total), groups: Object.fromEntries(routes.map(key => [key, summary(groups[key])])) };
}

main(import.meta.url, verify);
