import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import ts from "typescript";
import { create } from "zustand";

const root = path.resolve(import.meta.dirname, "..");
const flush = () => new Promise((resolve) => setImmediate(resolve));

function load(relative, mocks = {}) {
  const source = ts.transpileModule(fs.readFileSync(path.join(root, relative), "utf8"), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  }).outputText;
  const loadedModule = { exports: {} };
  const require = (name) => mocks[name] ?? load(name.startsWith("@/")
    ? `${name.slice(2)}.ts`
    : path.posix.join(path.posix.dirname(relative), `${name}.ts`), mocks);
  vm.runInNewContext(`(function(require,module,exports){${source}\n})`, {
    TextDecoder, AbortController, URLSearchParams, Error, setTimeout, clearTimeout, console,
  }, { filename: relative })(require, loadedModule, loadedModule.exports);
  return loadedModule.exports;
}

const event = (sequence, outputType = "CONTENT") => ({
  schemaVersion: 1, runId: "run", sequence, outputType, content: `内容${sequence}`,
});
const frame = (value) => `id: run:${value.sequence}\r\ndata: ${JSON.stringify(value)}\r\n\r\n`;

test("过期历史快照重置旧读取位置，仍使用原运行身份并正确结束连接", async () => {
  const history = { schemaVersion: 2, runId: "run", sequence: 0, outputType: "HISTORY",
    runStatus: "COMPLETED", finished: true, historyMessages: [], pendingEvents: [] };
  const received = [];
  const api = transport(new Response(`data: ${JSON.stringify(history)}\n\n`));
  await new Promise((resolve, reject) => {
    api.reconnectPipelineStream("run", 900, { onEvent: (value) => received.push(value), onComplete: resolve, onError: reject });
  });
  assert.equal(received.length, 1);
  assert.equal(received[0].sequence, 0);
});

test("活动历史快照后继续接收增量，拒绝嵌套快照和越过运行身份的草稿", async () => {
  const history = { schemaVersion: 2, runId: "run", sequence: 0, outputType: "HISTORY",
    runStatus: "RUNNING", finished: false, historyMessages: [], pendingEvents: [] };
  const received = [];
  const encode = (value) => `data: ${JSON.stringify(value)}\n\n`;
  await receive(transport(new Response(encode(history) + frame({ ...event(1), schemaVersion: 2 })
    + frame({ ...event(2, "DONE"), schemaVersion: 2 }))), (value) => received.push(value.outputType));
  assert.deepEqual(received, ["HISTORY", "CONTENT", "DONE"]);
  await assert.rejects(receive(transport(new Response(encode({ ...history, pendingEvents: [history] })))), /待处理事件/);
  await assert.rejects(receive(transport(new Response(encode({ ...history,
    pendingEvents: [{ ...event(1), schemaVersion: 2, runId: "another-run" }] })))), /待处理事件/);
});

function transport(response) {
  class ApiResultError extends Error {
    constructor(code, message) { super(message); this.code = code; }
  }
  return load("lib/api/ai-pipeline.ts", {
    "./client": { getApiBaseUrl: () => "http://localhost", http: {} },
    "./api-error": { ApiResultError, readApiResponseError: async () => "服务拒绝请求" },
    "./ai-assistant": { authenticatedFetch: async () => response },
  });
}

function receive(api, onEvent = () => {}) {
  return new Promise((resolve, reject) => {
    api.pipelineStream({}, { onEvent, onComplete: resolve, onError: reject });
  });
}

test("SSE decodes CRLF and Chinese UTF-8 split at every byte without premature events", async () => {
  const bytes = new TextEncoder().encode(frame(event(1)) + frame(event(2, "DONE")));
  const received = [];
  const stream = new ReadableStream({ start(controller) {
    for (const byte of bytes) controller.enqueue(Uint8Array.of(byte));
    controller.close();
  } });
  await receive(transport(new Response(stream)), (value) => received.push(value));
  assert.deepEqual(received.map((value) => value.content), ["内容1", "内容2"]);
});

test("first event is visible before the next event and terminal cancels an otherwise open connection", async () => {
  let writer;
  let cancelled = false;
  const received = [];
  const stream = new ReadableStream({ start(controller) { writer = controller; }, cancel() { cancelled = true; } });
  const done = receive(transport(new Response(stream)), (value) => received.push(value));
  writer.enqueue(new TextEncoder().encode(frame(event(1))));
  await flush();
  assert.equal(received.length, 1);
  assert.equal(cancelled, false);
  writer.enqueue(new TextEncoder().encode(frame(event(2, "DONE"))));
  await done;
  assert.equal(cancelled, true);
});

test("partial terminal frame at EOF cannot complete the business run", async () => {
  const incomplete = frame(event(2, "DONE")).slice(0, -4);
  await assert.rejects(receive(transport(new Response(frame(event(1)) + incomplete))), /完整事件/);
});

test("Redis stream accepts full-message replacement and rejects a protocol change within one run", async () => {
  const values = [
    { ...event(1), schemaVersion: 2, replyId: "reply", messageId: "message", content: "半段" },
    { ...event(2), schemaVersion: 2, replyId: "reply", messageId: "message", contentMode: "replace", content: "完整回复" },
    { ...event(3, "DONE"), schemaVersion: 2 },
  ];
  const received = [];
  await receive(transport(new Response(values.map(frame).join(""))), (value) => received.push(value));
  assert.equal(received[1].contentMode, "replace");
  assert.equal(received[1].content, "完整回复");
  await assert.rejects(receive(transport(new Response(frame(values[0]) + frame(event(2, "DONE"))))), /协议/);
});

test("a rejected consumer event closes the response and does not call completion", async () => {
  let cancelled = false;
  const stream = new ReadableStream({ start(controller) {
    controller.enqueue(new TextEncoder().encode(frame(event(1))));
  }, cancel() { cancelled = true; } });
  await assert.rejects(receive(transport(new Response(stream)), () => { throw new Error("无法应用事件"); }), /无法应用事件/);
  assert.equal(cancelled, true);
});

test("HTTP 200 platform error envelopes are recognized as rejected starts", async () => {
  const response = new Response(JSON.stringify({ code: 500, msg: "配置未完成", data: null }), {
    headers: { "Content-Type": "application/json" },
  });
  await assert.rejects(receive(transport(response)), (error) => error.code === 500 && error.requestRejected === true);
});

function pipelineStore(api) {
  return load("lib/store/pipeline-store.ts", {
    zustand: { create },
    "@/lib/api/ai-pipeline": api,
    "@/lib/api/task-stream": {},
  }).usePipelineStore;
}

const videoRun = {
  runId: `mcp-${"a".repeat(60)}`,
  conversationId: "video-conversation",
  projectId: 23,
  title: "生成分镜视频",
  category: "pipeline",
  status: "WAITING_EXTERNAL",
  lastSequence: 8,
  startedAt: "2026-12-15T08:43:00Z",
};

test("初始队列为空时也能发现后续 MCP 视频，重复同步保留一条记录，未选中时只跟踪状态", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  let runs = [];
  const replays = [];
  const store = pipelineStore({
    listRunningPipelines: async () => runs,
    getPipelineStatus: async ({ runId }) => ({ runId, status: "COMPLETED", lastSequence: 9 }),
    reconnectPipelineStream: (runId) => {
      replays.push(runId);
      return new AbortController();
    },
  });
  await store.getState().restoreRunningPipelines();
  await flush();
  runs = [
    videoRun,
    { ...videoRun, category: "assistant", runId: "chat-run", conversationId: "chat", title: "助手对话" },
  ];
  await store.getState().restoreRunningPipelines();
  await store.getState().restoreRunningPipelines();
  const { tasks } = store.getState();
  assert.equal(tasks.length, 1);
  assert.equal(tasks[0].state.runId, videoRun.runId);
  assert.equal(tasks[0].projectId, 23);
  assert.equal(tasks[0].status, "running");
  assert.equal(tasks[0].state.runStatus, "WAITING_EXTERNAL");
  assert.deepEqual(replays, []);
  t.mock.timers.tick(3000);
  await flush();
  assert.equal(store.getState().tasks.length, 0);
});

test("运行列表早于网页首个事件返回时，同一个视频保留本地任务和完成回调", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  let stream;
  let completions = 0;
  const store = pipelineStore({
    pipelineStream: (_, callbacks) => {
      stream = callbacks;
      return new AbortController();
    },
    listRunningPipelines: async () => [{ ...videoRun, runId: "run" }],
    getPipelineStatus: async () => ({ runId: "run", status: "WAITING_EXTERNAL", lastSequence: 1 }),
  });
  const id = store.getState().addPipeline({
    projectId: 23,
    label: "生成视频 (镜头 #595)",
    request: { agentType: "storyboard_video_gen" },
    onComplete: () => {
      completions++;
    },
  });
  await store.getState().restoreRunningPipelines();
  await flush();
  stream.onEvent({ ...event(1), conversationId: videoRun.conversationId });
  t.mock.timers.tick(16);
  assert.equal(store.getState().tasks.length, 1);
  assert.equal(store.getState().tasks[0].id, id);
  stream.onEvent(event(2, "DONE"));
  stream.onComplete();
  assert.equal(completions, 1);
});

function pipelineStoreHarness(t, readStatus) {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  let initial;
  const replays = [];
  const api = {
    pipelineStream: (_, callbacks) => {
      initial = callbacks;
      return new AbortController();
    },
    reconnectPipelineStream: (runId, sequence, callbacks) => {
      replays.push({ runId, sequence, callbacks });
      return new AbortController();
    },
    getPipelineStatus: readStatus,
  };
  const store = pipelineStore(api);
  let refreshes = 0;
  const id = store.getState().addPipeline({
    projectId: 1,
    label: "生成分镜视频",
    request: { agentType: "storyboard_video_gen" },
    onComplete: () => {
      refreshes++;
    },
  });
  initial.onEvent(event(1));
  t.mock.timers.tick(16);
  initial.onError(new Error("视频生成期间连接中断"));
  return {
    task: () => store.getState().tasks.find((task) => task.id === id),
    replays,
    refreshes: () => refreshes,
  };
}

test("视频完成事件经重连送达后刷新分镜一次", (t) => {
  const h = pipelineStoreHarness(t, async () => ({ runId: "run", status: "WAITING_EXTERNAL" }));
  t.mock.timers.tick(1000);
  const replay = h.replays[0];
  assert.equal(replay.runId, "run");
  assert.equal(replay.sequence, 1);
  replay.callbacks.onEvent(event(2, "DONE"));
  replay.callbacks.onComplete();
  assert.equal(h.task().status, "done");
  assert.equal(h.refreshes(), 1);
});

test("资源不齐时，重连收到生成失败事件后不触发视频完成回调", (t) => {
  const h = pipelineStoreHarness(t, async () => ({ runId: "run", status: "FAILED" }));
  t.mock.timers.tick(1000);
  const replay = h.replays[0].callbacks;
  const error = "镜头 #31 缺少参考图，请补齐后重试";
  replay.onEvent({ ...event(2, "ERROR"), errorCode: "VIDEO_GENERATION_INCOMPLETE", error, finished: true });
  replay.onComplete();
  assert.equal(h.task().status, "error");
  assert.equal(h.task().state.error, error);
  assert.equal(h.refreshes(), 0);
});

test("视频已完成时，重连流即使仍在等待也能根据后台状态收尾", async (t) => {
  const h = pipelineStoreHarness(t, async () => ({ runId: "run", status: "COMPLETED", lastSequence: 2 }));
  t.mock.timers.tick(3000);
  await flush();
  assert.equal(h.replays.length, 1);
  assert.equal(h.task().status, "done");
  assert.equal(h.refreshes(), 1);
  h.replays[0].callbacks.onEvent(event(2, "DONE"));
  h.replays[0].callbacks.onComplete();
  assert.equal(h.task().state.lastSequence, 2);
  assert.equal(h.refreshes(), 1);
});

function coordinatorHarness(t, response) {
  let callbacks;
  let loaded = 0;
  const runtime = {
    conversation: { conversationId: "c", status: "running" }, status: "running", statusConfirmed: true,
    knownRunId: "run", pipeline: { runId: "run", lastSequence: 0, timeline: [], reasoningText: "" },
    messagesLoaded: false,
  };
  let state = {
    mode: "docked", selectedConversationId: "c", connectionGeneration: 0, connection: null,
    conversations: [runtime.conversation], conversationStates: { c: runtime },
    loadMessagesIfNeeded: async () => { loaded++; },
  };
  const runtimeMocks = {
    hasLiveTranscript: (value) => value.pipeline.timeline.length > 0,
    hasTerminal: (value) => value.outputType === "DONE",
    pendingPipelineForNextRun: () => ({ lastSequence: 0, timeline: [], reasoningText: "" }),
    reduceAssistantEvent: (pipeline, value) => {
      if (value.invalid) throw new Error("状态不一致");
      return { ...pipeline, timeline: [...pipeline.timeline, value.content] };
    },
    statusFromPipeline: (value) => value === "COMPLETED" ? "completed" : "running",
    statusIsRunning: (value) => value === "running",
    terminalStatusForEvent: () => "completed",
  };
  const apiMocks = {
    getPipelineStatus: async () => response,
    pipelineStream: (_, value) => { callbacks = value; return new AbortController(); },
    reconnectPipelineStream: (_, __, value) => { callbacks = value; return new AbortController(); },
  };
  const { createAssistantConnectionCoordinator } = load("lib/store/assistant-connection-coordinator.ts", {
    "@/lib/api/api-error": { getApiErrorStatus: (error) => error.code ?? null },
    "@/lib/api/ai-pipeline": apiMocks,
    "@/lib/canvas/assistant-session": { receiveCanvasAssistantResult: () => {} },
    "./assistant-runtime": runtimeMocks,
  });
  const coordinator = createAssistantConnectionCoordinator((value) => {
    state = { ...state, ...(typeof value === "function" ? value(state) : value) };
  }, () => state);
  t.after(() => coordinator.reset());
  return { coordinator, state: () => state, callbacks: () => callbacks, loaded: () => loaded };
}

test("a reducer error does not poison deduplication or acknowledge the rejected sequence", (t) => {
  const h = coordinatorHarness(t);
  h.coordinator.startConnection("c", {});
  h.callbacks().onEvent(event(1));
  assert.throws(() => h.callbacks().onEvent({ ...event(2), invalid: true }), /状态不一致/);
  assert.equal(h.state().conversationStates.c.pipeline.lastSequence, 1);
  h.callbacks().onEvent(event(2));
  assert.equal(h.state().conversationStates.c.pipeline.lastSequence, 2);
});

test("completion while disconnected reloads the full transcript even when partial text is visible", async (t) => {
  const h = coordinatorHarness(t, { runId: "run", status: "COMPLETED", lastSequence: 5 });
  Object.assign(h.state().conversationStates.c, {
    statusConfirmed: false,
    pipeline: { runId: "run", lastSequence: 1, timeline: ["半段"], reasoningText: "" },
  });
  h.coordinator.ensureConnection();
  await flush();
  assert.equal(h.state().conversationStates.c.status, "completed");
  assert.ok(h.loaded() >= 2, "加载初始历史后仍须补全结束时的历史");
});

test("an ambiguous transport failure before the first event stays recoverable without resending", (t) => {
  const h = coordinatorHarness(t);
  h.coordinator.startConnection("c", {});
  h.callbacks().onError(new Error("连接中断"));
  assert.equal(h.state().conversationStates.c.status, "running");
  assert.equal(h.state().conversationStates.c.statusConfirmed, false);
});

test("an explicit platform rejection cannot leave a new conversation permanently running", (t) => {
  const h = coordinatorHarness(t);
  h.coordinator.startConnection("c", {});
  h.callbacks().onError(Object.assign(new Error("配置未完成"), { code: 500, requestRejected: true }));
  assert.equal(h.state().conversationStates.c.status, "failed");
  assert.equal(h.state().connection, null);
});
