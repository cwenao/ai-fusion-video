import { identifier, integer, main, requireData } from "./benchmark_input.mjs";

const dimensions = ["continuity", "performance", "visual", "audio"];
const arms = ["BASE", "AI"];
const seed = 20261229;

// 以整对片为抽样单位，保留同一脚本的两臂、三位导演及所有分项间的相关性。
function intervals(pairs) {
  let state = seed;
  const samples = Array.from({ length: 1 + dimensions.length }, () => []);
  for (let repeat = 0; repeat < 10000; repeat++) {
    const sum = samples.map(() => 0);
    for (let i = 0; i < pairs.length; i++) {
      state = (Math.imul(1664525, state) + 1013904223) >>> 0;
      const row = pairs[Math.floor(state / 2 ** 32 * pairs.length)];
      row.forEach((value, index) => {
        sum[index] += value;
      });
    }
    sum.forEach((value, index) => samples[index].push(value / (3 * pairs.length)));
  }
  return samples.map(values => {
    values.sort((a, b) => a - b);
    return [values[249], values[9749]];
  });
}

export function score(rows) {
  requireData(Array.isArray(rows) && rows.length > 0, "盲评数据为空");
  const directors = new Set();
  const pairs = new Map();
  for (const row of rows) {
    const id = identifier(row.pairId, "pairId");
    const director = identifier(row.directorId, "directorId");
    directors.add(director);
    requireData(arms.includes(row.arm), "组别必须为 BASE 或 AI");
    if (!pairs.has(id)) {
      pairs.set(id, { BASE: new Map(), AI: new Map() });
    }
    const ballots = pairs.get(id)[row.arm];
    requireData(!ballots.has(director), "同一评委重复投票");
    const vote = integer(row.deliverable, "deliverable");
    requireData(vote <= 1, "交付票只能为 0 或 1");
    const scores = dimensions.map(name => integer(row[name], name));
    requireData(scores.every(value => value >= 1 && value <= 5), "分项须为 1 到 5 分");
    ballots.set(director, [vote, ...scores]);
  }
  requireData(directors.size === 3, "须由固定三位导演评分");
  const totals = { BASE: Array(5).fill(0), AI: Array(5).fill(0) };
  const clusters = [...pairs.keys()].sort().map(key => {
    const pair = pairs.get(key);
    const sample = Array(5).fill(0);
    for (const arm of arms) {
      requireData(pair[arm].size === 3, "每对两组均须收齐三票");
      for (const ballot of pair[arm].values()) {
        ballot.forEach((value, i) => {
          totals[arm][i] += value;
          if (arm === "AI" || i !== 0) {
            sample[i] += arm === "AI" ? value : -value;
          }
        });
      }
    }
    return sample;
  });
  const n = pairs.size * 3;
  const ci = intervals(clusters);
  const quality = Object.fromEntries(dimensions.map((name, i) => {
    const ai = totals.AI[i + 1];
    const base = totals.BASE[i + 1];
    return [name, { ai: ai / n, baseline: base / n, difference: (ai - base) / n,
      ci95: ci[i + 1], pass: (base - ai) * 5 <= n }];
  }));
  const votes = totals.AI[0];
  const pass = pairs.size >= 10 && votes * 10 >= 9 * n && Object.values(quality).every(item => item.pass);
  return { result: pass ? "PASS" : "FAIL", pairs: pairs.size, directors: directors.size, seed,
    votes, ballotsPerArm: n, rate: votes / n, ci95: ci[0], baselineRate: totals.BASE[0] / n, quality };
}

main(import.meta.url, score);
