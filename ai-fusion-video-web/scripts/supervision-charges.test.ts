import assert from "node:assert/strict";
import test from "node:test";
import type * as Charges from "../lib/supervision-charges";

const desk = await import(new URL("../lib/supervision-charges.ts", import.meta.url).href) as typeof Charges;

test("筛选保留目标和游标，不把全部状态发给后端", () => {
  const query = new URLSearchParams(desk.chargeQuery("FROZEN_UNKNOWN_CHARGE", "  shot:5&6 ", 54));
  assert.deepEqual(Object.fromEntries(query), { status: "FROZEN_UNKNOWN_CHARGE", targetKey: "shot:5&6", beforeId: "54" });
  assert.equal(desk.chargeQuery("ALL", "  "), "");
});

test("核销与释放的金额、凭据和终态必须一致", () => {
  assert.deepEqual(desk.receipt(" 号单 ", "8", "凭据 ", " 核对", "CHARGED"), {
    bill: { externalBillingId: "号单", actualUnits: 8, terminalState: "CHARGED" }, evidence: "凭据", note: "核对",
  });
  assert.equal(desk.receipt("1", "0", "凭据", "核对", "FAILED_ZERO").bill.actualUnits, 0);
  for (const value of ["", "0", "1.2", "1e2", "-1", "2147483648"]) {
    assert.throws(() => desk.receipt("1", value, "凭据", "核对", "CHARGED"), /正整数/);
  }
  assert.throws(() => desk.receipt("1", "2", "凭据", "核对", "REFUNDED"), /实扣为 0/);
  assert.throws(() => desk.receipt("1", "0", " ", "核对", "CANCELLED_ZERO"), /凭据/);
});

test("未登录、项目经理和已核销订单不显示核销操作", () => {
  assert.equal(desk.canReconcile(undefined, "ACCEPTED"), false);
  assert.equal(desk.canReconcile(["manager"], "FROZEN_UNKNOWN_CHARGE"), false);
  assert.equal(desk.canReconcile(["admin"], "FROZEN_UNKNOWN_CHARGE"), true);
  assert.equal(desk.canReconcile(["admin"], "SETTLED", null), true);
  assert.equal(desk.canReconcile(["manager"], "SETTLED", null), false);
  assert.equal(desk.canReconcile(["admin"], "SETTLED", 17), false);
  assert.equal(desk.canReconcile(["admin"], "SUBMITTING"), false);
});

test("查单失败提示保留可操作原因，不展示原始响应", () => {
  assert.equal(desk.chargeError(new Error("账单号已关联其他订单"), "核销"), "账单号已关联其他订单");
  assert.equal(desk.chargeError({ response: "原始报错" }, "重查"), "重查失败，请稍后重试");
});
