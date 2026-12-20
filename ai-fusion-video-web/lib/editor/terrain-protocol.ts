export type Point = [number, number, number]
export type GroundRoute = { points: Point[]; jumps: number[] }
export type GroundTarget = GroundRoute & { name: string; path?: string; track?: number }
export const groundErrors = {
  EMPTY: "物体或支撑面没有可测量的几何体",
  SURFACE: "锚点下方没有支撑面",
  STEEP: "坡度超过 45°，请调整锚点",
  UNEVEN: "两点之间有落差或缺口，请调整锚点",
  BOUNDS: "落点超出场景范围",
  BLOCKED: "走位受阻，请先调整站位或路线",
}
export type GroundProposal =
  | { issue: keyof typeof groundErrors; segment: number; obstacle?: number }
  | { points: Point[]; detours: number[] }

export function validGroundResult(value: GroundProposal, route: GroundRoute, visible: (i: number) => boolean) {
  if (!value || typeof value !== "object") {
    return false
  }
  const last = route.points.length - 1
  if ("issue" in value) {
    return typeof value.issue === "string" && Object.hasOwn(groundErrors, value.issue) &&
      Number.isInteger(value.segment) && value.segment >= 0 && value.segment <= last &&
      (value.issue === "BLOCKED" ? value.obstacle !== undefined && visible(value.obstacle) : value.obstacle === undefined)
  }
  const { points, detours } = value
  if (!Array.isArray(points) || points.length !== route.points.length || !Array.isArray(detours) ||
      detours.length > last || new Set(detours).size !== detours.length ||
      !detours.every(n => Number.isInteger(n) && n > 0 && n < last &&
        !route.jumps.includes(n) && !route.jumps.includes(n - 1))) {
    return false
  }
  return points.every((p, i) => Array.isArray(p) && p.length === 3 &&
    p.every(n => Number.isFinite(n) && Math.abs(n) <= 10000) &&
    (detours.includes(i) || p[0] === route.points[i][0] && p[2] === route.points[i][2]))
}
