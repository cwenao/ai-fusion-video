import test from "node:test";
import assert from "node:assert/strict";
import type * as Director from "../lib/supervision-director";
import type { Card, Snapshot, SignResult } from "../lib/api/supervision-director";

const desk = await import(new URL("../lib/supervision-director.ts", import.meta.url).href) as typeof Director;

const cards: Card[] = [{
  causeGroupKey: "REWORK_LIMIT:IMAGE",
  items: [1, 2, 3].map(id => ({
    targetKind: "shot", targetId: id, targetVersion: 4, title: "重试", decisionId: id + 100, decisionVersion: 0,
    dependencyDigest: "abc", sessionId: null, orcaStatus: "DELIVERED", requestedBudgetUnits: null,
  })),
}];

test("同因三镜只定位指定版本，过期深链不落到相邻镜头", () => {
  const query = new URLSearchParams("task=decide&group=REWORK_LIMIT:IMAGE&targetKind=shot&targetId=2&targetVersion=4");
  assert.equal(desk.selectedItem(cards, query)?.decisionId, 102);
  query.set("targetVersion", "3");
  assert.equal(desk.selectedItem(cards, query), undefined);
  assert.equal(desk.selectedItem(cards, new URLSearchParams("decisionId=103"))?.targetId, 3);
});

test("待决优先于验收，显式任务优先于待办，无任务时看进度", () => {
  const query = new URLSearchParams();
  const data = { cards, review: { groups: [{ shots: [] }] } } as unknown as Snapshot;
  assert.equal(desk.initialTask(data, query), "decide");
  assert.equal(desk.initialTask(data, new URLSearchParams("task=progress")), "progress");
  assert.equal(desk.initialTask({ ...data, cards: [] }, query), "review");
  assert.equal(desk.initialTask({ ...data, cards: [], review: null }, query), "progress");
});

test("断流丢弃未完成帧，重连重放去重，跨块重建使用十进制长游标", async () => {
  const commits: string[] = [];
  let cursor = "0";
  async function deliver(chunks: string[]) {
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        for (const chunk of chunks) {
          controller.enqueue(new TextEncoder().encode(chunk));
        }
        controller.close();
      },
    });
    await desk.consumeEvents(body, cursor, async (next, rebuild) => {
      commits.push((rebuild ? "重建" : "增量") + next);
      cursor = next;
    });
  }
  await deliver(["event:CONNECTED\ndata:{}\n\nid:8\ndata:{}\n\nid:9\n"]);
  await deliver(["id:8\ndata:{}\n\n", "id:9\r\ndata:{}\r\n\r\n", "event:SNAPSHOT_REBUILD_REQUIRED\n",
    'id:9007199254740993\ndata:{"rebuiltCursorId":9007199254740993}\n\n']);
  assert.deepEqual(commits, ["增量8", "增量9", "重建9007199254740993"]);
  assert.deepEqual([0, 1, 2, 5, 30].map(desk.reconnectDelay), [1000, 2000, 4000, 30000, 30000]);
});

test("重建失败不能提前推进游标或处理下一页", async () => {
  const frame = 'event:SNAPSHOT_REBUILD_REQUIRED\nid:13\ndata:{"rebuiltCursorId":13}\n\n';
  assert.throws(() => desk.readEvents(frame.replace("id:13", "id:15"), "9"));
  const body = new Response(frame).body!;
  await assert.rejects(desk.consumeEvents(body, "9", async () => {
    throw new Error("读取失败");
  }), /读取失败/);
  assert.equal(desk.readEvents(frame, "9").next, "13");
});

test("重开组再次签收保留另一已签组，片源变更后允许重新送审", () => {
  const a: SignResult = { groupKey: "a", status: "SIGNED", conflicts: [], shots: [
    { targetId: 1, targetVersion: 3, shotNumber: "A", dependencyDigest: "a1", lockState: "DRAFT", lockVersion: 1 },
  ] };
  const b: SignResult = { ...a, groupKey: "b", status: "REOPENED" };
  const results = desk.mergeResults([a], [b]);
  assert.deepEqual(desk.currentGroups([a, b], results), [b]);
  assert.equal(desk.mergeResults(results, [{ ...b, status: "SIGNED" }]).filter(r => r.status === "SIGNED").length, 2);
  const revised = { ...a, shots: [{ ...a.shots[0], dependencyDigest: "a2" }] };
  assert.deepEqual(desk.currentGroups([revised], results), [revised]);
});

test("四路联播共用时间码，保留容差内的正常播放且独听互斥", () => {
  const players = [1, 1.01, 1.4, 2].map(currentTime => ({ currentTime, muted: true })) as HTMLVideoElement[];
  desk.align(players, 1, .08);
  assert.deepEqual(players.map(video => video.currentTime), [1, 1.01, 1, 1]);
  desk.align(players, 2);
  desk.listen(players, 0);
  desk.listen(players, 2);
  assert.deepEqual(players.map(video => video.muted), [true, true, false, true]);
  assert.ok(players.every(video => video.currentTime === 2));
});

test("事件流重挂载按项目续读，保留超出安全整数范围的游标", () => {
  const rows = new Map<string, string>();
  const storage = {
    getItem: (key: string) => rows.get(key) ?? null,
    setItem: (key: string, value: string) => rows.set(key, value),
  };
  desk.projectCursor(storage, 1).commit("9007199254740999");
  assert.equal(desk.projectCursor(storage, 1).read(), "9007199254740999");
  assert.equal(desk.projectCursor(storage, 2).read(), "0");
});
