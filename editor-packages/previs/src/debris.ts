// 依据 Toonflow-app 2112d7cd · performanceEffects.ts 的部件路径、飞行阻力与自转曲线。MIT。
import { Box3, Euler, Group, InstancedMesh, Matrix4, Mesh, Object3D, SkinnedMesh, Vector3, type Scene } from "three"
import { elevation, type Landscape } from "./landscape"
import type { Plan } from "./performance"

type Burst = Extract<Plan["clips"][number], { kind: "effect" }>
type Part = { source: Mesh; instance?: number }

function parts(group: Group) {
  const result = new Map<string, Part>()
  function walk(node: Object3D, path: string) {
    if (!node.visible) {
      return
    }
    if (node instanceof InstancedMesh) {
      for (let i = 0; i < node.count; i++) {
        result.set(path + "@" + i, { source: node, instance: i })
      }
    } else if (node instanceof Mesh && !(node instanceof SkinnedMesh)) {
      result.set(path, { source: node })
    }
    node.children.forEach((child, index) => walk(child, path + "/" + index))
  }
  walk(group, "node")
  return result
}

export function debris(scene: Scene, groups: Group[], terrain?: Landscape) {
  const pool = new Map<Mesh, Map<number | undefined, Mesh>>()
  const cache = new Map<Group, Map<string, Part>>()
  const reset: (() => void)[] = []
  const zero = new Matrix4().makeScale(0, 0, 0)

  function fly(part: Part, clip: Burst, origin: Vector3, floor: number, elapsed: number, key: string) {
    const { source, instance } = part
    let copies = pool.get(source)
    if (!copies) {
      copies = new Map()
      pool.set(source, copies)
    }
    let fragment = copies.get(instance)
    if (!fragment) {
      fragment = new Mesh(source.geometry, source.material)
      fragment.matrixAutoUpdate = false
      fragment.visible = false
      copies.set(instance, fragment)
      scene.add(fragment)
    }
    if (fragment.visible) {
      return
    }
    const world = source.matrixWorld.clone()
    if (source instanceof InstancedMesh && instance !== undefined) {
      const local = new Matrix4()
      source.getMatrixAt(instance, local)
      world.multiply(local)
      source.setMatrixAt(instance, zero)
      source.instanceMatrix.needsUpdate = true
      reset.push(() => {
        source.setMatrixAt(instance, local)
        source.instanceMatrix.needsUpdate = true
      })
    } else {
      const mask = source.layers.mask
      source.layers.mask = 0
      reset.push(() => {
        source.layers.mask = mask
      })
    }
    if (!source.geometry.boundingBox) {
      source.geometry.computeBoundingBox()
    }
    const bounds = source.geometry.boundingBox!
    const center = bounds.clone().applyMatrix4(world).getCenter(new Vector3())
    const vector = center.clone().sub(origin)
    vector.y = 0
    const seed = Array.from(key).reduce((hash, c) => (Math.imul(hash, 31) + c.charCodeAt(0)) >>> 0, 17) / 4294967296
    if (vector.lengthSq() < 0.01) {
      vector.set(Math.cos(seed * Math.PI * 2), 0, Math.sin(seed * Math.PI * 2))
    }
    const travel = (1 - Math.exp(-elapsed * 1.15)) / 1.15
    const spin = (1 - Math.exp(-elapsed * 1.3)) / 1.3
    const speed = clip.strength ?? 7
    vector.normalize().multiplyScalar(speed * (0.65 + seed * 0.45) * travel)
    vector.y = speed * (0.6 + seed * 0.6) * elapsed - 4.905 * elapsed ** 2
    world.premultiply(new Matrix4().makeTranslation(-center.x, -center.y, -center.z))
    world.premultiply(new Matrix4().makeRotationFromEuler(new Euler(
      (seed * 5 - 2) * spin, (seed * 8 - 3) * spin, (2 - seed * 6) * spin,
    )))
    const location = center.add(vector)
    world.premultiply(new Matrix4().makeTranslation(location))
    const bottom = bounds.clone().applyMatrix4(world).min.y
    const ground = terrain && elevation(terrain, location.x, location.z)
    world.elements[13] += Math.max(0, (ground ?? floor) - bottom)
    fragment.matrix.copy(world)
    fragment.matrixWorldNeedsUpdate = true
    fragment.visible = true
    reset.push(() => {
      fragment.visible = false
    })
  }

  return (plans: Plan[], time: number | undefined, pose: (at: number) => void) => {
    for (const undo of reset.splice(0)) {
      undo()
    }
    const missing = new Set<number>()
    if (time === undefined) {
      return []
    }
    for (const plan of plans) {
      for (const clip of plan.clips) {
        if (clip.kind !== "effect" || !clip.parts || time < plan.start + clip.start || time >= plan.start + clip.end) {
          continue
        }
        const group = groups[plan.object]
        const available = cache.get(group) ?? parts(group)
        cache.set(group, available)
        if (clip.parts.some(id => !available.has(id))) {
          missing.add(plan.object)
          continue
        }
        pose(plan.start + clip.start)
        group.updateWorldMatrix(true, true)
        const box = new Box3().setFromObject(group)
        const origin = box.getCenter(new Vector3())
        const elapsed = clip.sourceIn + (time - plan.start - clip.start) * clip.rate
        for (const id of clip.parts) {
          fly(available.get(id)!, clip, origin, box.min.y, elapsed, plan.object + "/" + clip.start + "/" + id)
        }
      }
    }
    if (reset.length || missing.size) {
      pose(time)
    }
    return Array.from(missing)
  }
}
