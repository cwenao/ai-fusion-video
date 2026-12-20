import { Box3, Group, Raycaster, Vector3 } from "three"

// 检查当前采样时刻。包围盒仅提示穿插风险，支撑面用选中物体中心向下投射。
export function clearance(groups: Group[], selected: number) {
  const subject = groups[selected]
  subject.updateWorldMatrix(true, true)
  const box = new Box3().setFromObject(subject)
  if (box.isEmpty()) {
    return { empty: true }
  }
  const origin = box.getCenter(new Vector3())
  origin.y = box.max.y + 0.01
  const ray = new Raycaster(origin, new Vector3(0, -1, 0))
  const overlaps: number[] = []
  let support: { index: number; gap: number } | null = null
  const other = new Box3()
  const depth = new Vector3()
  for (const [index, group] of groups.entries()) {
    if (index === selected || !group.visible) {
      continue
    }
    group.updateWorldMatrix(true, true)
    other.setFromObject(group)
    if (ray.ray.intersectsBox(other)) {
      const hit = ray.intersectObject(group, true).find(result => result.object.visible)
      if (hit) {
        const gap = box.min.y - hit.point.y
        if (!support || Math.abs(gap) < Math.abs(support.gap)) {
          support = { index, gap }
        }
      }
    }
    other.intersect(box).getSize(depth)
    if (Math.min(depth.x, depth.y, depth.z) > 0.001) {
      overlaps.push(index)
    }
  }
  return { empty: false, overlaps, support }
}

// 选中对象与所有可见对象的首次重叠。固定物体只计算一次，移动对象每次从原始站位采样。
export async function firstOverlaps(groups: Group[], selected: number, moving: Set<number>, start: number, until: number,
  pose: (time: number) => void, active: () => boolean) {
  const boxes = groups.map(() => new Box3())
  const hits = new Map<number, number>()
  const otherDepth = new Vector3()
  const depth = new Vector3()
  const limit = Math.ceil((until - start) * 24)
  for (let frame = 0; frame <= limit; frame++) {
    const at = Math.min(until, start + frame / 24)
    pose(at)
    for (const [i, group] of groups.entries()) {
      if (group.visible && !hits.has(i) && (!frame || moving.has(i))) {
        group.updateWorldMatrix(true, true)
        boxes[i].setFromObject(group)
      }
    }
    const subject = boxes[selected]
    for (const [index, other] of boxes.entries()) {
      if (selected === index || hits.has(index) || !other.intersectsBox(subject)) {
        continue
      }
      depth.subVectors(other.max, subject.min).min(otherDepth.subVectors(subject.max, other.min))
      if (Math.min(depth.x, depth.y, depth.z) > 0.001) {
        hits.set(index, at)
      }
    }
    if (frame % 12 === 11 && frame < limit) {
      pose(start)
      await new Promise(resolve => setTimeout(resolve, 0))
      if (!active()) {
        return
      }
    }
  }
  pose(start)
  return Array.from(hits, ([index, time]) => ({ index, time }))
}
