import { dialogueSet, type DialogueCamera } from "./dialogue"
import type { AxisSample } from "./scene-axis"
import type { Cue, Playback } from "./program"
import type { Position } from "./types"
import type { Direction, Edit, Projection, SceneLink } from "./truman"
import { validGroundResult, type GroundProposal, type GroundRoute } from "./terrain-protocol"
import { openChannel } from "./channel"

export const frameNames = {
  KEYFRAME: "关键帧", FOUR_VIEWS: "四视图", MOTION: "动作段", REVIEW: "字幕审阅片",
  SCENE_STILL: "场景首帧", SCENE_MOTION: "场景动作段", SCENE_REVIEW: "场景字幕审阅片",
}
export type FramePurpose = keyof typeof frameNames

export function isReview(purpose: FramePurpose) {
  return purpose === "REVIEW" || purpose === "SCENE_REVIEW"
}

export function isVideo(purpose: FramePurpose) {
  return purpose === "MOTION" || purpose === "SCENE_MOTION" || isReview(purpose)
}

export type Clearance = { time: number | null } & (
  { empty: true } | {
    empty: false
    overlaps: number[]
    support: { index: number; gap: number } | null
    sweep?: { until: number; hits: { index: number; time: number }[] }
  }
)

type SceneControls = { direction: Direction; camera: number; edits: Edit[]; shot: number; playback?: Playback }

export function attachFrame(
  root: HTMLElement, bundle: string, shotId: string, point: Position, editable: boolean,
  onMove: (point: Position) => void, onError: () => void,
  world?: { view: Projection; controls: SceneControls; missed: (indexes: number[], missing: number[]) => void
    place: (index: number, x: number, z: number) => void },
  dialogue?: { camera: DialogueCamera; count: number },
) {
  let state = world?.controls
  let pair = dialogue?.camera
  const title = pair !== undefined ? "对白排镜预览" : world ? "Toonflow 场景预演" : "白模走位"
  let request = 0
  let pending: { seq: number; shotId: string; purpose: FramePurpose; done: (file: Blob) => void; reject: (error: Error) => void; timer: number } | undefined
  let terrain: {
    seq: number; index: number; floor: number; route: GroundRoute; done: (result: GroundProposal) => void
    reject: (error: Error) => void; timer: number
  } | undefined
  let inspection: {
    seq: number; index: number; time: number | null; until?: number; done: (value: Clearance) => void
    reject: (error: Error) => void; timer: number
  } | undefined
  let axis: {
    seq: number; count: number; done: (samples: AxisSample[]) => void; reject: (error: Error) => void; timer: number
  } | undefined
  const view = pair !== undefined ? "dialogue" : world ? "world" : "stage"
  const { dispose, fail, connected, send } = openChannel(root, bundle, title, view, {
    editable, shotId, point, world: world?.view, dialogue: dialogue && dialogueSet(dialogue.count),
  }, () => {
    if (state) {
      updateScene(state)
    } else if (pair !== undefined) {
      updateDialogue(pair)
    }
  }, msg => {
    if ((msg.type === "frame" || msg.type === "captureFailed") && pending &&
        msg.value?.request === pending.seq && msg.value.shotId === pending.shotId) {
      const video = isVideo(pending.purpose)
      if (msg.type === "captureFailed") {
        window.clearTimeout(pending.timer)
        const message = msg.value.missing ? "爆炸部件与模型不匹配，请核对原场景" :
          msg.value.contact ? "有道具未能拾取，请调整站位或手部动作后重新导出" :
          msg.value.caption ? "字幕无法完整显示，请精简镜头动作后重试" :
          video ? "无法导出视频，请检查浏览器的 H.264 编码支持" : "请重新载入预演视图"
        pending.reject(new Error(message))
        pending = undefined
        return
      }
      const file = msg.value.blob
      if (!(file instanceof Blob) || file.type !== (video ? "video/mp4" : "image/png") ||
          !file.size || file.size > (video ? 8 : 4) * 1024 * 1024) {
        fail()
        return
      }
      window.clearTimeout(pending.timer)
      pending.done(file)
      pending = undefined
      return
    }
    if (world && axis && msg.type === "axis" && msg.value?.request === axis.seq) {
      const samples = msg.value.samples
      if (!Array.isArray(samples) || samples.length !== axis.count ||
          !samples.every(row => Array.isArray(row) && row.length === 6 && row.every(Number.isFinite))) {
        fail()
        return
      }
      window.clearTimeout(axis.timer)
      axis.done(samples)
      axis = undefined
      return
    }
    if (world && msg.type === "contacts") {
      const valid = (indexes: unknown) => Array.isArray(indexes) && indexes.length <= world.view.objects.length &&
        indexes.every(n => Number.isInteger(n) && world.view.objects[n]?.visible)
      if (!valid(msg.value?.missed) || !valid(msg.value?.missing)) {
        fail()
        return
      }
      world.missed(msg.value.missed, msg.value.missing)
      return
    }
    if (world && terrain && msg.type === "terrain" && msg.value?.request === terrain.seq) {
      const { index, floor, route, timer, done, reject, seq } = terrain
      const visible = (i: number) => Number.isInteger(i) && i !== index && i !== floor && world.view.objects[i]?.visible
      if (!validGroundResult(msg.value.proposal, route, visible)) {
        fail()
        return
      }
      window.clearTimeout(timer)
      terrain = undefined
      if (request !== seq) {
        reject(new Error("站位已变化，请重新检查"))
      } else {
        done(msg.value.proposal)
      }
      return
    }
    if (world && inspection && msg.type === "clearance" && msg.value?.request === inspection.seq) {
      const { empty, overlaps, support, hits } = msg.value
      const { index, done, timer, time, until, seq, reject } = inspection
      window.clearTimeout(timer)
      inspection = undefined
      if (seq !== request) {
        reject(new Error("站位或播放位置已变化，请重新检查"))
        return
      }
      const visible = (n: number) => Number.isInteger(n) && n !== index && world.view.objects[n]?.visible
      if (typeof empty !== "boolean" || !empty && (!Array.isArray(overlaps) ||
          overlaps.length > world.view.objects.length || !overlaps.every(visible) ||
          new Set(overlaps).size !== overlaps.length ||
          until !== undefined && (!Array.isArray(hits) || hits.length > world.view.objects.length ||
            !hits.every(hit => visible(hit?.index) && Number.isFinite(hit.time) && hit.time >= time! && hit.time <= until) ||
            new Set(hits.map(hit => hit.index)).size !== hits.length) ||
          support !== null && (!visible(support?.index) || !Number.isFinite(support.gap)))) {
        reject(new Error("物体检查结果无效，请重载场景"))
        fail()
        return
      }
      const sweep = until !== undefined ? { until, hits } : undefined
      done(empty ? { time, empty: true } : { time, empty: false, overlaps, support, sweep })
      return
    }
    if (world && editable && msg.type === "placed") {
      const placement = msg.value
      if (!Number.isInteger(placement?.index) || !world.view.objects[placement.index]?.visible ||
          !Number.isSafeInteger(placement.request) || placement.request < 1 || placement.request > request ||
          ![placement.x, placement.z].every(value => Number.isFinite(value) && Math.abs(value) <= 10000)) {
        fail()
        return
      }
      // 拖动过程中主站已切换画面或撤销，过时的落点不能覆盖新版本。
      if (placement.request === request && state?.shot === -1 && !state.playback) {
        world.place(placement.index, placement.x, placement.z)
      }
      return
    }
    const target = msg.value?.point
    if (world || pair !== undefined || msg.type !== "move" || !editable || msg.value?.shotId !== shotId ||
        !target || ![target.x, target.z, target.yaw].every(Number.isFinite) ||
        Math.abs(target.x) > 10 || Math.abs(target.z) > 10 || target.yaw !== point.yaw) {
      fail()
      return
    }
    onMove({ ...point, x: target.x, z: target.z })
  }, () => {
    if (pending) {
      window.clearTimeout(pending.timer)
      pending.reject(new Error("预演视图已关闭，请重新导出"))
      pending = undefined
    }
    if (terrain) {
      window.clearTimeout(terrain.timer)
      terrain.reject(new Error("路线检查已中断"))
      terrain = undefined
    }
    if (inspection) {
      window.clearTimeout(inspection.timer)
      inspection.reject(new Error("物体检查已中断"))
      inspection = undefined
    }
    if (axis) {
      window.clearTimeout(axis.timer)
      axis.reject(new Error("越轴检查中断，请重新加载场景"))
      axis = undefined
    }
  }, onError)

  async function capture(purpose: FramePurpose, source: Position | SceneLink, durationMs: number, action: string) {
    if (!connected() || !editable || pending || inspection || terrain || axis) {
      throw new Error("请等待预演视图就绪")
    }
    const caption = isReview(purpose) ? { action } : {}
    const target = "shotId" in source ? source : { shotId, point: source }
    return new Promise<Blob>((done, reject) => {
      pending = {
        purpose, done, reject, seq: ++request, shotId: target.shotId,
        timer: window.setTimeout(fail, isVideo(purpose) ? 120000 : 12000),
      }
      send({ type: "capture", seq: request, ...target, ...caption, purpose, durationMs })
    })
  }
  function updateScene(next: SceneControls) {
    const sameEdits = next.edits === state?.edits
    const sameDirection = next.direction === state?.direction
    state = next
    if (connected()) {
      const edits = sameEdits && request > 0 ? undefined : next.edits
      const direction = sameDirection && request > 0 ? undefined : next.direction
      send({ type: "scene", seq: ++request, ...next, edits, direction })
    }
  }
  async function sampleAxis(a: number, b: number, cues: Cue[]) {
    if (!world || !connected() || pending || inspection || terrain || axis) {
      throw new Error("请等待预演视图就绪")
    }
    const cuts = cues.map(({ camera, shot, start }) => ({ camera, shot, time: start }))
    return new Promise<AxisSample[]>((done, reject) => {
      axis = { seq: ++request, count: cuts.length, done, reject, timer: window.setTimeout(fail, 30000) }
      send({ type: "axis", seq: request, a, b, cuts })
    })
  }
  function updateDialogue(camera: DialogueCamera) {
    pair = camera
    if (connected()) {
      send({ type: "dialogue", seq: ++request, camera })
    }
  }
  async function inspect(index: number, end?: number) {
    if (!world || !connected() || inspection || terrain || pending || axis || state?.playback?.running) {
      throw new Error("请暂停场景再检查")
    }
    const time = state?.playback?.time ?? null
    if (end !== undefined && (time === null || end <= time)) {
      throw new Error("请将播放位置移到片段结束前")
    }
    const until = end === undefined ? undefined : Math.min(end, time! + 10)
    return new Promise<Clearance>((done, reject) => {
      inspection = { seq: ++request, index, time, until, done, reject, timer: window.setTimeout(fail, 30000) }
      send({ type: "clearance", seq: request, index, until })
    })
  }
  async function ground(index: number, floor: number, input: GroundRoute) {
    if (!world || !connected() || pending || terrain || inspection || axis || state?.playback) {
      throw new Error("请回到静态视角，等待场景就绪后重试")
    }
    const route = { points: input.points, jumps: input.jumps }
    return new Promise<GroundProposal>((done, reject) => {
      terrain = { seq: ++request, index, floor, route, done, reject, timer: window.setTimeout(fail, 30000) }
      send({ type: "terrain", seq: request, index, floor, route })
    })
  }
  return { dispose, capture, updateScene, sampleAxis, updateDialogue, inspect, ground }
}
