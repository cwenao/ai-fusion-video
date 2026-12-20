import type { GroundTarget, Point } from "./terrain-protocol"
import type { Scene, World, Direction } from "./truman"
import { adjust } from "./truman"
import { changeMotion, directedScene, validateWalk } from "./scene-motion"
import { rehearsal } from "./rehearsal"

export function groundOptions(scene: Scene, direction: Direction, world: World, selected: number) {
  const item = scene.objects[selected]
  const moving = new Set(direction.plans.flatMap(plan => [plan.object, ...plan.members]))
  const floors = scene.objects.flatMap((other, i) => other.visible && i !== selected && !moving.has(i)
    ? [{ label: other.name, value: i }] : [])
  if (scene.terrain) {
    floors.unshift({ label: "原工程地形（地表）", value: scene.objects.length })
  }
  const targets: GroundTarget[] = []
  const position = { ...item.position }
  for (const edit of world.edits) {
    if (edit.axis !== "focalLength" && edit.index === selected) {
      position[edit.axis] = edit.value
    }
  }
  targets.push({ name: "静态站位", points: [[position.x, position.y, position.z]], jumps: [] })
  if (direction.plans.some(plan => plan.object === selected && !plan.members.length)) {
    scene.life?.tracks?.forEach((track, i) => {
      if (track.objectId !== item.id || track.controller || track.parkour ||
          track.mode === "air" || track.mode === "water") {
        return
      }
      const root = "/life/tracks/" + i
      if (!track.clips) {
        targets.push({ name: "走位路线", path: root + "/points", points: track.points, jumps: track.teleports ?? [], track: i })
      } else {
        track.clips.forEach((clip, j) => {
          if (clip.kind === "move" && clip.enabled !== false) {
            targets.push({ name: "走位片段 " + (j + 1), path: root + "/clips/" + j + "/points",
              points: clip.points, jumps: [], track: i })
          }
        })
      }
    })
  }
  return { targets, floors }
}

export function applyGround(source: Scene, world: World, selected: number, target: GroundTarget, points: Point[]) {
  if (target.track === undefined) {
    return { ...world, edits: adjust(world.edits, { index: selected, axis: "y", value: points[0][1] },
      source.objects[selected].position.y) }
  }
  const changes: Record<string, number> = {}
  points.forEach((p, i) => p.forEach((n, j) => {
    if (n !== target.points[i][j]) {
      changes[target.path + "/" + i + "/" + j] = n
    }
  }))
  const next = changeMotion(source, world, changes)
  const scene = directedScene(source, next.motion)
  validateWalk(source, scene, target.track)
  rehearsal(scene)
  return next
}
