import { createHash } from "node:crypto"
import { strToU8, zipSync } from "fflate"
import assert from "node:assert/strict"
import test from "node:test"
import { editorModule, editorModuleUrl } from "./editor-test-module.mjs"

const { proposeMerge } = await editorModule("merge")
const { stageScene, cameraSheet, crossesAxis, historyCamera, retime } = await editorModule("staging")

test("历史机位按原镜身份定位，其他镜头的场景绑定和自由候选不能替代缺失机位", () => {
  const source = { camera: 0, shot: 2, shotId: "17" }
  const draft = {
    truman: { links: [source] },
    positions: { 17: {}, 21: { staging: { view: 0 } }, 22: {} },
    coverage: { mode: "locked" },
  }
  assert.deepEqual(historyCamera(draft, "17"), { primary: "scene", link: source, paired: true })
  assert.equal(historyCamera(draft, "21").primary, "stage")
  assert.equal(historyCamera(draft, "22").primary, "dialogue")
  draft.coverage.mode = "free"
  assert.equal(historyCamera(draft, "22").primary, "unset")
})

test("动作与站位可分开合并，不能拼接两人各自调整的坐标", () => {
  const base = {
    schema: 1, shots: [{ shot: { id: "6" }, action: "走" }],
    positions: { 6: { x: 0, z: 0, yaw: 0 } },
  }
  const mine = structuredClone(base)
  const latest = structuredClone(base)
  mine.positions[6].x = 2
  latest.shots[0].action = "跑"
  const preview = proposeMerge(base, mine, latest)
  assert.equal(preview.shots[0].action, "跑")
  assert.equal(preview.positions[6].x, 2)
  assert.equal(latest.positions[6].x, 0)
  latest.positions[6].z = 3
  assert.equal(proposeMerge(base, mine, latest), undefined)
})

test("保留异时标记，同一时码意见冲突或有人删点必须人工处理", () => {
  const base = { schema: 1, marks: [{ timeMs: 3000, note: "起点" }] }
  const mine = structuredClone(base)
  mine.marks[0].note = "慢放"
  const latest = structuredClone(base)
  latest.marks.push({ timeMs: 6000, note: "切镜" })
  assert.deepEqual(proposeMerge(base, mine, latest).marks.map(m => m.note), ["慢放", "切镜"])
  latest.marks[0].note = "加速"
  assert.equal(proposeMerge(base, mine, latest), undefined)
  latest.marks.shift()
  assert.equal(proposeMerge(base, mine, latest), undefined)
})

test("补机位沿用前镜轴侧和手动机位，镜头表保留短场原时码与工程版本", () => {
  const shots = ["11", "8", "27"].map((id, i) => ({
    shot: { id }, startMs: i * 200, endMs: (i + 1) * 200,
  }))
  const point = { x: 2, z: -1, yaw: 90 }
  const original = {
    shots, positions: { 11: { ...point, staging: { view: 6, extras: 3 } }, 8: point, 27: point },
  }
  const staged = stageScene(original)
  assert.equal(original.positions[8].staging, undefined)
  assert.deepEqual(staged.positions[11], original.positions[11])
  assert.equal(crossesAxis(staged.positions[11], staged.positions[8]), false)
  assert.equal(crossesAxis(staged.positions[8], staged.positions[27]), false)
  assert.notEqual(staged.positions[8].staging.view, staged.positions[27].staging.view)
  assert.deepEqual(stageScene(staged), staged)
  const sheet = cameraSheet(staged, "d", 9, "digest")
  assert.equal(sheet.revision, 9)
  assert.equal(sheet.digest, "digest")
  assert.deepEqual(sheet.shots.map(row => [row.shot.id, row.startMs, row.endMs]), [
    ["11", 0, 200], ["8", 200, 400], ["27", 400, 600],
  ])
})

test("相邻镜头分处舞台两侧才提示越轴，并发改动站位和机位须手动核对", () => {
  const base = stageScene({ shots: [{ shot: { id: "1" } }], positions: { 1: { x: 0, z: 0, yaw: 0 } } })
  const camera = structuredClone(base)
  const actor = structuredClone(base)
  actor.positions[1].z = 3
  camera.positions[1].staging.view = 3
  assert.equal(crossesAxis(base.positions[1], camera.positions[1]), false)
  camera.positions[1].staging.view = 5
  assert.equal(crossesAxis(base.positions[1], camera.positions[1]), true)
  assert.equal(proposeMerge(base, actor, camera), undefined)
})

test("单镜改时长平移后镜，合并动作不丢时码，两人调整不同时间线须复核", () => {
  const point = { x: 0, z: 0, yaw: 0 }
  const base = {
    shots: [1, 2, 3].map(id => ({ shot: { id }, action: "走", startMs: (id - 1) * 3000, endMs: id * 3000 })),
    positions: { 1: point, 2: point, 3: point },
  }
  const mine = retime(base, 1, 1250)
  const latest = structuredClone(base)
  latest.shots[2].action = "回头"
  const result = proposeMerge(base, mine, latest)
  assert.deepEqual(result.shots.map(s => [s.startMs, s.endMs, s.action]), [
    [0, 3000, "走"], [3000, 4250, "走"], [4250, 7250, "回头"],
  ])
  assert.deepEqual(proposeMerge(base, latest, mine), result)
  assert.equal(proposeMerge(base, mine, retime(base, 0, 5000)), undefined)
  assert.equal(base.shots[2].endMs, 9000)
})

test("并发绑定只允许整体平移镜头，不能拼接不同长度的场景和分镜", () => {
  const base = {
    shots: ["1", "2"].map((id, i) => ({ shot: { id }, action: "追", startMs: i * 3000, endMs: (i + 1) * 3000 })),
    positions: { 1: { x: 1, z: 0, yaw: 0 }, 2: { x: 2, z: 1, yaw: 90 } },
    truman: { scene: { objectId: "scene", sha256: "original" }, models: [], edits: [] },
  }
  const linked = structuredClone(base)
  linked.truman.links = [{ shotId: "2", camera: 0, shot: 1 }]
  const changed = retime(base, 1, 2000)
  assert.equal(proposeMerge(base, linked, changed), undefined)
  assert.equal(proposeMerge(base, changed, linked), undefined)
  const shifted = retime(base, 0, 1400)
  const merged = proposeMerge(base, linked, shifted)
  assert.deepEqual(merged.shots, shifted.shots)
  assert.deepEqual(merged.truman, linked.truman)
  assert.deepEqual(proposeMerge(base, shifted, linked), merged)
  const sheet = cameraSheet(merged, "draft", 6, "revision")
  assert.equal(sheet.shots[0].scene, undefined)
  assert.deepEqual(sheet.shots[1].scene, { sha256: "original", cameraIndex: 0, shotIndex: 1 })
})

test("不同对白可并行修订，同一段或修订理由分歧时不可自动覆盖", () => {
  const base = { lines: ["等等", "走吧"], description: "雨中", reason: "" }
  const mine = { ...base, lines: ["别走", "走吧"], reason: "语气" }
  const other = { ...base, lines: ["等等", "走"] }
  assert.deepEqual(proposeMerge(base, mine, other).lines, ["别走", "走"])
  assert.equal(proposeMerge(base, mine, { ...other, reason: "视角" }), undefined)
  assert.equal(proposeMerge(base, mine, { ...base, lines: ["停下", "走吧"] }), undefined)
})

const { readMix, prepareTrack } = await editorModule("../../app/(dashboard)/projects/[id]/studio/production/_components/audio-model")

test("冻结后重新编辑保留采样点与混音，素材版本或内容漂移都要求重新选择", () => {
  const source = { mediaId: "voice", mediaVersion: 2, sha256: "a".repeat(64) }
  const track = {
    media: source, srcInSample: 8000, srcOutSample: 32000, timelineStartSample: 1200, rate: 48000,
    envelope: { volumePercent: 60, fadeInSamples: 4000, fadeOutSamples: 20000 },
  }
  const mix = readMix({ id: "timeline", sequence: 11, body: { input: { audioTracks: [track], subtitles: [] } } })
  const row = mix.tracks[0]
  const media = [{ kind: "AUDIO", source }]
  assert.equal(mix.revision, 11)
  assert.deepEqual(prepareTrack(row, media).value, track)
  for (const change of [{ mediaVersion: 3 }, { sha256: "b".repeat(64) }]) {
    assert.equal(prepareTrack(row, [{ kind: "AUDIO", source: { ...source, ...change } }]).valid, false)
  }
  const tooLong = { ...row, values: row.values.with(5, "20001") }
  assert.equal(prepareTrack(tooLong, media).valid, false)
  assert.equal(prepareTrack({ ...row, values: row.values.with(3, "") }, media).valid, false)
})

test("接镜比较按动作落点和最终朝向计算，单圈等价，不把暖冷光变化当越轴", async () => {
  const { continuityNotes } = await editorModule("staging")
  const start = { x: 1, z: 1, yaw: 90, staging: { view: 1, extras: 1, motion: "WALK", light: "WARM" } }
  assert.deepEqual(continuityNotes(start, { ...start, x: 2.2 }), [])
  const turned = { ...start, staging: { ...start.staging, motion: "TURN" } }
  assert.deepEqual(continuityNotes(turned, { ...start, yaw: -90 }), [])
  assert.deepEqual(continuityNotes(turned, { ...start, yaw: -90, staging: { view: 11, extras: 1, light: "COOL" } }),
    ["灯光变化"])
  assert.deepEqual(continuityNotes(turned, { ...start, yaw: -90, staging: { ...start.staging, view: 6 } }), ["机位越轴"])
})

test("动作和灯光与同镜机位共同合并，避免并发版本把表演套到另一套机位", () => {
  const base = {
    schema: 1, shots: [{ shot: { id: "12" }, action: "入场" }],
    positions: { 12: { x: 0, z: 0, yaw: 0, staging: { view: 1, extras: 1 } } },
  }
  const local = structuredClone(base)
  const latest = structuredClone(base)
  local.positions[12].staging.motion = "TURN"
  latest.positions[12].staging.light = "COOL"
  assert.equal(proposeMerge(base, local, latest), undefined)
  assert.equal(proposeMerge(base, local, base).positions[12].staging.motion, "TURN")
})

test("试剪按原片帧排序，允许相邻半开区间，重叠不能入列，撤销后改选清除旧还原记录", async () => {
  const { changeRepairs } = await editorModule("../../app/(dashboard)/projects/[id]/studio/production/_components/repair-list")
  const append = (state, start, end) => changeRepairs(state, { type: "append", item: { start, end } })
  const first = append({ previous: [], edits: [], next: [] }, 40, 50)
  const earlier = append(first, 30, 40)
  assert.deepEqual(earlier.edits.map(item => item.start), [30, 40])
  assert.equal(append(earlier, 29, 31), earlier)
  const back = changeRepairs(earlier, { type: "undo" })
  assert.deepEqual(back.edits, first.edits)
  assert.deepEqual(changeRepairs(back, { type: "redo" }).edits, earlier.edits)
  const different = append(back, 0, 12)
  assert.equal(changeRepairs(different, { type: "redo" }), different)
  let full = different
  for (let n = 0; n < 6; n++) {
    full = append(full, n + 50, n + 51)
  }
  assert.equal(append(full, 60, 70), full)
})

test("音量关键点跟随片段重开，拒绝重复位置、片段端点和超限增益", () => {
  const source = { mediaId: "voice", mediaVersion: 1, sha256: "a".repeat(64) }
  const points = [{ offset: 12000, volumePercent: 0 }, { offset: 36000, volumePercent: 200 }]
  const track = {
    media: source, srcInSample: 24000, srcOutSample: 72000, timelineStartSample: 0, rate: 48000,
    envelope: { volumePercent: 60, fadeInSamples: 0, fadeOutSamples: 0, points },
  }
  const mix = readMix({ id: "timeline", sequence: 2, body: { input: { audioTracks: [track], subtitles: [] } } })
  const row = mix.tracks[0]
  const media = [{ kind: "AUDIO", source }]
  assert.deepEqual(prepareTrack(row, media).value, track)
  for (const change of [{ offset: "12000" }, { offset: "48000" }, { volume: "201" }, { volume: "" }]) {
    const invalid = [row.points[0], { ...row.points[1], ...change }]
    assert.equal(prepareTrack({ ...row, points: invalid }, media).valid, false)
  }
})

test("淡黑转场按播放顺序冻结，切点任一侧换片、同位置重复都要重新核对", async () => {
  const { prepareDips } = await editorModule("../../app/(dashboard)/projects/[id]/studio/production/_components/video-model")
  const clips = ["a", "b", "c"].map(regionId => ({ regionId }))
  const dips = [{ fromRegion: "a", toRegion: "b", frames: 6 }, { fromRegion: "b", toRegion: "c", frames: 3 }]
  const rows = readMix({ body: { input: { audioTracks: [], subtitles: [], dips } } }).dips
  assert.deepEqual(prepareDips(clips, rows.toReversed()).value, dips)
  assert.equal(prepareDips(clips, [...rows, rows[0]]).valid, false)
  assert.equal(prepareDips(clips.with(1, { regionId: "d" }), rows).valid, false)
})

const { requiredModels, adjust } = await editorModule("truman")

test("同路径模型复用，同名但位于不同目录的模型分别登记，外部模型不能加载", () => {
  const asset = path => ({ asset: { kind: "model", path } })
  const scene = { version: 1, objects: [asset("assets/a/door.glb"), asset("assets/b/door.glb"), asset("assets/a/door.glb")] }
  assert.deepEqual(requiredModels(JSON.stringify(scene)), ["assets/a/door.glb", "assets/b/door.glb"])
  scene.objects.push(asset("https://invalid.example/door.glb"))
  assert.throws(() => requiredModels(JSON.stringify(scene)), /独立 GLB/)
})

test("导入场景与分镜文案可并行编辑，两份不同场景调整必须保留冲突", () => {
  const base = {
    schema: 1, shots: [{ shot: { id: "1" }, action: "站定" }], positions: { 1: { x: 0, z: 0, yaw: 0 } },
    truman: { scene: { objectId: "scene" }, models: [], edits: [] },
  }
  const mine = structuredClone(base)
  const latest = structuredClone(base)
  const move = { axis: "x", index: 0, value: 1 }
  mine.truman.edits = adjust([], move, 0)
  latest.shots[0].action = "回头"
  const merged = proposeMerge(base, mine, latest)
  assert.equal(merged.shots[0].action, "回头")
  assert.deepEqual(merged.truman.edits, [move])
  latest.truman.edits = adjust([], { ...move, value: 2 }, 0)
  assert.equal(proposeMerge(base, mine, latest), undefined)
  assert.deepEqual(adjust(mine.truman.edits, { ...move, value: 0 }, 0), [])
})

const { rehearsal } = await editorModule("rehearsal", {
  "./performance-source": await editorModuleUrl("performance-source", { zod: import.meta.resolve("zod") }),
})
test("天气分层与物体粒子按原轨道时钟投影，特效不能挤掉同时播放的变换", () => {
  const common = { start: 2, sourceIn: 1, sourceOut: 3, sourceDuration: 4, rate: 2 }
  const scene = {
    objects: [{ id: "torch", visible: true, asset: { shape: "box" } }],
    weather: { intensity: 0.75, wind: 0.25, layers: { rain: 0.8, snow: 0, clouds: 1, fog: 0.4 } },
    life: { enabled: true, tracks: [{ id: "burn", objectId: "torch", controller: "object", points: [[0, 0, 0]], clips: [
      { ...common, id: "fx", kind: "effect", effect: "fire", intensity: 1.5 },
      { ...common, id: "move", kind: "transform", keyframes: [
        { time: 0, position: [0, 0, 0] }, { time: 3, position: [1, 0, 0] },
      ] },
    ] }] },
  }
  const data = rehearsal(scene)
  assert.deepEqual(data.plans[0].clips.map(clip => [clip.kind, clip.start, clip.end]),
    [["effect", 2, 3], ["transform", 2, 3]])
  assert.equal(data.plans[0].clips[0].intensity, 1.5)
  assert.ok(Math.abs(data.climate.rain - 0.6) < 1e-8)
  assert.ok(Math.abs(data.climate.mist - 0.3) < 1e-8)
})

const { cameraProgram, currentCue } = await editorModule("program")

test("整场连播按优先级与开始时间选机位，切换点归后段，未覆盖处为黑场", () => {
  const scene = { objects: [], cameras: [
    { name: "主", shots: [{ start: 0, end: 4 }] },
    { name: "近", shots: [{ start: 2, end: 3 }] },
    { name: "高", shots: [{ start: 1, end: 2.5, front: 1, note: "高位视角" }] },
    { name: "停用", enabled: false, shots: [{ start: 0, end: 30, front: 99 }] },
    { name: "收尾", shots: [{ start: 5, end: 6 }] },
  ] }
  const timeline = cameraProgram(scene, rehearsal(scene))
  assert.deepEqual(timeline.cues.map(c => [c.start, c.end, c.label]), [
    [0, 1, "主"], [1, 2.5, "高"], [2.5, 3, "近"], [3, 4, "主"], [4, 5, "黑场"], [5, 6, "收尾"],
  ])
  assert.equal(currentCue(timeline, 1).note, "高位视角")
  assert.equal(currentCue(timeline, 2.5).camera, 1)
  assert.equal(currentCue(timeline, 4).shot, -1)
  assert.equal(timeline.end, 6, "无人物轨道的短场不延长到十秒")
})

const actors = ["a", "b", "c"].map(id => ({ id, visible: true, asset: { shape: "riggedPerson" } }))
const route = {
  id: "actor", objectId: "a", points: [[0, 0, 0], [2, 0, 0], [2, 0, 5]],
  speed: 2, events: [{ at: 1, seconds: 1.5, action: "observe", target: "b" }], teleports: [1],
}

test("旧动线保留停留和瞬移时刻，跨午夜排期从首个演绎开始计算", () => {
  const source = { objects: actors, time: { hour: 23.5 }, life: { enabled: true, tracks: [
    { ...route, startAt: 86399 },
    { ...route, id: "second", objectId: "b", startAt: 2, segmentSeconds: [3] },
  ] } }
  const snapshot = structuredClone(source)
  const result = rehearsal(source)
  assert.deepEqual(result.plans.map(p => p.start), [0, 3])
  assert.deepEqual(result.plans[0].clips.map(c => [c.kind, c.start, c.end]), [
    ["move", 0, 1], ["pose", 1, 2.5], ["move", 2.5, 2.5],
  ])
  assert.equal(result.plans[0].clips[1].target, 1)
  assert.equal(result.duration, 7.5)
  assert.deepEqual(source, snapshot)
})

test("裁过且变速的显式片段覆盖旧事件，跟踪能引用第一件物体，跳过外部动作时有提示", () => {
  const clip = { id: "run", start: 1, sourceIn: 1, sourceOut: 5, sourceDuration: 6, rate: 2 }
  const result = rehearsal({
    objects: actors, cameras: [{ track: { objectId: "a", mode: "follow" } }],
    life: { enabled: true, tracks: [
      { ...route, clips: [{ ...clip, kind: "move", points: [[0, 0, 0], [6, 0, 0]] }] },
      { ...route, id: "other", objectId: "b", clips: [{ ...clip, kind: "pose", animation: "library" }] },
    ] },
  })
  assert.equal(result.directors[0].track.object, 0)
  assert.equal(result.plans.length, 1)
  assert.equal(result.duration, 3)
  assert.equal(result.plans[0].clips[0].duration, 6)
  assert.deepEqual(result.omitted, ["外部动作库轨道"])
})

test("拒绝悬空跟踪、无效骨骼、重复时间、同主体双轨及道具循环附着", () => {
  assert.throws(() => rehearsal({ objects: [{ ...actors[0], id: 3 }] }), /场景物体/)
  assert.throws(() => rehearsal({ objects: [...actors, { ...actors[1], id: " a " }] }), /场景物体/)
  const invalid = (tracks, track) => rehearsal({
    objects: actors, life: { enabled: true, tracks }, cameras: [{ track }],
  })
  const animated = rotations => ({ ...route, events: [{ at: 1, motion: { keyframes: rotations } }] })
  const attach = (objectId, targetId) => ({
    id: objectId, objectId, controller: "object", points: [[0, 0, 0]],
    clips: [{ id: "clip", kind: "attach", targetId, start: 0, sourceIn: 0, sourceOut: 1, sourceDuration: 1, rate: 1 }],
  })
  assert.throws(() => invalid([], { mode: "aim", objectId: "x" }), /场景物体/)
  assert.throws(() => invalid([route, { ...route, id: "two" }]), /重复/)
  const first = { time: 0, rotations: { head: [0, 0, 0] } }
  assert.throws(() => invalid([animated([first, first])]), /关键帧/)
  assert.throws(() => invalid([animated([first, { time: 1, rotations: { missing: [0, 1, 2] } }])]), /关键帧/)
  assert.throws(() => invalid([attach("a", "b"), attach("b", "a")]), /循环附着/)
})

test("道具按表演片段的开始时刻跨轨触发，连续触发与文件顺序和道具定时无关", () => {
  const prop = (id, source, delay) => ({
    id, objectId: id, controller: "object", points: [[0, 0, 0]], startAt: 80,
    clips: [{
      id: "turn", kind: "transform", start: delay, rate: 1, sourceDuration: 2, sourceIn: 0, sourceOut: 2,
      trigger: source, keyframes: [{ time: 0, rotation: [0, 0, 0] }, { time: 2, rotation: [0, 60, 0] }],
    }],
  })
  const actor = { ...route, startAt: 0 }
  const sign = prop("b", { trackId: "actor", clipId: "event1" }, 0.25)
  const lamp = prop("c", { trackId: "b", clipId: "turn" }, 0.5)
  const run = tracks => rehearsal({ objects: actors, life: { enabled: true, tracks }, time: { hour: 0 } })
  const scene = run([lamp, sign, actor])
  assert.equal(scene.duration, 3.75)
  const starts = new Map(scene.plans.map(p => [p.object, p.start + p.clips[0].start]))
  assert.equal(starts.get(1), 1.25)
  assert.equal(starts.get(2), 1.75)
  assert.equal(run([actor, sign, lamp]).duration, 3.75)
  const muted = run([{ ...actor, enabled: false }, sign, lamp])
  assert.equal(muted.duration, 0)
  assert.deepEqual(muted.omitted, ["触发源未参与预演的片段"])
  assert.throws(() => run([actor, prop("b", { trackId: "actor", clipId: "move2" }, 0)]), /触发源/)
  assert.throws(() => run([lamp, prop("b", { trackId: "c", clipId: "turn" }, 0)]), /循环触发/)
})

const { framing, lookPlan, artManifest, newLook } = await editorModule("../../features/art/direction")

test("机位按原相机坐标取景，俯拍和左侧不能镜像，焦距不改变镜距分档", () => {
  const look = newLook({ x: 20, y: 10, w: 512, h: 256 })
  look.camera = { azimuth: -90, elevation: 60, distance: 48, lens: 24 }
  const plan = lookPlan(look)
  assert.deepEqual(plan.coordinates, [-2.4, 4.157, 0])
  assert.match(plan.prompt, /24 mm 等效焦距，中景/)
  assert.deepEqual([35, 36, 69, 70].map(distance => framing({ ...look.camera, distance })),
    ["近景", "中景", "中景", "远景"])
})

test("同一原图的两套取景保留各自裁区与轮廓光，外发参考按原图、标注图排序", () => {
  const first = newLook({ x: 0, y: 0, w: 180, h: 240 })
  first.camera.azimuth = -180
  const second = newLook({ x: 10, y: 20, w: 180, h: 240 })
  second.rim = { azimuth: 90, elevation: 0, brightness: 0, color: "#0077ff" }
  const snap = { documentId: "doc", revision: 3, contentDigest: "a".repeat(64), media: [{ mediaId: "original" }] }
  const draft = {
    width: 400, height: 300, crop: second.crop, looks: [first, second],
    retouch: { prompt: "改成蓝色", mask: [{ size: 10, erase: false, points: [[5000, 5000]] }] },
  }
  const plan = artManifest(snap, draft, "source.jpg", true)
  assert.deepEqual(plan.looks.map(look => look.crop.x), [0, 10])
  assert.deepEqual(plan.looks[0].coordinates, [0, 0, -4.8])
  assert.doesNotMatch(plan.looks[0].prompt, /轮廓光/)
  assert.match(plan.looks[1].prompt, /轮廓光从 \(1, 0, 0\).*#0077ff，强度 0%/)
  assert.deepEqual(plan.retouch.images, ["source.jpg", "guide.png"])
  assert.match(plan.retouch.prompt, /改成蓝色$/)
  // 擦除全部笔画时仍可归档，不能给下游发送不存在的标注图。
  const erased = { ...draft, retouch: { ...draft.retouch, mask: [] } }
  assert.deepEqual(artManifest(snap, erased, "source.jpg", false).retouch, { mode: "empty", selection: "mask.png" })
})

const layerModule = await editorModuleUrl("art-layers")
const { readArtArchive } = await editorModule("../../features/art/archive", {
  fflate: import.meta.resolve("fflate"), "@/lib/editor/art-layers": layerModule,
})

test("分层包只能恢复同一造型的原图，保留修订原始字节，不用外部清单改写当前分支", async () => {
  const hash = bytes => createHash("sha256").update(bytes).digest("hex")
  const layers = strToU8('{ "schema":1, "layers":[], "width":1, "height":1, "crop":{"x":0,"y":0,"w":1,"h":1} }')
  const image = strToU8("original")
  const snapshot = {
    documentId: "A", subject: { kind: "assetItem", id: "23", version: 1 }, revision: 3,
    media: [{ mediaId: "file", version: 1, sha256: hash(image) }], contentDigest: "a".repeat(64),
  }
  const manifest = {
    documentId: "B", subject: snapshot.subject, revision: 7, original: "source.png",
    source: snapshot.media[0], contentDigest: hash(layers),
  }
  function archive(extra = {}, level = 0) {
    return new Blob([zipSync({
      "layers.json": layers, "source.png": image, "plan.json": strToU8(JSON.stringify(manifest)), ...extra,
    }, { level })])
  }
  const { body, revision } = await readArtArchive(archive(), snapshot)
  assert.equal(revision, 7)
  assert.deepEqual(new Uint8Array(await body.arrayBuffer()), layers)
  await assert.rejects(readArtArchive(archive(), { ...snapshot, subject: { ...snapshot.subject, id: "24" } }), /造型/)
  await assert.rejects(readArtArchive(archive(), { ...snapshot, media: [{ ...snapshot.media[0], version: 2 }] }), /原图版本/)
  await assert.rejects(readArtArchive(archive(), { ...snapshot, contentDigest: hash(layers) }), /无需导入/)
  await assert.rejects(readArtArchive(archive({ "source.png": strToU8("different") }), snapshot), /损坏/)
  await assert.rejects(readArtArchive(archive({ "layers.json": strToU8('{"schema":1,"layers":[]}') }), snapshot), /损坏/)
  await assert.rejects(readArtArchive(archive({ "../guide.png": image }), snapshot), /分层包/)
  await assert.rejects(readArtArchive(archive({}, 6), snapshot), /分层包/)
})

const { alignLayer, fitLayer, neighbor, layerImages, attachImages, checkCapacity, bitmap } = await import(layerModule)
const { seal, unseal, accessKey } = await editorModule("local-recovery", { "./art-layers": layerModule })

test("美术本地副本保留未上传的隐藏图层，恢复时用原修订核对，不能套在同修订号的其他原图上", async () => {
  const bytes = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFgAI/ScLttAAAAABJRU5ErkJggg==", "base64")
  const sha256 = createHash("sha256").update(bytes).digest("hex")
  const base = { schema: 1, width: 1, height: 1, crop: { x: 0, y: 0, w: 1, h: 1 }, layers: [] }
  const snapshot = { revision: 2, contentDigest: "art-base", layerFiles: [] }
  const value = { ...base, layers: [
    { kind: "image", x: 0, y: 0, w: 1, h: 1, opacity: 100, visible: false, sha256 },
  ] }
  attachImages(value, new Map([[sha256, bitmap(new Uint8Array(bytes))]]))
  const access = await accessKey({
    enabled: true, key: Buffer.from(crypto.getRandomValues(new Uint8Array(32))).toString("base64"), bucket: "art",
  })
  const row = await seal(access, "window", snapshot, {
    operation: "add", digest: snapshot.contentDigest, shot: "", timeMs: 0, value,
  })
  const restored = await unseal(access, row, snapshot, base)
  const file = layerImages(restored.value).get(sha256)
  assert.equal(restored.value.layers[0].visible, false)
  assert.deepEqual(Buffer.from(await file.blob.arrayBuffer()), bytes)
  await assert.rejects(unseal(access, row, { ...snapshot, contentDigest: "other" }, base), /原修订/)
})

test("图层九宫格按非零裁区定位，奇数余量取整，窄边留白不能把原件推出画面", () => {
  const frame = { x: 17, y: 7, w: 121, h: 83 }
  const rect = { w: 30, h: 40 }
  assert.deepEqual(Array.from({ length: 9 }, (_, i) => alignLayer(frame, rect, i)), [
    { x: 33, y: 23 }, { x: 63, y: 23 }, { x: 92, y: 23 },
    { x: 33, y: 29 }, { x: 63, y: 29 }, { x: 92, y: 29 },
    { x: 33, y: 34 }, { x: 63, y: 34 }, { x: 92, y: 34 },
  ])
  assert.deepEqual(alignLayer(frame, { w: 120, h: 83 }, 8), { x: 18, y: 7 })
  assert.deepEqual(fitLayer(frame, 30, 40, true), { w: 62, h: 83, x: 47, y: 7 })
  assert.deepEqual(fitLayer(frame, 30, 40, false), { w: 30, h: 40, x: 63, y: 29 })
  assert.deepEqual(fitLayer({ x: 0, y: 0, w: 1, h: 1 }, 4096, 1, true), { w: 1, h: 1, x: 0, y: 0 })
})

test("重排背景和前景不能跨过原图，隐藏图层仍保留相对次序", () => {
  const layers = [{ kind: "text" }, { kind: "background" }, { kind: "fill", visible: false },
    { kind: "background" }, { kind: "image" }]
  assert.equal(neighbor(layers, 1, 1), 3)
  assert.equal(neighbor(layers, 1, -1), -1)
  assert.equal(neighbor(layers, 4, -1), 2)
  assert.equal(neighbor(layers, 3, 1), -1)
})

test("相同图层多次排版只带一份原件，隐藏图层均可找回，替换或遗漏原件拒绝导入", async () => {
  const hash = bytes => createHash("sha256").update(bytes).digest("hex")
  const source = strToU8("original")
  const picture = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFgAI/ScLttAAAAABJRU5ErkJggg==", "base64")
  const sha256 = hash(picture)
  const common = { x: 0, y: 0, w: 1, h: 1, opacity: 100, visible: true, sha256 }
  const draft = { schema: 1, width: 2, height: 1, crop: { x: 0, y: 0, w: 2, h: 1 }, layers: [
    { ...common, kind: "image" }, { ...common, kind: "background", visible: false, x: 1 },
  ] }
  const json = JSON.stringify(draft)
  const snapshot = {
    subject: { kind: "assetItem", id: "89", version: 3 }, media: [{ mediaId: "ab", version: 1, sha256: hash(source) }],
  }
  const file = "layers/" + sha256 + ".png"
  const plan = { subject: snapshot.subject, original: "source.png", source: snapshot.media[0], revision: 5,
    contentDigest: hash(json), layerFiles: [{ file, sha256, width: 1, height: 1 }] }
  const pack = extra => new Blob([zipSync({ "plan.json": strToU8(JSON.stringify(plan)), "source.png": source,
    "layers.json": strToU8(json), ...extra }, { level: 0 })])
  const { images } = await readArtArchive(pack({ [file]: picture }), snapshot)
  attachImages(draft, images)
  assert.equal(JSON.stringify(draft), json)
  assert.equal(layerImages(draft).size, 1)
  assert.equal(layerImages({ layers: [{ ...draft.layers[1], visible: true }] }).get(sha256).blob.size, picture.length)
  const wrong = Buffer.from(picture)
  wrong[45] ^= 1
  await assert.rejects(readArtArchive(pack({ [file]: wrong }), snapshot), /图层原件已损坏/)
  await assert.rejects(readArtArchive(pack({}), snapshot), /分层包/)
  await assert.rejects(readArtArchive(pack({ [file]: picture, ["layers/" + hash(wrong) + ".png"]: wrong }), snapshot), /分层包/)
})

test("图层尺寸和像素数在解码前受限，不能把多帧和带方向的图层当作静态底图", () => {
  const header = new Uint8Array(45)
  header.set([137, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82])
  const data = new DataView(header.buffer)
  data.setUint32(16, 4097)
  data.setUint32(20, 4096)
  assert.throws(() => bitmap(header), /边长/)
  data.setUint32(16, 4096)
  const image = bitmap(header)
  assert.throws(() => checkCapacity(new Map([["a", image], ["b", image], ["c", image]])), /像素/)
  for (const tag of ["acTL", "eXIf"]) {
    header.set(strToU8(tag), 37)
    assert.throws(() => bitmap(header), /静态/)
  }
})

const { cameraMove, addMovement, changeMotion, directedScene, validateCamera } = await editorModule("scene-motion")
const { performerChannels } = await editorModule("scene-channels")
const fixedFrame = { position: { x: 0, y: 2, z: 10 }, target: { x: 0, y: 2, z: 0 }, focalLength: 50 }

test("推拉沿视线，横移与升降受距离限制，环绕不改变半径，变焦不超过 200 mm", () => {
  const last = kind => cameraMove(fixedFrame, kind).at(-1)
  assert.equal(last("push").z, 6.5)
  assert.equal(last("pull").z, 13.5)
  assert.equal(last("truckLeft").x, -3)
  assert.equal(last("truckRight").x, 3)
  assert.equal(last("craneUp").y, 4.5)
  assert.ok(Math.abs(last("craneDown").y - 0.4) < 1e-6)
  for (const sign of [-1, 1]) {
    const path = cameraMove(fixedFrame, sign === 1 ? "orbitRight" : "orbitLeft")
    assert.equal(path.length, 5)
    assert.ok(path.every(p => Math.abs(Math.hypot(p.x, p.z) - 10) < 1e-6 && p.y === 2))
    assert.ok(Math.abs(Math.atan2(path.at(-1).x, path.at(-1).z) * 180 / Math.PI - sign * 40) < 1e-6)
  }
  assert.equal(last("panLeft").pan, -35)
  assert.equal(last("panRight").pan, 35)
  assert.equal(cameraMove({ ...fixedFrame, focalLength: 165 }, "zoomIn").at(-1).focal, 200)
})

test("静态短镜头可叠加移动和摇镜，调整后逐项撤回；不改变身份、时长或原有关键帧", () => {
  const shot = { id: "line1", start: 2, end: 8, frame: fixedFrame, keys: [] }
  const source = { cameras: [{ shots: [shot] }] }
  const world = { edits: [], links: [{ shotId: "12", camera: 0, shot: 0 }] }
  const push = addMovement(source, world, 0, 0, "push")
  const current = directedScene(source, push.motion)
  assert.throws(() => addMovement(current, push, 0, 0, "pull"), /还原/)
  const both = addMovement(current, push, 0, 0, "panRight")
  const root = "/cameras/0/shots/0"
  const next = changeMotion(source, both, { [root + "/keys/1/pan"]: 90, [root + "/path/1/y"]: 3 })
  const result = directedScene(source, next.motion).cameras[0].shots[0]
  assert.equal(result.keys[1].pan, 90)
  assert.equal(result.path[1].y, 3)
  assert.deepEqual([result.id, result.start, result.end], ["line1", 2, 8])
  assert.deepEqual(Object.keys(next.motion).sort(), [root + "/keys", root + "/path"])
  assert.equal(directedScene(source, both.motion).cameras[0].shots[0].keys[1].pan, 35)
  assert.deepEqual(shot.keys, [])
  assert.equal(shot.path, undefined)
  const restored = changeMotion(source, next, { [root + "/keys"]: undefined, [root + "/path"]: undefined })
  assert.deepEqual(restored, world)
  const invalid = changeMotion(source, next, { [root + "/keys/1/at"]: 0 })
  assert.throws(() => validateCamera(directedScene(source, invalid.motion), 0, 0), /时间不能重合/)
  const singular = directedScene(source, { [root + "/frame/position/z"]: 0 })
  assert.throws(() => validateCamera(singular, 0, 0), /注视点/)
})

test("调整演员走位重算按速度排期的动作，与道具触发保持同步，已保存姿态独立可恢复", () => {
  const track = {
    id: "walk", objectId: "a", points: [[0, 0, 0], [2, 0, 0]], speed: 2,
    events: [{ at: 1, clipId: "wave", seconds: 1, motion: { keyframes: [
      { time: 0, rotations: { leftHand: [0, 0, 0] } }, { time: 1, rotations: { leftHand: [0, 0, 60] } },
    ] } }],
  }
  const prop = { id: "sign", controller: "object", objectId: "b", points: [[0, 0, 0]], clips: [
    { id: "rise", kind: "transform", sourceDuration: 1, start: 0, sourceIn: 0, sourceOut: 1, rate: 1,
      trigger: { trackId: "walk", clipId: "wave" }, keyframes: [
        { time: 0, position: [0, 0, 0] }, { time: 1, position: [0, 1, 0] },
      ] },
  ] }
  const source = { objects: actors, life: { enabled: true, tracks: [track, prop] } }
  const fields = performerChannels(track, 0)
  const x = fields[0].panels[1].fields[0].name
  const z = fields[2].panels[0].fields[2].name
  const lift = performerChannels(prop, 1)[0].panels[1].fields[1].name
  const next = changeMotion(source, { edits: [] }, { [x]: 6, [z]: 90, [lift]: 2 })
  const [actor, sign] = rehearsal(directedScene(source, next.motion)).plans
  assert.equal(actor.clips[1].start, 3)
  assert.equal(actor.clips[1].motion.keyframes[1].rotations.leftHand[2], 90)
  assert.equal(sign.clips[0].start, 3)
  assert.equal(sign.clips[0].keyframes[1].position[1], 2)
  assert.equal(rehearsal(source).plans[1].clips[0].start, 1)
  assert.deepEqual(changeMotion(source, next, { [x]: 2, [z]: 60, [lift]: 1 }), { edits: [] })
})

const { checkCrossings, shiftTake } = await editorModule("scene-axis", {
  "./scene-motion": await editorModuleUrl("scene-motion"),
})

test("按当时两人的站位判轴，略过贴轴和过近的切入点。纠正平移整段，保留目标与镜头身份", () => {
  const cues = [0, 1, 2, 3].map((shot, i) => ({ camera: 0, shot, start: i * 2, end: i * 2 + 2 }))
  const { measured, crossings } = checkCrossings(cues, [
    [-1, 0, 1, 0, 0, 5], [-1, 0, 1, 0, 0, -0.1],
    [0, 1, 0, 1.1, 6, 2], [0, -1, 0, 1, 6, 2],
  ])
  assert.equal(measured, 2)
  assert.deepEqual(crossings, [{ cue: cues[3], dx: -12, dz: 0 }])
  const take = {
    id: "right", frame: { ...fixedFrame, position: { x: 6, y: 2, z: 2 } },
    path: [{ x: 6, y: 2, z: 2 }, { x: 7, y: 3, z: 1 }],
  }
  const source = { cameras: [{ shots: [{}, {}, {}, take] }] }
  const next = shiftTake(source, { edits: [] }, source, crossings[0])
  const shifted = directedScene(source, next.motion).cameras[0].shots[3]
  assert.deepEqual(shifted, {
    id: "right", frame: { ...fixedFrame, position: { x: -6, y: 2, z: 2 } },
    path: [{ x: -6, y: 2, z: 2 }, { x: -5, y: 3, z: 1 }],
  })
  assert.equal(take.path[0].x, 6)
  assert.throws(() => shiftTake(source, { edits: [] }, source, { ...crossings[0], dx: 10000 }), /超出/)
})

test("闭合走位首尾联动，保留中间事件；开放路线不能吞掉末点动作", async () => {
  const { validateWalk } = await editorModule("scene-motion")
  const loop = { life: { tracks: [{ points: [[0, 0, 0], [2, 0, 0], [0, 0, 0]] }] } }
  const last = "/life/tracks/0/points/2/0"
  const next = changeMotion(loop, { edits: [] }, { [last]: 1 })
  const changed = directedScene(loop, next.motion)
  assert.deepEqual(changed.life.tracks[0].points, [[1, 0, 0], [2, 0, 0], [1, 0, 0]])
  assert.doesNotThrow(() => validateWalk(loop, changed, 0))
  assert.deepEqual(changeMotion(loop, next, { [last]: undefined }), { edits: [] })
  const open = { life: { tracks: [{ points: [[0, 0, 0], [2, 0, 0], [4, 0, 0]] }] } }
  assert.throws(() => validateWalk(open, directedScene(open, { [last]: 0 }), 0), /闭合状态/)
})

const { compareDialogue, dialogueSheet, parseWindows, planDialogue, speakerNames } = await editorModule("dialogue")

function dialogueScene(ends) {
  return {
    schema: 1,
    shots: ends.map((endMs, index) => ({
      shot: { kind: "shot", id: ["31", "8", "27", "42"][index], version: 2 },
      startMs: index === 0 ? 0 : ends[index - 1], endMs, cameraId: "cam_" + index,
    })),
    sourceWindows: ends.map(endMs => ({ endMs, dialogue: "" })),
    positions: {},
  }
}

test("5 至 9 秒无对白双人戏保持时长，锁时保留逐镜身份，自由切分也不补到十秒", () => {
  for (let end = 5000; end <= 9000; end += 1000) {
    const draft = dialogueScene([1000, 3100, end])
    const locked = planDialogue(draft, "locked", ["甲", "乙"], ["", "", ""])
    assert.deepEqual(locked.cuts.map(row => [row.id, row.startMs, row.endMs]), [
      ["31", 0, 1000], ["8", 1000, 3100], ["27", 3100, end],
    ])
    const plan = planDialogue(draft, "free", ["甲", "乙"], ["", "", ""])
    assert.deepEqual(plan.cuts.map(row => row.camera), [0, 1, 2, 0])
    assert.equal(plan.cuts.at(-1).endMs, end)
    assert.equal(compareDialogue(draft, plan).deltaMs, 0)
  }
})

test("十四秒三镜对白自由排成四段，区分时间重叠与台词出处，拆并都能回到原镜", () => {
  const draft = dialogueScene([3000, 8000, 14000])
  const windows = ["", "林：" + "甲".repeat(17), "周：" + "乙".repeat(18)]
  const original = structuredClone(draft)
  const names = speakerNames(windows)
  const locked = planDialogue(draft, "locked", names, windows)
  const plan = planDialogue(draft, "free", names, windows)
  assert.deepEqual(draft, original)
  assert.deepEqual(locked.cuts.map(row => [row.camera, row.endMs]), [[0, 3000], [1, 8000], [2, 14000]])
  const sheet = dialogueSheet({ ...draft, coverage: plan }, "branch", 3, "digest")
  assert.equal(sheet.digest, "digest")
  assert.equal(sheet.revision, 3)
  assert.equal(sheet.deltaMs, 850)
  assert.deepEqual(sheet.cuts.map(row => [row.camera, row.startMs, row.endMs, row.overlaps]), [
    [0, 0, 2500, ["31"]], [1, 2500, 7550, ["31", "8"]],
    [2, 7550, 12850, ["8", "27"]], [0, 12850, 14850, ["27"]],
  ])
  assert.equal(sheet.cuts[1].window, 1)
  assert.equal(sheet.cuts[1].text, windows[1])
  assert.equal(new Set(sheet.cuts.map(row => row.id)).size, 4)
  assert.ok(sheet.cuts.every(row => !["31", "8", "27"].includes(row.id)))
  assert.deepEqual(sheet.originals[1].candidates, [plan.cuts[1].id, plan.cuts[2].id])
  assert.deepEqual(sheet.cameras.map(row => row.focalLength), [30, 45, 45])
  assert.ok(sheet.cameras.every(row => row.position.z > 0))
})

test("原时码与试排时码分开，端点相接不算重叠，两边多出的镜头均显式保留", () => {
  const original = dialogueScene([2500, 6000, 12000])
  const draft = retime(original, 0, 500)
  assert.throws(() => planDialogue(draft, "locked", ["甲", "乙"], ["", "", ""]), /时长已调整/)
  const short = planDialogue(draft, "free", ["甲", "乙"], ["甲：走", "", ""])
  const report = compareDialogue(draft, short)
  assert.equal(report.deltaMs, -6000)
  assert.deepEqual(report.cuts[1].sources.map(row => row.shot.id), ["8"])
  assert.deepEqual(report.originals[2].candidates, [])
  const large = planDialogue(draft, "free", ["甲", "乙"], ["", "甲：" + "字".repeat(60), "乙：嗯"])
  assert.deepEqual(compareDialogue(draft, large).cuts.at(-1).sources, [])
})

test("演员提示与画外音取景，反应镜头不带对白，不能截断或循环分配第三人", () => {
  const windows = ["【小林】在哪里？", "小周（低声）：那边。", "小周 OS：还在吗\n（远去）\n旁白：夜深"]
  const names = speakerNames(windows)
  assert.deepEqual(names, ["小林", "小周"])
  const draft = dialogueScene([3000, 6000, 9000])
  const plan = planDialogue(draft, "free", names, windows)
  const { cuts } = compareDialogue(draft, plan)
  assert.deepEqual(cuts.map(row => row.camera), [0, 1, 2, 2, 1, 0, 0, 0])
  assert.equal(cuts[2].kind, "reaction")
  assert.equal(cuts[2].text, "")
  assert.equal(cuts[2].endMs - cuts[2].startMs, 1200)
  assert.equal(cuts[4].text, "小周 OS：还在吗")
  assert.equal(parseWindows(names, ["小夏：走吧"]).index, 0)
  assert.match(parseWindows(names, ["台词\n".repeat(61)]).message, /60/)
  assert.match(parseWindows(names, ["https://example.invalid"]).message, /链接/)
  assert.match(parseWindows(["周", "周"], windows).message, /不同/)
})

test("同时修改机位与原镜时长时须人工核对，不会自动合并出错位的排镜", () => {
  const draft = dialogueScene([3000, 6000, 9000])
  const coverage = planDialogue(draft, "free", ["甲", "乙"], ["", "", ""])
  const mine = { ...draft, coverage }
  assert.equal(proposeMerge(draft, mine, retime(draft, 1, 2500)), undefined)
  const camera = structuredClone(mine)
  camera.coverage.cuts[1].camera = 0
  assert.equal(proposeMerge(mine, camera, retime(mine, 1, 2500)), undefined)
})

test("调整播放顺序保留正式引用，重复片段和重新审定均须重新载入", async () => {
  const { sameClips, moveClip } = await editorModule("../../app/(dashboard)/projects/[id]/studio/production/_components/video-model")
  const clips = ["a", "b", "c"].map((id, index) => ({
    order: index + 1, partOrder: 1, regionId: id, selection: { id, version: 3 },
  }))
  const next = moveClip(clips, 2, 0)
  assert.deepEqual(next.map(item => [item.order, item.regionId]), [[1, "c"], [2, "a"], [3, "b"]])
  assert.equal(sameClips(clips, next), true)
  assert.equal(sameClips(clips, [next[0], next[1], next[1]]), false)
  assert.equal(sameClips(clips, next.with(0, { ...next[0], selection: { id: "c", version: 4 } })), false)
})

test("左右声道反相时保留峰值，过载片段不会被归一化隐藏", async () => {
  const { waveform } = await editorModule("../../app/(dashboard)/projects/[id]/studio/production/_components/mix-preview")
  const left = new Float32Array([0, 0.5, 0, 1.25])
  const right = new Float32Array([-0.75, -0.5, 0, -1.25])
  assert.deepEqual(waveform([left, right], 2), [0.75, 1.25])
})

test("试点统计按人员和物理卡合并重叠投入，未交付保留投入，样本变更拒绝比较", async () => {
  const { template, compareTrials } = await editorModule("../../app/(dashboard)/projects/[id]/studio/production/_components/trial-model")
  const at = minute => "2026-12-19T00:" + String(minute).padStart(2, "0") + ":00Z"
  const source = { sha256: "d".repeat(64), report: { firstReviews: [{}, {}, {}], firstPassed: 2, pending: 0 } }
  const file = template(source)
  file.category = "整集"
  const delivered = { durationMs: 120000, acceptedAt: at(9) }
  Object.assign(file.control, { delivered, submitted: 3, firstPassed: 1, pending: 0 })
  for (const input of [file.control, file.studio]) {
    Object.assign(input, {
      startedAt: at(0), recordedUntil: at(10), complete: true, sampleHash: "e".repeat(64), evidence: "场记1",
      technicalFailures: 1, fileSearch: 2, reselect: 0, copyId: 0, relocate: 1,
      operators: [{ id: "甲", start: at(0), end: at(5) }, { id: "甲", start: at(3), end: at(6) },
        { id: "乙", start: at(3), end: at(5) }],
      devices: [{ id: "A", start: at(1), end: at(3) }, { id: "A", start: at(1), end: at(4) }],
    })
    for (const role of ["director", "editor", "producer", "safety"]) {
      input[role] = { name: role, passed: true }
    }
  }
  const unfinished = compareTrials(source, file)
  assert.equal(unfinished.comparable, false)
  assert.equal(unfinished.after.gpuPerMinute, null)
  assert.equal(unfinished.after.gpu, 180)
  assert.equal(unfinished.after.events.technicalFailures, 1)
  source.report.delivered = delivered
  const complete = compareTrials(source, file)
  assert.equal(complete.after.laborPerMinute, 4)
  assert.equal(complete.after.gpuPerMinute, 90)
  assert.equal(complete.after.elapsedHours, 0.15)
  assert.equal(complete.comparable, true)
  file.studio.damaged = ["镜3", "镜3"]
  assert.equal(compareTrials(source, file).comparable, false)
  file.studio.sampleHash = "f".repeat(64)
  assert.throws(() => compareTrials(source, file), /样本摘要/)
})

test("同源场景能合并不同物体的调整，冲突要指出对象，不能拼出新的站位或截断第 25 台机位", () => {
  const base = {
    ...dialogueScene([3000]), positions: { "31": { x: 0, z: 0, yaw: 0 } },
    truman: { scene: { objectId: "original", sha256: "a".repeat(64) }, models: [], edits: [] },
  }
  const mine = structuredClone(base)
  mine.truman.edits.push({ index: 0, axis: "x", value: 2 })
  const latest = structuredClone(base)
  latest.truman.edits.push({ index: 1, axis: "z", value: 4 })
  const merged = proposeMerge(base, mine, latest)
  assert.deepEqual(merged.truman.edits, [...mine.truman.edits, ...latest.truman.edits])
  assert.equal(mine.truman.edits.length, 1)
  latest.truman.edits[0].index = 0
  const conflicts = []
  assert.equal(proposeMerge(base, mine, latest, conflicts), undefined)
  assert.deepEqual(conflicts, ["物体 1"])
  latest.truman.edits[0] = { index: 24, axis: "focalLength", value: 40 }
  assert.equal(proposeMerge(base, mine, latest), undefined)
})

test("多人戏按角色安排机位，原时间窗不变，未标注或超出名单的对白需人工核对", () => {
  const draft = dialogueScene([1000, 2300, 3500, 4200])
  const windows = ["林：等等", "周：好", "夏：请进", "陈：坐"]
  const names = speakerNames(windows)
  assert.deepEqual(names, ["林", "周", "夏", "陈"])
  const coverage = planDialogue(draft, "locked", names, windows)
  assert.deepEqual(coverage.cuts.map(cut => [cut.camera, cut.endMs]), [[1, 1000], [2, 2300], [3, 3500], [4, 4200]])
  const sheet = dialogueSheet({ ...draft, coverage }, "scene", 7, "hash")
  assert.equal(sheet.cameras.length, 5)
  assert.deepEqual(sheet.actors.map(actor => actor.name), names)
  assert.match(parseWindows(names, ["等一下"]).message, /标注/)
  assert.equal(parseWindows(names, ["林：好", "吴：等一下"]).index, 1)
  assert.match(parseWindows([...names, "李", "孙", "杨"], windows).message, /6/)
})

test("地形建议不能增删动作点、改端点或挪动瞬移边界", async () => {
  const { validGroundResult } = await editorModule("terrain-protocol")
  const points = [[0, 0, 0], [3, 0, 0], [6, 0, 0]]
  const proposal = { points: [points[0], [3, 2, 2], points[2]], detours: [1] }
  const valid = (result, jumps = []) => validGroundResult(result, { points, jumps }, i => i === 3)
  assert.equal(valid(proposal), true)
  assert.equal(valid(proposal, [1]), false)
  assert.equal(valid({ ...proposal, detours: [] }), false)
  assert.equal(valid({ ...proposal, points: [points[0], points[2]] }), false)
  assert.equal(valid({ issue: "BLOCKED", segment: 0, obstacle: 1 }), false)
  assert.equal(valid({ issue: "BLOCKED", segment: 0, obstacle: 3 }), true)
})

test("导入动作按固定动作库的源时长排期，不能静默拉伸另一版本", () => {
  const library = new Map([["cc0InteractRight", 2]])
  const clip = { id: "pose", kind: "pose", animation: "cc0InteractRight", start: 1,
    sourceIn: 0.5, sourceOut: 2, sourceDuration: 2, rate: 2 }
  const scene = { objects: actors, life: { enabled: true, tracks: [{ ...route, clips: [clip] }] } }
  const pose = rehearsal(scene, library).plans[0].clips[0]
  assert.equal(pose.animation, "cc0InteractRight")
  assert.equal(pose.end, 1.75)
  clip.sourceDuration = 3
  assert.throws(() => rehearsal(scene, library), /源时长/)
})

test("预演包按版本、用途和镜头顺序选择，缺失动作不能使用审阅片，非对齐时码不能强行取整", async () => {
  const { preparePackage } = await editorModule("previs-package", { "./staging": await editorModuleUrl("staging") })
  const draft = { positions: { 1: {}, 2: {} }, shots: [
    { shot: { id: "1" }, startMs: 0, endMs: 2000 },
    { shot: { id: "2" }, startMs: 2000, endMs: 3125 },
  ] }
  const snapshot = { documentId: "doc", revision: 3, contentDigest: "v3" }
  const index = { documentId: "doc", revision: 3, digest: "v3", items: [
    { id: "captioned", shotId: "1", purpose: "REVIEW" },
    { id: "second", shotId: "2", purpose: "MOTION" },
  ] }
  const make = edl => preparePackage(snapshot, "locked", draft, index, "MOTION", 0, 1, edl)
  assert.throws(() => make(true), /第 1 镜/)
  index.items.push({ id: "first", shotId: "1", purpose: "MOTION" })
  assert.deepEqual(make(true).manifest.shots.map(s => s.frameId), ["first", "second"])
  assert.match(make(true).edl, /00:00:00:00 00:00:01:03 01:00:02:00 01:00:03:03/)
  draft.shots[1].endMs = 3126
  assert.throws(() => make(true), /24 帧/)
  assert.equal(make(false).manifest.shots[1].endMs, 3126)
  index.revision = 4
  assert.throws(() => make(false), /版本/)
})

test("剧本备选和批注可独立合并，同一批注同时改写需人工处理", () => {
  const base = { lines: ["等等"], description: "", reason: "" }
  const mine = { ...base, notes: { 1: { alternative: "请留步" } } }
  const theirs = { ...base, lines: ["等一下"], notes: { 1: { comment: "保留低声" } } }
  const result = proposeMerge(base, mine, theirs)
  assert.deepEqual(result.lines, ["等一下"])
  assert.deepEqual(result.notes[1], { alternative: "请留步", comment: "保留低声" })
  const conflict = []
  mine.notes[1].comment = "改成大声"
  assert.equal(proposeMerge(base, mine, theirs, conflict), undefined)
  assert.deepEqual(conflict, ["第 1 行批注"])
})

test("美术方案白模按原裁区比例取景，改变镜头或主光只影响预览", async () => {
  const { lookPixels } = await editorModule("../../features/art/look-render", {
    "./direction": await editorModuleUrl("../../features/art/direction"),
  })
  const look = newLook({ x: 0, y: 0, w: 900, h: 1600 })
  const before = structuredClone(look)
  const preview = lookPixels(look, 160)
  assert.deepEqual([preview.width, preview.height], [90, 160])
  const wide = lookPixels({ ...look, camera: { ...look.camera, lens: 24 } }, 160)
  assert.notDeepEqual(wide.pixels, preview.pixels)
  const cold = lookPixels({ ...look, key: { ...look.key, color: "#0000ff", azimuth: 0, elevation: 0 } }, 160)
  const center = 4 * (80 * 90 + 45)
  assert.ok(cold.pixels[center + 2] > cold.pixels[center])
  assert.deepEqual(look, before)
})
