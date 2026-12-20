import assert from "node:assert/strict"
import { gzipSync } from "node:zlib"
import { test } from "node:test"
import { fileURLToPath } from "node:url"
import { build } from "esbuild"

const { outputFiles } = await build({
  stdin: {
    contents: `
      export { debris } from "./src/debris"
      export { landscape, elevation } from "./src/landscape"
      export { firstOverlaps } from "./src/clearance"
      export { capsulePerson } from "./src/capsule-person"
      export { Box3 } from "three"
      export { direct } from "./src/performance"
      export { groundRoute } from "./src/terrain"
      export { createRiggedPerson } from "./src/rigged-person"
      export { followSubject } from "./src/tracking"
      export { subtitlePages, CaptionError } from "./src/review"
      export { BoxGeometry, Group, Mesh, Vector3 } from "three"
    `,
    resolveDir: fileURLToPath(new URL(".", import.meta.url)),
    loader: "ts",
  },
  bundle: true, format: "esm", platform: "node", write: false,
})
const { debris, landscape, elevation, firstOverlaps, capsulePerson, Box3, direct, groundRoute, createRiggedPerson, followSubject, BoxGeometry, Group, Mesh, Vector3, subtitlePages, CaptionError } = await import(
  "data:text/javascript;base64," + Buffer.from(outputFiles[0].contents).toString("base64")
)
const near = (actual, expected) => assert.ok(Math.abs(actual - expected) < 1e-6, actual + " ≠ " + expected)
const range = { start: 0, end: 2, rate: 1, sourceIn: 0 }
const plan = (object, ...clips) => ({ object, members: [], start: 0, clips })

test("审阅字幕按完整字符分页，时长不够时禁止静默截字", () => {
  const width = text => Array.from(text).length * 560
  const action = "出门转身挥手"
  assert.deepEqual(subtitlePages(action, width, 2000), [["出门", "转身"], ["挥手"]])
  assert.throws(() => subtitlePages(action, width, 1999), CaptionError)
  assert.throws(() => subtitlePages("   ", width, 3000), CaptionError)
  assert.deepEqual(subtitlePages("向e\u0301走", width, 3000), [["向", "e\u0301"], ["走"]])
})

test("骨骼姿态在回拖时按源时码插值，未指定的通道延续，退出预览恢复站姿", () => {
  const actor = createRiggedPerson("#1288dd")
  const arm = actor.getObjectByName("rightUpperArm")
  const hips = actor.getObjectByName("hips")
  const motion = { keyframes: [
    { time: 0, rotations: { rightUpperArm: [0, 0, 0] } },
    { time: 1, rotations: { rightUpperArm: [0, 0, 90] }, hipsOffset: [0, -0.2, 0] },
    { time: 2, hipsOffset: [0, 0, 0] },
  ] }
  const cast = direct([new Group().add(actor)], [
    plan(0, { ...range, kind: "pose", motion }),
  ], new Map([[0, actor]]))
  cast.sample(1.5)
  near(arm.rotation.z, Math.PI / 2)
  near(hips.position.y, 0.8)
  cast.sample(2.1)
  cast.sample(0.5)
  near(arm.rotation.z, Math.PI / 4)
  near(hips.position.y, 0.8)
  cast.sample()
  near(arm.rotation.z, 0)
  near(hips.position.y, 0.9)
  cast.dispose()
})

test("变速裁切按路径长度越过转角，同行成员随队转身，瞬移直接落在终点", () => {
  const groups = [new Group(), new Group(), new Group()]
  groups[1].position.set(1, 0, 0)
  const route = plan(0, {
    ...range, kind: "move", points: [[0, 0, 0], [0, 0, 1], [5, 0, 1]], duration: 6, sourceIn: 1, rate: 2,
  })
  route.members.push(1)
  const jump = plan(2, { ...range, kind: "move", points: [[0, 0, 0], [7, 1, 2]], end: 0, duration: 0 })
  const cast = direct(groups, [route, jump], new Map())
  cast.sample(1)
  assert.deepEqual(groups[0].position.toArray(), [2, 0, 1])
  near(groups[1].position.x, 2)
  near(groups[1].position.z, 0)
  near(groups[1].rotation.y, Math.PI / 2)
  assert.deepEqual(groups[2].position.toArray(), [7, 1, 2])
  cast.dispose()
})

test("道具绕偏心轴走最短旋转路径，嵌套附着按目标变换后的坐标定位", () => {
  const [root, holder, prop] = [new Group(), new Group(), new Group()]
  const cast = direct([root, holder, prop], [
    plan(0, { ...range, kind: "transform", pivot: [1, 0, 0], keyframes: [
      { time: 0, rotation: [0, 170, 0] }, { time: 2, rotation: [0, -170, 0], scale: [3, 3, 3] },
    ] }),
    plan(1, { ...range, kind: "attach", target: 0, position: [1, 0, 0] }),
    plan(2, { ...range, kind: "attach", target: 1, position: [0, 0, 2] }),
  ], new Map())
  cast.sample(1)
  near(root.position.x, 3)
  near(root.localToWorld(new Vector3(1, 0, 0)).x, 1)
  near(holder.position.x, 1)
  near(prop.position.x, 1)
  near(prop.position.z, -2)
  cast.dispose()
})

const frame = { position: { x: 0, y: 0, z: 5 }, target: { x: 0, y: 0, z: 0 }, focalLength: 50 }

test("跟随使用物体局部跟踪点并保持机距，瞄准固定世界坐标时尊重转角上限", () => {
  const actor = new Group()
  actor.position.set(3, 0, 0)
  actor.rotation.y = Math.PI / 2
  const point = { x: 0, y: 1, z: 1 }
  const track = { mode: "follow", point, object: 0 }
  const aim = followSubject([actor], [track])
  const following = aim(0, 0, track, frame, 0, false)
  near(following.position.x, 4)
  near(following.position.y, 1)
  near(following.position.z, 5)
  near(following.target.x, 4)
  const fixed = aim(0, 1, { mode: "aim", point: { x: 5, y: 0, z: 5 }, limit: 30 }, frame, 2, false)
  assert.deepEqual(fixed.position, frame.position)
  near(fixed.target.x, 2.5)
  near(fixed.target.z, 5 - Math.sqrt(3) * 2.5)
})

test("从道具膨胀后的镜头进入时，自动构图仍使用原始高度", () => {
  const sign = new Group().add(new Mesh(new BoxGeometry(1, 4, 1)))
  const track = { mode: "aim", object: 0 }
  const aim = followSubject([sign], [track])
  sign.scale.y = 3
  sign.position.y = 1
  near(aim(0, 1, track, frame, 3, false).target.y, 2.7)
  sign.scale.y = 1
  sign.position.y = 0
  near(aim(0, 0, track, frame, 0, false).target.y, 1.7)
})

test("连续跟踪过滤小幅晃动，切机位或跳转不会继承上次播放的惯性", () => {
  const actor = new Group()
  const track = { mode: "aim", object: 0, point: frame.target, deadzone: 2, smooth: 0.3 }
  const aim = followSubject([actor], [track])
  aim(0, 0, track, frame, 0, true)
  actor.position.x = 0.01
  near(aim(0, 0, track, frame, 0.04, true).target.x, 0)
  actor.position.x = 3
  const moving = aim(0, 0, track, frame, 0.08, true)
  assert.ok(moving.target.x > 0 && moving.target.x < 3)
  near(aim(1, 0, track, frame, 0.12, true).target.x, 3)
  actor.position.x = -2
  near(aim(1, 0, track, frame, 0.16, false).target.x, -2)
})

test("拾取通过接触才跟随手骨，直接跳向片尾和回拖仍按原站位核对", () => {
  const person = createRiggedPerson("#777777")
  const hand = person.getObjectByName("leftHand")
  const prop = new Group()
  prop.add(new Mesh(new BoxGeometry(0.1, 0.1, 0.1)))
  const rest = hand.getWorldPosition(new Vector3())
  prop.position.copy(rest).addScalar(0.1)
  const initial = prop.position.clone()
  const cast = direct([person, prop], [
    plan(1, { ...range, start: 1, kind: "attach", target: 0, bone: "leftHand" }),
  ], new Map([[0, person]]))
  assert.deepEqual(cast.sample(3), [])
  near(prop.position.distanceTo(rest), 0)
  prop.position.copy(initial)
  cast.sample(0.5)
  near(prop.position.distanceTo(initial), 0)
  prop.position.set(8, 0, 0)
  assert.deepEqual(cast.sample(3), [1])
  near(prop.position.x, 8)
  cast.dispose()
})

test("贴地按脚底偏移和指定支撑面，线段与薄障碍相交时给出保留首尾的绕行建议", () => {
  function box(width, height, depth, y) {
    const group = new Group()
    group.add(new Mesh(new BoxGeometry(width, height, depth)))
    group.position.y = y
    return group
  }
  const groups = [box(0.4, 2, 0.4, 0), box(12, 1, 12, 1), box(0.02, 3, 1, 2.5)]
  const route = { points: [[-4, 1, 0], [0, 1, 0], [4, 1, 0]], jumps: [] }
  const result = groundRoute(groups, 0, 1, route, new Set())
  assert.deepEqual(result.detours, [1])
  assert.deepEqual(result.points[0], [-4, 2.5, 0])
  assert.deepEqual(result.points[2], [4, 2.5, 0])
  assert.ok(Math.abs(result.points[1][2]) > 0.5)
  assert.deepEqual(route.points[1], [0, 1, 0])
  const direct = { points: [route.points[0], route.points[2]], jumps: [] }
  assert.equal(groundRoute(groups, 0, 1, direct, new Set()).issue, "BLOCKED")
  assert.deepEqual(groundRoute(groups, 0, 1, { ...direct, jumps: [0] }, new Set()).detours, [])
  assert.equal(groundRoute(groups, 0, 1, { points: [[10, 0, 0]], jumps: [] }, new Set()).issue, "SURFACE")
})

test("胶囊人的坐跪站高度与镜头构图一致，姿态投影合并胸椎和双腿并可回拖", () => {
  const actor = capsulePerson("person", "#2188dd")
  const seated = capsulePerson("seatedPerson", "#2188dd")
  const kneeling = capsulePerson("kneelingPerson", "#2188dd")
  const height = group => new Box3().setFromObject(group).max.y
  near(height(actor), 1.74)
  near(height(seated), 1.31)
  near(height(kneeling), 1.17)
  const motion = { keyframes: [{ time: 0, hipsOffset: [0, 0, 0] }, {
    time: 1, hipsOffset: [0, -0.25, 0],
    rotations: { spine: [15, 0, 0], chest: [25, 0, 0], leftThigh: [60, 0, 0], rightThigh: [-20, 0, 0] },
  }] }
  const cast = direct([new Group().add(actor)], [plan(0, { ...range, kind: "pose", motion })], new Map([[0, actor]]))
  cast.sample(1)
  near(actor.getObjectByName("capsuleHips").position.y, 0.35)
  near(actor.getObjectByName("capsuleTorso").rotation.x, Math.PI * 40 / 180)
  near(actor.getObjectByName("capsuleLeg").rotation.x, Math.PI * 20 / 180)
  cast.sample(0)
  near(height(actor), 1.74)
  cast.dispose()
})

test("两人相向而行只记首次实质穿插，隐藏物体不参与，检查结束还原原时刻", async () => {
  const groups = [0, 1, 2].map(() => new Group().add(new Mesh(new BoxGeometry())))
  groups[2].visible = false
  const pose = time => {
    groups[0].position.x = time
    groups[1].position.x = 2 - time
  }
  const hits = await firstOverlaps(groups, 0, new Set([0, 1]), 0, 2, pose, () => true)
  assert.deepEqual(hits, [{ index: 1, time: 13 / 24 }])
  near(groups[0].position.x, 0)
  near(groups[1].position.x, 2)
})

test("地表贴合与渲染使用同一条网格对角线，不按双线性平均或水面判定地高", () => {
  const field = { size: 20, segments: 1, heights: [-2, 0, 0, 8], surfaces: [2, 0, 0, 0] }
  const surface = landscape(field)
  assert.equal(surface.children.length, 2)
  near(elevation(field, 0, 0), 0)
  near(elevation(field, -5, -5), -1)
  near(elevation(field, 5, 5), 4)
  assert.equal(elevation(field, 11, 0), undefined)
  const object = new Group().add(new Mesh(new BoxGeometry()))
  const result = groundRoute([object], 0, 1, { points: [[-5, 0, -5]], jumps: [] }, new Set(), field)
  assert.deepEqual(result.points, [[-5, -0.5, -5]])
})

test("未接触时后续动作保持静止，换站位后重新判断并恢复触发", () => {
  const actor = createRiggedPerson("#334455")
  const position = actor.getObjectByName("rightHand").getWorldPosition(new Vector3())
  const key = new Group().add(new Mesh(new BoxGeometry(0.1, 0.1, 0.1)))
  const door = new Group()
  const run = direct([actor, key, door], [
    plan(1, { ...range, kind: "attach", target: 0, bone: "rightHand", contactKey: "key" }),
    plan(2, { ...range, kind: "transform", waitFor: "key",
      keyframes: [{ time: 0, position: [0, 0, 0] }, { time: 2, position: [2, 0, 0] }] }),
  ], new Map([[0, actor]]))
  key.position.set(20, 0, 20)
  assert.deepEqual(run.sample(1), [1])
  near(door.position.x, 0)
  key.position.copy(position)
  assert.deepEqual(run.sample(1), [])
  near(door.position.x, 1)
  run.dispose()
})

test("部件飞散沿重力曲线运动，回拖后恢复原部件并隐藏衍生网格", () => {
  const root = new Group()
  const mesh = new Mesh(new BoxGeometry(1, 1, 1))
  const burst = plan(0, { ...range, kind: "effect", effect: "explosion", parts: ["node/0"] })
  const show = debris(root, [new Group().add(mesh)])
  assert.deepEqual(show([burst], 0.25, () => undefined), [])
  assert.equal(mesh.layers.mask, 0)
  assert.ok(root.children[0].matrix.elements[13] > 0)
  show([burst], undefined, () => undefined)
  assert.equal(root.children[0].visible, false)
  assert.equal(mesh.layers.mask, 1)
  burst.clips[0].parts = ["node/5"]
  assert.deepEqual(show([burst], 0.25, () => undefined), [0])
})

test("笔刷精度独立于地形，地格内部颜色与透明度正确，损坏数据拒绝解压", () => {
  const pixels = Buffer.alloc(257 ** 2 * 4)
  const pos = (100 * 257 + 50) * 4
  pixels.set([0, 1, 128, 255], pos)
  const packed = gzipSync(pixels)
  const field = {
    size: 32, segments: 1, heights: [0, 0, 0, 0], surfaces: [0, 0, 0, 0],
    surfacePaint: { segments: 256, data: packed.toString("base64"),
      styles: [{ surface: 1, color: "#ff0000" }, { surface: 2, color: "#00ff00" }] },
  }
  const map = landscape(field).children[0].material.map
  assert.deepEqual([...map.image.data.subarray(pos, pos + 4)], [127, 128, 0, 255])
  packed[packed.length - 8] ^= 1
  field.surfacePaint.data = packed.toString("base64")
  assert.throws(() => landscape(field), /内容不完整/)
})
