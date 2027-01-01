#!/usr/bin/env node
import { readFileSync, writeFileSync } from "node:fs";
import { parseArgs } from "node:util";
import { createHash } from "node:crypto";
import { strict as assert } from "node:assert";

const minute = 60_000;
const units = (n) => Number.isSafeInteger(n) && n >= 0;
const positive = (n) => units(n) && n > 0;
const list = (x) => (Array.isArray(x) ? x : []);
const sum = (rows, key) => rows.reduce((total, row) => total + row[key], 0);
const hash = (data) => createHash("sha256").update(data).digest("hex");
const digestKey = (hex) => Buffer.from(hex, "hex").toString("base64url");
const accrued = "ACCRUED_PENDING_RECONCILE";

function micros(value) {
  if (typeof value !== "string" || !/^\d{4}-\d\d-\d\d[T ]\d\d:\d\d:\d\d(?:\.\d{1,9})?Z?$/.test(value)) {
    return NaN;
  }
  const fraction = value.split(".")[1]?.replace("Z", "") ?? "";
  const base = value.split(".")[0].replace(" ", "T").replace(/Z?$/, "Z");
  return Date.parse(base) * 1000 + Number(fraction.padEnd(6, "0").slice(0, 6));
}

function replay(events, episodes, check) {
  const active = new Map();
  const blind = new Map();
  const reviews = new Map();
  const times = new Map();
  let external = 0;
  let lastId = 0;
  let lastTime;
  const first = micros(events[0]?.createdAt);
  const project = events[0]?.projectId;
  check("审计链存在", positive(project) && events.length > 0);
  for (const event of events) {
    const { actorId: actor, subjectId: ep, operation: op, id } = event;
    const time = micros(event.createdAt);
    check(
      "事件顺序与项目 #" + id,
      positive(id) &&
        id > lastId &&
        event.projectId === project &&
        Number.isFinite(time) &&
        time >= (lastTime ?? first),
    );
    lastTime = time;
    lastId = id;
    if (op === "EXTERNAL_MCP") {
      external++;
    }
    if (typeof op !== "string" || !op.length) {
      check("事件类型 #" + id, false);
      continue;
    }
    if (!/^(ACTIVE|BLIND)_/.test(op)) {
      continue;
    }
    check("计时主体 #" + id, positive(actor) && episodes.has(ep));
    if (op === "ACTIVE_START") {
      check("单人计时 #" + id, !active.has(actor));
      active.set(actor, { ep, time });
    } else if (op === "ACTIVE_STOP") {
      const start = active.get(actor);
      check("计时配对 #" + id, start?.ep === ep);
      if (start) {
        times.set(ep, (times.get(ep) ?? 0) + Math.floor((time - start.time) / 1000));
      }
      active.delete(actor);
    } else {
      const match = /^BLIND_(START|SIGN|ABORT)_([A-Za-z0-9_-]{43})$/.exec(op);
      if (!match) {
        check("盲审操作 #" + id, false);
        continue;
      }
      const [, action, key] = match;
      if (action === "START") {
        check("无并发盲审 #" + id, !blind.has(actor));
        blind.set(actor, { ep, key, time });
      } else {
        const start = blind.get(actor);
        check("同人同集同版盲审 #" + id, start?.ep === ep && start?.key === key);
        blind.delete(actor);
        if (action === "SIGN" && start) {
          reviews.set(ep, { actor, key, time, elapsed: Math.floor((time - start.time) / 1000) });
        } else {
          reviews.delete(ep);
        }
      }
    }
  }
  check("计时与盲审均已结束", !active.size && !blind.size);
  return { times, reviews, external, wall: Math.floor((lastTime - first) / 1000), project };
}

function reconcile(b, check) {
  const wallets = list(b.wallets);
  const marks = b.watermark ?? {};
  check("十集独立钱包", wallets.length === 10 && new Set(wallets.map((w) => w.episodeNumber)).size === 10);
  for (const w of wallets) {
    check(
      "子钱包 #" + w.episodeNumber,
      positive(w.episodeNumber) &&
        [w.allocated, w.remaining, w.spent, w.settled, w.accrued].every(units) &&
        w.allocated === w.spent + w.remaining &&
        w.settled <= w.spent,
    );
  }
  check(
    "子钱包求和",
    ["allocated", "spent", "remaining"].every((k) => units(b[k]) && b[k] === sum(wallets, k)),
  );
  check(
    "项目配额守恒",
    b.conserved === true &&
      units(b.projectLimit) &&
      units(b.unbucketedSpent) &&
      b.allocated + b.unbucketedSpent <= b.projectLimit &&
      b.spent + b.remaining === b.allocated,
  );
  const outsideSettled = marks.SETTLED - sum(wallets, "settled");
  const outsideAccrued = marks[accrued] - sum(wallets, "accrued");
  // 预占未冲销前计入消耗，应计金额不是已结算金额。
  check(
    "双轨账单",
    units(marks.SETTLED) &&
      units(marks[accrued]) &&
      units(outsideSettled) &&
      units(outsideAccrued) &&
      outsideSettled <= b.unbucketedSpent &&
      (b.unbucketedSpent !== 0 || outsideAccrued === 0),
  );
  return { ...b, outsideSettled, outsideAccrued };
}

function inspect(a, sourceHash) {
  const failures = [];
  function check(label, pass) {
    if (!pass) {
      failures.push(label);
    }
  }
  const rows = list(a.episodes);
  const ids = new Set(rows.map((e) => e.episodeId));
  const chain = list(a.chain);
  const trace = replay(chain, ids, check);
  const t = a.timing ?? {};
  const proofs = new Set();
  const jobs = new Set();
  const checklist = rows.map(({ episodeId: id, timing, review: r }) => {
    const time = trace.times.get(id);
    check(
      "单集 ≤30 分钟 #" + id,
      positive(id) && units(time) && time === timing?.activeMs && time <= 30 * minute,
    );
    const sign = trace.reviews.get(id);
    const verified = !!(
      sign &&
      r?.status === "VERIFIED" &&
      r.qcPassed === true &&
      positive(r.jobId) &&
      typeof r.mediaId === "string" &&
      r.mediaId.trim() &&
      positive(r.durationMs) &&
      sign.elapsed >= r.durationMs &&
      /^[a-f0-9]{64}$/.test(r.digest) &&
      sign.key === digestKey(r.digest) &&
      sign.actor === r.reviewer &&
      sign.time === micros(r.signedAt) &&
      !proofs.has(r.digest) &&
      !jobs.has(r.jobId)
    );
    proofs.add(r?.digest);
    jobs.add(r?.jobId);
    check("原速盲审 #" + id, verified);
    return {
      episodeId: id,
      activeMs: timing?.activeMs,
      measuredMs: time ?? null,
      review: r,
      elapsedMs: sign?.elapsed ?? null,
      verified,
    };
  });
  const reviewed = checklist.filter((e) => e.verified).length;
  const active = [...trace.times.values()].reduce((x, y) => x + y, 0);
  check(
    "十集逐集通过",
    rows.length === 10 &&
      ids.size === 10 &&
      reviewed === 10 &&
      a.reviewed === 10 &&
      a.allTenReviewed === true,
  );
  check("全季活跃 ≤300 分钟", units(t.activeMs) && active === t.activeMs && active <= 300 * minute);
  check(
    "总历时 ≤480 分钟",
    units(t.wallClockMs) && t.wallClockMs === trace.wall && trace.wall <= 480 * minute,
  );
  check(
    "外部 MCP ≤80 次",
    units(a.externalMcpCalls) && a.externalMcpCalls === trace.external && trace.external <= 80,
  );
  const m = a.modality ?? {};
  check("未核验镜头为零", m.unverifiedShots === 0);
  const seconds = m.cloudVideoSeconds + m.bTier25dSeconds;
  for (const name of ["cloudVideo", "bTier25d"]) {
    const duration = m[name + "Seconds"],
      ratio = m[name + "Ratio"],
      shots = m[name + "Shots"];
    check(
      name + " 时长与占比",
      units(shots) &&
        Number.isFinite(duration) &&
        duration >= 0 &&
        (shots === 0) === (duration === 0) &&
        Number.isFinite(ratio) &&
        seconds > 0 &&
        Math.abs(ratio - duration / seconds) < 1e-9,
    );
  }
  const billing = reconcile(a.billing ?? {}, check);
  return {
    status: failures.length ? "FAIL" : "PASS",
    failures,
    sourceHash,
    projectId: trace.project,
    timing: t,
    measured: { activeMs: active, wallClockMs: trace.wall, externalMcpCalls: trace.external },
    externalMcpCalls: a.externalMcpCalls,
    reviewed,
    checklist,
    modality: m,
    billing,
  };
}

function markdown(r) {
  const m = r.modality;
  const mark = r.billing.watermark;
  return [
    "# 十集独立审计 · " + r.status,
    "",
    "源文件 SHA-256 " + r.sourceHash,
    "",
    "按事件链核对签署人、原版摘要及起止间隔。回执不包含播放器逐帧轨迹。",
    "",
    "全季活跃 " +
      (r.timing.activeMs ?? "—") +
      " ms（≤300 分钟），历时 " +
      (r.timing.wallClockMs ?? "—") +
      " ms（≤480 分钟）",
    "外部 MCP " + (r.externalMcpCalls ?? "—") + " / 80，盲审 " + r.reviewed + " / 10",
    "",
    "| 集 ID | 活跃毫秒（≤30 分钟） | 复算毫秒 | 原速盲审毫秒 | 质检 | 盲审 | 版本摘要 |",
    "|---|---|---|---|---|---|---|",
    ...r.checklist.map(
      (e) =>
        "| " +
        [
          e.episodeId,
          e.activeMs,
          e.measuredMs,
          e.elapsedMs,
          e.review?.qcPassed,
          e.verified ? "VERIFIED" : "FAIL",
          e.review?.digest,
        ]
          .map((x) => x ?? "—")
          .join(" | ") +
        " |",
    ),
    "",
    "纯云视频 " +
      (m.cloudVideoRatio ?? "—") +
      " · " +
      m.cloudVideoShots +
      " 镜 / " +
      m.cloudVideoSeconds +
      " 秒",
    "B 档 2.5D " +
      (m.bTier25dRatio ?? "—") +
      " · " +
      m.bTier25dShots +
      " 镜 / " +
      m.bTier25dSeconds +
      " 秒，未核验 " +
      m.unverifiedShots +
      " 镜",
    "",
    "SETTLED " + (mark?.SETTLED ?? "—") + "，ACCRUED_PENDING_RECONCILE " + (mark?.[accrued] ?? "—"),
    "子钱包已用 " + r.billing.spent + " / " + r.billing.allocated + "，剩余 " + r.billing.remaining,
    "",
    ...r.failures.map((s) => "- 未通过 · " + s),
    "",
  ].join("\n");
}

function fixture() {
  const episodes = [],
    chain = [],
    wallets = [];
  let time = Date.UTC(2026, 0, 1);
  const stamp = () => new Date(time).toISOString();
  for (let n = 1; n <= 10; n++) {
    const digest = hash("episode-" + n);
    const key = digestKey(digest);
    function append(operation) {
      chain.push({
        id: chain.length + 1,
        subjectId: n,
        projectId: 1,
        actorId: 1,
        createdAt: stamp(),
        operation,
      });
    }
    append("ACTIVE_START");
    append("BLIND_START_" + key);
    time += 30 * minute;
    append("BLIND_SIGN_" + key);
    append("ACTIVE_STOP");
    episodes.push({
      episodeId: n,
      timing: { activeMs: 30 * minute },
      review: {
        status: "VERIFIED",
        jobId: n,
        mediaId: "video-" + n,
        durationMs: 120000,
        qcPassed: true,
        digest,
        reviewer: 1,
        signedAt: stamp(),
      },
    });
    wallets.push({ episodeNumber: n, allocated: 100, spent: 60, remaining: 40, settled: 40, accrued: 20 });
  }
  return {
    episodes,
    chain,
    externalMcpCalls: 0,
    reviewed: 10,
    allTenReviewed: true,
    timing: { activeMs: 300 * minute, wallClockMs: 300 * minute },
    modality: {
      cloudVideoShots: 8,
      bTier25dShots: 2,
      cloudVideoSeconds: 80,
      bTier25dSeconds: 20,
      cloudVideoRatio: 0.8,
      bTier25dRatio: 0.2,
      unverifiedShots: 0,
    },
    billing: {
      wallets,
      allocated: 1000,
      spent: 600,
      remaining: 400,
      unbucketedSpent: 0,
      projectLimit: 1000,
      conserved: true,
      watermark: { SETTLED: 400, [accrued]: 200 },
    },
  };
}

function selfTest() {
  const tests = [
    ["完整十集", () => {}],
    [
      "单集31分钟",
      (a) => {
        a.episodes[0].timing.activeMs = 31 * minute;
        a.episodes[1].timing.activeMs = 29 * minute;
        for (const i of [2, 3, 4, 5]) {
          a.chain[i].createdAt = new Date(Date.parse(a.chain[i].createdAt) + minute).toISOString();
        }
        a.episodes[0].review.signedAt = a.chain[2].createdAt;
      },
    ],
    ["全季301分钟", (a) => (a.timing.activeMs = 301 * minute)],
    [
      "历时481分钟",
      (a) => {
        a.timing.wallClockMs = 481 * minute;
        a.chain.push({
          ...a.chain.at(-1),
          id: 41,
          operation: "EXTERNAL_MCP",
          createdAt: new Date(Date.parse(a.chain[0].createdAt) + 481 * minute).toISOString(),
        });
        a.externalMcpCalls = 1;
      },
    ],
    [
      "81次调用",
      (a) => {
        for (let i = 0; i < 81; i++) {
          a.chain.push({ ...a.chain.at(-1), id: 41 + i, operation: "EXTERNAL_MCP" });
        }
        a.externalMcpCalls = 81;
      },
    ],
    ["仅9集", (a) => a.episodes.pop()],
    ["已中止", (a) => (a.episodes[1].review.status = "ABORTED")],
    ["撤签事件", (a) => (a.chain[2].operation = a.chain[2].operation.replace("SIGN", "ABORT"))],
    ["提前签署", (a) => (a.episodes[0].review.durationMs = 31 * minute)],
    ["摘要替换", (a) => (a.episodes[2].review.digest = hash("changed"))],
    ["质检失败", (a) => (a.episodes[1].review.qcPassed = false)],
    ["跨日复算", (a) => (a.chain[0].createdAt = "2025-12-31T23:59:59.998999")],
    ["未核验", (a) => a.modality.unverifiedShots++],
    ["误标云占比", (a) => (a.modality.cloudVideoRatio = 1)],
    ["子钱包不守恒", (a) => a.billing.wallets[1].remaining++],
    ["混淆实扣和应计", (a) => (a.billing.watermark.SETTLED = 600)],
    ["缺少事件链", (a) => (a.chain = [])],
    ["空计时", (a) => (a.episodes[2].timing.activeMs = null)],
    ["事件重复", (a) => a.chain.splice(1, 0, a.chain[0])],
  ];
  for (const [name, mutate] of tests) {
    const sample = fixture();
    mutate(sample);
    const r = inspect(sample, hash(JSON.stringify(sample)));
    assert.equal(r.status, name === "完整十集" ? "PASS" : "FAIL", name + " " + r.failures.join(","));
    console.log("PASS", name);
  }
}

try {
  const { values } = parseArgs({
    options: { input: { type: "string" }, out: { type: "string" }, "self-test": { type: "boolean" } },
  });
  if (values["self-test"]) {
    selfTest();
  } else {
    if (!values.input) {
      throw new Error("请指定 --input <审计 JSON> [--out <报告文件前缀>] 或 --self-test");
    }
    const raw = readFileSync(values.input);
    const data = JSON.parse(raw);
    const r = inspect(data.code === 0 ? data.data : data, hash(raw));
    const output = values.out ?? values.input + ".report";
    const json = JSON.stringify(r, null, 2);
    writeFileSync(output + ".json", json + "\n");
    writeFileSync(output + ".md", markdown(r));
    console.log(json);
    process.exitCode = r.status === "PASS" ? 0 : 1;
  }
} catch (error) {
  console.error(error.message);
  process.exitCode = 2;
}
