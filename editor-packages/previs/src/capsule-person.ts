// 依据 Toonflow-app 2112d7cd 的 sceneViewport.ts 和 capsuleRig.ts 适配。
// Copyright (c) 2026 HBAI-Ltd. MIT, see ../Toonflow.LICENSE.
import {
  BoxGeometry, CapsuleGeometry, Group, MathUtils, Mesh, MeshStandardMaterial, Object3D, SphereGeometry,
  type AnimationClip, type BufferGeometry,
} from "three"
import { createPersonClips } from "./rigged-person"

const channels = ["hips", "spine", "chest", "neck", "head", "leftThigh", "rightThigh"]
let actions: AnimationClip[] | undefined

function joint(parent: Group, name: string, height: number) {
  const child = new Group()
  child.name = name
  child.position.y = height
  parent.add(child)
  return child
}

export function capsulePerson(shape: string, color: string, library?: AnimationClip[]) {
  const body = new Group()
  body.name = shape
  const surface = new MeshStandardMaterial({ color, roughness: 0.72, metalness: 0.05 })
  function add(parent: Object3D, geometry: BufferGeometry, height: number, z = 0) {
    const part = new Mesh(geometry, surface)
    part.position.set(0, height, z)
    parent.add(part)
  }
  function head(parent: Object3D, y: number, z: number, eyesZ: number) {
    add(parent, new SphereGeometry(0.15, 24, 16), y, z)
    const eyes = new Mesh(new BoxGeometry(0.17, 0.035, 0.05), new MeshStandardMaterial({ color: "#2b2f36" }))
    eyes.position.set(0, y + 0.01, eyesZ)
    parent.add(eyes)
  }
  switch (shape) {
    case "seatedPerson":
      head(body, 1.16, -0.06, 0.07)
      add(body, new CapsuleGeometry(0.22, 0.22, 8, 24), 0.76, -0.08)
      add(body, new CapsuleGeometry(0.1, 0.32, 6, 16).rotateX(Math.PI / 2), 0.5, 0.14)
      add(body, new CapsuleGeometry(0.085, 0.3, 6, 16), 0.24, 0.38)
      break
    case "kneelingPerson":
      head(body, 1.02, -0.08, 0.06)
      add(body, new CapsuleGeometry(0.08, 0.36, 6, 16).rotateX(Math.PI / 2), 0.08, -0.08)
      add(body, new CapsuleGeometry(0.1, 0.24, 6, 16).rotateX(Math.PI / 2), 0.24, 0.06)
      add(body, new CapsuleGeometry(0.22, 0.2, 8, 24), 0.6, -0.1)
      break
    case "person": {
      const hips = joint(body, "capsuleHips", 0.6)
      const torso = joint(hips, "capsuleTorso", 0)
      const neck = joint(torso, "capsuleHead", 0.84)
      const leg = joint(hips, "capsuleLeg", 0)
      head(neck, 0.15, 0, 0.13)
      add(torso, new CapsuleGeometry(0.24, 0.44, 8, 24), 0.42)
      add(leg, new CapsuleGeometry(0.09, 0.44, 6, 16), -0.29)
      // 独立的采样节点，不参与显示或碰撞。采样后再把关节旋转投影到三段身体。
      for (const channel of channels) {
        joint(body, channel, channel === "hips" ? 0.9 : 0)
      }
      actions ??= createPersonClips(channels)
      body.animations = library ? [...actions, ...library] : actions
      break
    }
    default: throw new Error("未知的胶囊人姿态")
  }
  return body
}

export function capsuleMotion(actor: Group) {
  const hips = actor.getObjectByName("capsuleHips")!
  const torso = actor.getObjectByName("capsuleTorso")!
  const head = actor.getObjectByName("capsuleHead")!
  const leg = actor.getObjectByName("capsuleLeg")!
  const [root, spine, chest, neck, skull, left, right] = channels.map(name => actor.getObjectByName(name)!)
  const filtered = new WeakMap<AnimationClip, AnimationClip>()
  function select(clip: AnimationClip) {
    let selected = filtered.get(clip)
    if (!selected) {
      selected = clip.clone()
      selected.tracks = selected.tracks.filter(track => channels.includes(track.name.split(".")[0]))
      filtered.set(clip, selected)
    }
    return selected
  }
  function reset() {
    hips.position.set(0, 0.6, 0)
    for (const node of [hips, torso, head, leg]) {
      node.quaternion.identity()
    }
  }
  function sample(clips: AnimationClip[], gait?: { distance: number; speed: number }) {
    if (gait) {
      reset()
      const running = gait.speed > 2.5
      const phase = Math.sin(gait.distance / (running ? 1.5 : 0.75) * 2 * Math.PI)
      leg.rotation.x = phase * MathUtils.degToRad(running ? 30 : 20)
      torso.rotation.x = Math.min(1, gait.speed / 5) * MathUtils.degToRad(running ? 14 : 5)
      hips.position.y += Math.abs(phase) * (running ? 0.05 : 0.025)
      return
    }
    hips.position.copy(root.position)
    hips.position.y -= 0.3
    hips.quaternion.copy(root.quaternion)
    torso.quaternion.multiplyQuaternions(spine.quaternion, chest.quaternion)
    head.quaternion.multiplyQuaternions(neck.quaternion, skull.quaternion)
    const has = (name: string) => clips.some(clip => clip.tracks.some(track => track.name === name + ".quaternion"))
    if (has("leftThigh") && has("rightThigh")) {
      leg.quaternion.slerpQuaternions(left.quaternion, right.quaternion, 0.5)
    } else {
      leg.quaternion.copy(has("leftThigh") ? left.quaternion : right.quaternion)
    }
  }
  return { select, sample, reset }
}
