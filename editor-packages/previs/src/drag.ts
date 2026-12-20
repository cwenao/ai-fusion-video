import { Group, Plane, Raycaster, Vector2, Vector3, type PerspectiveCamera } from "three"

type Drag = {
  pointer: number
  index: number
  origin: Vector3
  hit: Vector3
  plane: Plane
}

export function bindDrag(
  canvas: HTMLCanvasElement, camera: PerspectiveCamera, groups: Group[],
  draw: () => void, commit: (index: number, x: number, z: number) => void,
) {
  const roots = new Set<object>(groups)
  const ray = new Raycaster()
  const abort = new AbortController()
  const options = { signal: abort.signal }
  let active: Drag | undefined
  let enabled = false

  function cast(event: PointerEvent) {
    const area = canvas.getBoundingClientRect()
    const x = 2 * (event.clientX - area.left) / area.width - 1
    const y = 1 - 2 * (event.clientY - area.top) / area.height
    ray.setFromCamera(new Vector2(x, y), camera)
  }

  function cancel() {
    if (active) {
      const { pointer, index, origin } = active
      active = undefined
      groups[index].position.copy(origin)
      canvas.releasePointerCapture(pointer)
      draw()
    }
  }

  canvas.addEventListener("pointerdown", event => {
    if (!enabled || active || !event.isPrimary || event.button !== 0) {
      return
    }
    cast(event)
    const hit = ray.intersectObjects(groups.filter(item => item.visible), true)[0]
    if (!hit || Math.abs(ray.ray.direction.y) < 0.001) {
      return
    }
    let node = hit.object
    while (node.parent && !roots.has(node)) {
      node = node.parent
    }
    const index = groups.findIndex(group => group === node)
    const plane = new Plane().setFromNormalAndCoplanarPoint(new Vector3(0, 1, 0), hit.point)
    active = { pointer: event.pointerId, index, origin: node.position.clone(), hit: hit.point, plane }
    canvas.setPointerCapture(event.pointerId)
  }, options)

  canvas.addEventListener("pointermove", event => {
    if (active?.pointer !== event.pointerId) {
      return
    }
    cast(event)
    const { index, origin, plane, hit } = active
    const projected = ray.ray.intersectPlane(plane, new Vector3())
    if (!projected) {
      return
    }
    const next = projected.sub(hit).add(origin)
    if (Math.abs(next.x) <= 10000 && Math.abs(next.z) <= 10000) {
      groups[index].position.set(next.x, origin.y, next.z)
      draw()
    }
  }, options)

  canvas.addEventListener("pointerup", event => {
    if (active?.pointer !== event.pointerId) {
      return
    }
    const { index, origin } = active
    active = undefined
    const position = groups[index].position
    // 只提交发生位移的轴。小于显示精度的偏移不覆盖原件的高精度坐标。
    const coordinate = (value: number, initial: number) =>
      Math.abs(value - initial) < 0.0005 ? initial : Math.round(value * 1000) / 1000
    const x = coordinate(position.x, origin.x)
    const z = coordinate(position.z, origin.z)
    position.set(x, origin.y, z)
    draw()
    if (x !== origin.x || z !== origin.z) {
      commit(index, x, z)
    }
  }, options)

  canvas.addEventListener("lostpointercapture", cancel, options)
  canvas.addEventListener("pointercancel", cancel, options)
  window.addEventListener("blur", cancel, options)
  return {
    reset(allowed: boolean) {
      cancel()
      enabled = allowed
      canvas.style.touchAction = allowed ? "none" : "auto"
    },
    dispose() {
      abort.abort()
    },
  }
}
