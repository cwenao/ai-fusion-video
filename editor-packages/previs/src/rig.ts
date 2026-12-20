import * as THREE from "three"
import type { Position } from "./motion"

export function mannequin() {
  const actor = new THREE.Group()
  const porcelain = new THREE.MeshStandardMaterial({ color: 0xe3ebef, roughness: 0.75 })
  const accent = new THREE.MeshStandardMaterial({ color: 0x38c5ae })
  function joint(parent: THREE.Group, x: number, y: number) {
    const node = new THREE.Group()
    node.position.set(x, y, 0)
    parent.add(node)
    return node
  }
  function part(parent: THREE.Group, geometry: THREE.BufferGeometry, y: number, z = 0, material = porcelain) {
    const mesh = new THREE.Mesh(geometry, material)
    mesh.position.set(0, y, z)
    parent.add(mesh)
  }
  const body = joint(actor, 0, 0.89)
  const head = joint(body, 0, 0.6)
  part(head, new THREE.SphereGeometry(0.16), 0.16)
  part(head, new THREE.BoxGeometry(0.23, 0.055, 0.05), 0.18, 0.125, accent)
  part(body, new THREE.CapsuleGeometry(0.21, 0.36), 0.29)
  const limbs = [-1, 1].map(side => {
    const hip = joint(body, side * 0.115, 0)
    const knee = joint(hip, 0, -0.41)
    const ankle = joint(knee, 0, -0.41)
    part(hip, new THREE.CapsuleGeometry(0.095, 0.25), -0.205)
    part(knee, new THREE.CapsuleGeometry(0.075, 0.27), -0.205)
    part(ankle, new THREE.BoxGeometry(0.16, 0.09, 0.27), -0.022, 0.05)
    const shoulder = joint(body, side * 0.26, 0.49)
    const elbow = joint(shoulder, 0, -0.31)
    part(shoulder, new THREE.CapsuleGeometry(0.075, 0.19), -0.15)
    part(elbow, new THREE.CapsuleGeometry(0.06, 0.21), -0.16)
    part(elbow, new THREE.SphereGeometry(0.065), -0.37)
    return { side, hip, knee, ankle, shoulder, elbow }
  })
  part(actor, new THREE.CylinderGeometry(0.58, 0.58, 0.02, 64), 0.01, 0, accent)

  function pose(point: Position, progress: number) {
    const action = point.staging?.motion
    const yaw = THREE.MathUtils.degToRad(point.yaw)
    const ease = progress * progress * (3 - 2 * progress)
    const walking = action === "WALK"
    const stride = walking ? 1.2 * ease : 0
    actor.position.set(point.x + Math.sin(yaw) * stride, 0, point.z + Math.cos(yaw) * stride)
    actor.rotation.y = yaw + (action === "TURN" ? ease * Math.PI : 0)
    const phase = ease * Math.PI * 2
    const wave = action === "WAVE" ? Math.sin(Math.PI * progress) : 0
    head.rotation.y = action === "TURN" ? Math.sin(progress * Math.PI) * 0.55 : 0
    // 双腿交替承重，摆动脚抬起经过支撑脚，脚掌保持水平。
    const swing = walking ? Math.sin(phase) * 0.3 : 0
    body.position.y = 0.89 - (0.82 - Math.sqrt(0.82 ** 2 - swing ** 2))
    for (const { side, hip, knee, ankle, shoulder, elbow } of limbs) {
      const bend = walking ? Math.max(0, -side * Math.cos(phase)) * Math.sin(progress * Math.PI) * 0.85 : 0
      hip.rotation.x = -side * Math.asin(swing / 0.82) - bend / 2
      knee.rotation.x = bend
      ankle.rotation.x = -hip.rotation.x - bend
      shoulder.rotation.x = side * swing
      shoulder.rotation.z = side * (0.12 + (side > 0 ? wave * 1.8 : 0))
      elbow.rotation.x = -0.15 - Math.abs(swing)
      elbow.rotation.z = side > 0 ? wave * (1.5 + Math.sin(phase * 3) * 0.46) : 0
    }
  }
  function dispose() {
    actor.traverse(object => {
      if (object instanceof THREE.Mesh) {
        object.geometry.dispose()
      }
    })
    porcelain.dispose()
    accent.dispose()
  }
  return { actor, pose, dispose }
}
