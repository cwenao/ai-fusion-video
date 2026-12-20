import assert from "node:assert/strict"
import { readFileSync } from "node:fs"
import { test } from "node:test"
import { transform } from "esbuild"

const { code } = await transform(readFileSync(new URL("./src/camera-take.ts", import.meta.url), "utf8"), {
  loader: "ts", format: "esm",
})
const { sampleShot } = await import("data:text/javascript;base64," + Buffer.from(code).toString("base64"))
const position = { x: 1, y: 1.6, z: 6 }
const frame = { position, target: { x: 0, y: 0.9, z: 0 }, focalLength: 50 }
const shot = { id: "s1", start: 1, end: 6, frame }
const close = (actual, expected) => assert.ok(Math.abs(actual - expected) < 1e-9, actual + " ≠ " + expected)

test("镜头沿曲线按弧长推进，终点对准摇镜目标", () => {
  const path = [position, { x: 3, y: 1, z: 5 }, { x: 0, y: 4, z: 2 }, { x: 2, y: 2, z: 3 }]
  const take = { ...shot, path, aimEnd: { x: -2, y: 2, z: 1 }, easing: "linear" }
  // 基准来自 Toonflow 2112d7cd 的四锚点轨迹，按锚点序号匀速插值会偏离这个位置。
  const mid = sampleShot(take, 0.5)
  close(mid.position.x, 1.4532775863025387)
  close(mid.position.y, 2.69657022034908)
  close(mid.position.z, 3.228757575044192)
  assert.deepEqual(sampleShot(take, 0), frame)
  assert.deepEqual(sampleShot(take, 1).target, take.aimEnd)
})

test("整圈翻滚经过倒立画面，焦距按倍率在时间关键点间变化", () => {
  const take = {
    ...shot, frame: { ...frame, target: { x: 1, y: 1.6, z: 0 } },
    keys: [{ at: 0.8, focal: 200, pan: 0, tilt: 0, roll: 360 }],
  }
  const mid = sampleShot(take, 0.4)
  close(mid.focalLength, 100)
  close(mid.up.y, -1)
  close(sampleShot(take, 1).up.y, 1)
  close(sampleShot(take, 1).focalLength, 200)
})

test("手持运镜回拖到同一时间可复现，不受中间播放历史影响", () => {
  const take = { ...shot, shake: 0.5, shakeRate: 2 }
  const first = sampleShot(take, 0.3)
  assert.notDeepEqual(first.position, frame.position)
  assert.notDeepEqual(sampleShot(take, 0.8).position, first.position)
  assert.deepEqual(sampleShot(take, 0.3), first)
})
