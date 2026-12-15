import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import vm from "node:vm";
import ts from "typescript";

function loadTs(relativePath) {
  const source = fs.readFileSync(
    new URL(relativePath, import.meta.url),
    "utf8",
  );
  const compiled = ts.transpileModule(source, {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
    },
  }).outputText;
  const loaded = { exports: {} };
  vm.runInThisContext(`(function(module,exports){${compiled}\n})`)(
    loaded,
    loaded.exports,
  );
  return loaded.exports;
}
const {
  comfyUiTestInput,
  comfyUiTestInputs,
  comfyUiTestKey,
  readPendingComfyUiTest,
  comfyUiTestStatus,
} = loadTs("../lib/comfyui-test-request.ts");
const {
  parseInputBindingsJson,
  flattenInputBindings,
  groupInputBindings,
  updateComfyUiInputBinding,
  expandH3References,
} = loadTs(
  "../app/(dashboard)/settings/ai-models/_components/comfyui-workflow-support.ts",
);

test("从已发布的六图 H3 创建九图草稿时按图位绑定，保留其他连线和原始版本", () => {
  const graph = {
    1: { class_type: "MiniMaxH3ReferenceToVideo", inputs: { width: ["52", 0] } },
    52: { class_type: "ResolutionSelector", inputs: {} },
  };
  const referenceImages = [4, 1, 5, 3, 0, 2].map((index) => {
    const inputName = `ref_images.ref_image_${index}`;
    const loader = String(23 - index);
    graph[1].inputs[inputName] = [loader, 0];
    graph[loader] = { class_type: "LoadImage", inputs: { image: `source-${index}.png` } };
    return { nodeId: "1", inputName, valueType: "uploaded_image", index, optional: index > 0 };
  });
  const bindings = { referenceImages, prompt: [{ nodeId: "101", inputName: "prompt", valueType: "string" }] };
  const expanded = expandH3References(JSON.stringify(graph), bindings);
  const updated = JSON.parse(expanded.apiWorkflowJson);
  assert.equal(bindings.referenceImages.length, 6);
  assert.deepEqual(updated[1].inputs.width, ["52", 0]);
  assert.deepEqual(expanded.inputBindings.prompt, bindings.prompt);
  const next = expanded.inputBindings.referenceImages;
  assert.equal(next.length, 9);
  const loaders = new Set();
  for (const [index, entry] of next.entries()) {
    assert.equal(entry.index, index);
    assert.equal(entry.inputName, `ref_images.ref_image_${index}`);
    assert.equal(entry.optional, index > 0);
    const [id, port] = updated[entry.nodeId].inputs[entry.inputName];
    assert.equal(port, 0);
    assert.equal(updated[id].class_type, "LoadImage");
    if (index < 6) {
      assert.equal(updated[id].inputs.image, `source-${index}.png`);
    }
    loaders.add(id);
  }
  assert.equal(loaders.size, 9);
  // Fusion 配置按图节点列表展示，后加的三张必须排在原有的六张之后。
  const imageNodes = Object.values(updated).filter((node) => node.class_type === "LoadImage");
  assert.deepEqual(imageNodes.slice(-3).map((node) => node._meta?.title), ["加载图像-7", "加载图像-8", "加载图像-9"]);
  assert.equal(expandH3References(expanded.apiWorkflowJson, expanded.inputBindings), null);
  graph[1].inputs["ref_images.ref_image_6"] = ["52", 0];
  assert.equal(expandH3References(JSON.stringify(graph), bindings), null);
});
const scope = { userId: 7, teamId: null };
const original = {
  schemaVersion: 1,
  createdAt: "2026-10-13T04:00:00Z",
  request: {
    requestId: "fixed-request",
    versionId: 42,
    workflowHash: "a".repeat(64),
    scope,
    inputs: { prompt: "原始输入", referenceImageUrls: ["media://original"] },
  },
};

test("trial recovery retains frozen request and rejects another user, team or workflow version", () => {
  assert.deepEqual(
    readPendingComfyUiTest(JSON.stringify(original), scope, 42),
    original,
  );
  for (const changedScope of [
    { ...scope, userId: 9 },
    { ...scope, teamId: 2 },
  ]) {
    assert.throws(() =>
      readPendingComfyUiTest(JSON.stringify(original), changedScope, 42),
    );
    assert.notEqual(
      comfyUiTestKey(scope, 42),
      comfyUiTestKey(changedScope, 42),
    );
  }
  assert.throws(() =>
    readPendingComfyUiTest(JSON.stringify(original), scope, 43),
  );
});

test("invalid local records never silently become a new trial", () => {
  assert.throws(() => readPendingComfyUiTest("{", scope, 42));
  for (const patch of [
    { schemaVersion: 2 },
    { createdAt: "invalid" },
    { request: { ...original.request, requestId: "" } },
    { request: { ...original.request, workflowHash: "changed" } },
    { request: { ...original.request, inputs: [] } },
  ]) {
    assert.throws(() =>
      readPendingComfyUiTest(
        JSON.stringify({ ...original, ...patch }),
        scope,
        42,
      ),
    );
  }
});

test("media input lines preserve Data URI and URL commas; numbers and booleans are strict", () => {
  const data = "data:image/png;base64,aGVsbG8=";
  assert.deepEqual(
    comfyUiTestInput(`${data}\nhttps://example.com/a,b.png`, "uploaded_image"),
    [data, "https://example.com/a,b.png"],
  );
  assert.equal(comfyUiTestInput("false", "boolean"), false);
  assert.throws(() => comfyUiTestInput("yes", "boolean"));
  assert.throws(() => comfyUiTestInput("1.5", "integer"));
  assert.throws(() => comfyUiTestInput("Infinity", "number"));
});

test("optional media bindings survive editing and serialization without changing older bindings", () => {
  const bindings = {
    referenceImages: [
      {
        nodeId: "1",
        inputName: "image",
        valueType: "uploaded_image",
        index: 0,
      },
      {
        nodeId: "2",
        inputName: "image",
        valueType: "uploaded_image",
        index: 1,
        optional: true,
      },
    ],
    referenceAudios: [
      {
        nodeId: "3",
        inputName: "audio",
        valueType: "uploaded_audio",
        index: 0,
        optional: true,
      },
    ],
    referenceVideos: [
      {
        nodeId: "4",
        inputName: "video",
        valueType: "uploaded_video",
        index: 0,
        optional: true,
      },
    ],
  };
  const saved = JSON.stringify(
    groupInputBindings(
      flattenInputBindings(parseInputBindingsJson(JSON.stringify(bindings))),
    ),
  );
  assert.deepEqual(JSON.parse(saved), bindings);
  assert.equal(
    Object.hasOwn(JSON.parse(saved).referenceImages[0], "optional"),
    false,
  );
});

test("switching a media binding to a scalar removes its optional behavior", () => {
  const row = {
    businessField: "referenceImages",
    nodeId: "1",
    inputName: "image",
    valueType: "uploaded_image",
    optional: true,
  };
  const nodes = [{ id: "2", classType: "Text", inputNames: ["text"] }];
  const switched = updateComfyUiInputBinding(
    row,
    { businessField: "prompt", valueType: "string", nodeId: "2" },
    nodes,
  );
  assert.equal(switched.inputName, "text");
  assert.equal(Object.hasOwn(switched, "optional"), false);
  assert.equal(row.optional, true);
  const disabled = updateComfyUiInputBinding(row, { optional: false }, nodes);
  assert.equal(disabled.optional, false);
});

test("trial requests omit absent media and preserve supplied audio, video and false values", () => {
  assert.deepEqual(
    comfyUiTestInputs(
      {
        referenceImages: " ",
        referenceAudios: "media://audio-one\nhttps://example.com/a,b.wav",
        referenceVideos: "media://video-one",
        generateAudio: "false",
        seed: "0",
      },
      [
        { name: "referenceImages", type: "uploaded_image" },
        { name: "referenceAudios", type: "uploaded_audio" },
        { name: "referenceVideos", type: "uploaded_video" },
        { name: "generateAudio", type: "boolean" },
        { name: "seed", type: "integer" },
      ],
    ),
    {
      referenceAudios: ["media://audio-one", "https://example.com/a,b.wav"],
      referenceVideos: ["media://video-one"],
      generateAudio: false,
      seed: 0,
    },
  );
});

test("cancel request and unresolved remote status remain distinct from confirmed cancellation", () => {
  assert.equal(
    comfyUiTestStatus({
      status: "WAITING",
      phase: "POLLING",
      cancelRequested: true,
    }),
    "等待远端取消",
  );
  assert.equal(
    comfyUiTestStatus({
      status: "NEEDS_REVIEW",
      phase: "POLLING",
      cancelRequested: true,
    }),
    "自动处理中",
  );
  assert.equal(
    comfyUiTestStatus({ status: "CANCELLED", cancelRequested: true }),
    "已取消",
  );
});
