import { test } from "node:test";
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { score } from "./score_blind_eval.mjs";
import { verify } from "./verify_commercial_ledger.mjs";

function ballots() {
  const rows = [];
  for (let i = 0; i < 10; i++) {
    for (const arm of ["AI", "BASE"]) {
      for (const directorId of ["甲", "乙", "丙"]) {
        rows.push({ pairId: String(i), directorId, arm, deliverable: arm === "AI" && i === 0 ? 0 : 1,
          visual: arm === "AI" && i < 2 ? 3 : 4, audio: 4, performance: 4, continuity: 4 });
      }
    }
  }
  return rows;
}

function ledger() {
  return Array.from({ length: 100 }, (_, i) => ({
    businessIntentKey: "单," + i, route: ["IMAGE", "VIDEO", "TTS_PRIMARY", "TTS_BACKUP"][i % 4],
    externalBillingId: "发票" + i, status: "SETTLED", auditId: "审计" + i,
    estimated: i % 2 ? 90 : 110, actual: 100, debitCount: 1, terminalState: "CHARGED",
  }));
}

test("盲评按组计票，整对重采样可复现，两个等号均放行", () => {
  const rows = ballots();
  const result = score(rows);
  assert.equal(result.result, "PASS");
  assert.equal(result.rate, 0.9);
  assert.equal(result.quality.visual.difference, -0.2);
  assert.deepEqual(result.quality.audio.ci95, [0, 0]);
  assert.ok(result.ci95[0] < result.rate && result.ci95[1] > result.rate);
  assert.deepEqual(score(rows.reverse()), result);
});

test("任一维度超降幅或少一张通过票即失败", () => {
  const rows = ballots();
  rows[12].visual = 3;
  assert.equal(score(rows).result, "FAIL");
  rows[12].visual = 4;
  rows[12].deliverable = 0;
  assert.equal(score(rows).result, "FAIL");
});

test("拒绝重复、缺票、换评委、空值和越界分", () => {
  const rows = ballots();
  assert.throws(() => score([...rows, rows[0]]));
  assert.throws(() => score(rows.slice(1)));
  for (const change of [{ directorId: "丁" }, { performance: "" }, { audio: 6 }, { deliverable: -1 }]) {
    assert.throws(() => score([{ ...rows[0], ...change }, ...rows.slice(1)]));
  }
});

test("逐笔绝对值避免正负抵消，误差正好 10% 可过，超一单位不可过", () => {
  const rows = ledger();
  assert.equal(verify(rows).result, "PASS");
  assert.equal(verify(rows).total.absolute, "1000");
  rows[0].estimated++;
  assert.equal(verify(rows).result, "FAIL");
});

test("少单、重复扣款、未知状态、缺审计、伪零扣、缺通道与零分母均拒止", () => {
  const rows = ledger();
  assert.equal(verify(rows.slice(1)).result, "FAIL");
  for (const change of [{ businessIntentKey: "单,1" }, { externalBillingId: "发票1" }, { debitCount: 2 },
    { status: "FROZEN_UNKNOWN_CHARGE" }, { auditId: "" }, { terminalState: "FAILED_ZERO" }]) {
    assert.equal(verify([{ ...rows[0], ...change }, ...rows.slice(1)]).result, "FAIL");
  }
  assert.equal(verify(rows.map(row => ({ ...row, route: "VIDEO" }))).result, "FAIL");
  assert.equal(verify(rows.map(row => ({ ...row, estimated: 0, actual: 0, debitCount: 0,
    terminalState: "FAILED_ZERO" }))).result, "FAIL");
  for (const invalid of [null, false, -1, 1.1, "01", "1e3", "", 2 ** 53]) {
    assert.throws(() => verify([{ ...rows[0], actual: invalid }, ...rows.slice(1)]));
  }
});

test("命令行读取 JSONL、JSON 和含引号逗号换行的 CSV，并区分失败与无效输入", t => {
  const base = fileURLToPath(new URL("../.local/verification/20261229-wave73c/", import.meta.url));
  mkdirSync(base, { recursive: true });
  const folder = mkdtempSync(base + "/samples-");
  t.after(() => {
    rmSync(folder, { recursive: true });
  });
  for (const [name, rows, ext] of [["score_blind_eval", ballots(), "jsonl"], ["verify_commercial_ledger", ledger(), "json"]]) {
    const script = fileURLToPath(new URL("./" + name + ".mjs", import.meta.url));
    const file = folder + "/input." + ext;
    writeFileSync(file, ext === "json" ? JSON.stringify(rows) : rows.map(row => JSON.stringify(row)).join("\n"));
    const run = input => JSON.parse(execFileSync(process.execPath, [script, input], { encoding: "utf8" }));
    const expected = run(file);
    assert.equal(expected.result, "PASS");
    const csv = folder + "/input.csv";
    const header = Object.keys(rows[0]).join(",") + ",comment\r\n";
    const values = rows.map(row => Object.values(row).map(value => '"' + value + '"').join(",") + ',"两行\n""注释"""');
    writeFileSync(csv, "\uFEFF" + header + values.join("\r\n"));
    assert.deepEqual(run(csv), expected);
    writeFileSync(csv, header + values.slice(6).join("\r\n"));
    assert.equal(spawnSync(process.execPath, [script, csv]).status, 1);
    writeFileSync(csv, 'name,name\n"未闭合');
    assert.equal(spawnSync(process.execPath, [script, csv]).status, 2);
  }
});
