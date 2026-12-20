import assert from "node:assert/strict"
import test from "node:test"
import { editorModule } from "./editor-test-module.mjs"

const { proposeMerge } = await editorModule("merge")

test("对白关联不能和另一个人的正文改动自动拼合，同一镜头错位也要复核", () => {
  const draft = { schema: 1, description: "", reason: "讨论", lines: ["原文", "原文"] }
  const window = { episodeId: "1", episodeVersion: 3, sceneId: "8", shotId: "9", version: 2, startMs: 0, endMs: 3000 }
  const linked = { ...draft, windows: { 1: window } }
  assert.equal(proposeMerge(draft, linked, { ...draft, lines: ["改动", "原文"] }), undefined)
  assert.equal(proposeMerge(draft, linked, { ...draft, windows: { 1: { ...window, endMs: 2000 } } }), undefined)
  const other = { ...draft, lines: ["原文", "改动"] }
  assert.deepEqual(proposeMerge(draft, linked, other), { ...linked, lines: other.lines })
})

test("波形缩放保留边界尖峰和奇数个采样块，不把窗口外的高音引入局部", async () => {
  const { peakIndex } = await editorModule("../../features/cuts/peak-index")
  const peaks = peakIndex([32767, 1, 20, 0, 200])
  assert.deepEqual(peaks(0, 100, 1), [32767])
  assert.deepEqual(peaks(20, 80, 2), [20, 200])
  assert.deepEqual(peaks(39, 2, 1), [20])
  assert.deepEqual(peaks(80, 40, 2), [200, 0])
})

test("试播按整帧转场、变速后采样长度及半开字幕窗定位，不因首段声音偏移延后切点", async () => {
  const { playback, frameAt } = await editorModule("../../app/(dashboard)/projects/[id]/studio/production/_components/preview-model")
  const first = { start: 10, end: 34, fpsNum: 24, fpsDen: 1, audioIn: 23000, audioOut: 71000 }
  const plan = playback({
    spans: [first, { ...first, speed: "DOUBLE", end: 19 }, { ...first, speed: "HALF" }],
    fades: [{ cutFrame: 24, frames: 4 }], cues: [{ startMs: 999, endMs: 1001, text: "停" }],
  })
  assert.equal(plan.frames, 77)
  assert.equal(plan.length, 154000)
  assert.equal(frameAt(plan, 44000).opacity, 0.5)
  assert.equal(frameAt(plan, 48000).opacity, 0)
  assert.equal(frameAt(plan, 48000).text, "停")
  assert.equal(frameAt(plan, 48048).text, "")
  assert.equal(frameAt(plan, 58000).frame, 29)
})

test("分块预览的法线读取边界相邻行，拼接时透明像素不污染可见颜色", async () => {
  const { textureRows } = await editorModule("../../features/art/texture-pixels")
  const image = { width: 1, height: 2, data: new Uint8ClampedArray([0, 0, 0, 0, 255, 255, 255, 128]) }
  const result = new Uint8ClampedArray(8)
  textureRows(image, result, { mode: "heightNormal", strengthTenths: 10, convention: "openGl" }, 0, 1)
  assert.deepEqual(Array.from(result.slice(0, 4)), [128, 218, 218, 0])
  textureRows(image, result, { mode: "seamlessTile", band: 10 }, 0, 2)
  assert.deepEqual(Array.from(result), [255, 255, 255, 64, 255, 255, 255, 64])
})
