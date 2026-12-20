import * as THREE from "three"
import { getPanoramaViews, type PanoramaMode } from "./panorama"

import { encodeMotion, type Position } from "./motion"
import { mannequin } from "./rig"

export function mountStage(element: HTMLElement, editable: boolean, onMove: (p: Position) => void, onLoss: () => void) {
  const renderer = new THREE.WebGLRenderer({ antialias: true })
  renderer.setPixelRatio(Math.min(devicePixelRatio, 2))
  const canvas = renderer.domElement
  element.append(canvas)
  const scene = new THREE.Scene()
  const camera = new THREE.PerspectiveCamera(46, 1, 0.1, 100)
  scene.background = new THREE.Color(0x171c25)
  const grid = new THREE.GridHelper(20, 20, 0x719198, 0x343f50)
  scene.add(grid, new THREE.HemisphereLight(0xffffff, 0x6a7d9a, 1.8))
  const key = new THREE.DirectionalLight(0xffeee2, 2.4)
  key.position.set(4, 8, 5)
  scene.add(key)

  const rig = mannequin()
  const { actor } = rig
  scene.add(actor)
  const crowdMaterial = new THREE.MeshStandardMaterial({ color: 0x8097ad, roughness: 0.8 })
  const crowd = Array.from({ length: 8 }, (_, i) => {
    const extra = actor.clone()
    extra.traverse(object => {
      if (object instanceof THREE.Mesh) {
        object.material = crowdMaterial
      }
    })
    const side = i % 2 === 0 ? 1 : -1
    extra.position.set(side * (1.8 + Math.floor(i / 2) * 1.65), 0, 0)
    extra.rotation.y = -side * Math.PI / 2
    extra.visible = false
    scene.add(extra)
    return extra
  })
  const ground = new THREE.Plane(new THREE.Vector3(0, 1, 0), 0)
  const ray = new THREE.Raycaster()
  let position: Position
  let index = 0
  let mode: PanoramaMode = "sphere"
  function draw() {
    renderer.render(scene, camera)
  }
  function orbit(next: number, projection: PanoramaMode) {
    index = (next + 12) % 12
    mode = projection
    const view = getPanoramaViews(mode, 12, 0, 0)[index]
    const azimuth = THREE.MathUtils.degToRad(view.yaw)
    const pitch = mode === "cylinder" ? 12 : 30 + view.pitch * 0.55
    const elevation = THREE.MathUtils.degToRad(pitch)
    const radius = 15 * Math.cos(elevation)
    camera.position.set(radius * Math.sin(azimuth), 1 + 15 * Math.sin(elevation), radius * Math.cos(azimuth))
    camera.lookAt(0, 0.9, 0)
    draw()
    return `水平 ${view.yaw}° · 俯仰 ${pitch}°`
  }
  // 用已排机位输出干净画面。临时查看角度、窗口比例及设备缩放不进入交付图。
  function check(expected: Position) {
    if (!position.staging || renderer.getContext().isContextLost() || position.x !== expected.x ||
        position.z !== expected.z || position.yaw !== expected.yaw || position.staging.view !== expected.staging?.view ||
        position.staging.extras !== expected.staging.extras ||
        position.staging.motion !== expected.staging.motion || position.staging.light !== expected.staging.light) {
      throw new Error("请检查已排机位和三维视图")
    }
    return position.staging
  }
  // 对白排演独占只读视图。固定演员、轴线和镜头位置，不能把临时查看角度写回原分镜。
  function dialogue(frame: {
    position: { x: number; y: number; z: number }
    target: { x: number; y: number; z: number }
    focalLength: number
  }, actors: Position[]) {
    rig.pose(actors[0], 0)
    crowd.forEach((member, index) => {
      const point = actors[index + 1]
      member.visible = !!point
      if (point) {
        member.position.set(point.x, 0, point.z)
        member.rotation.y = THREE.MathUtils.degToRad(point.yaw)
      }
    })
    camera.position.copy(frame.position)
    camera.lookAt(frame.target.x, frame.target.y, frame.target.z)
    camera.fov = THREE.MathUtils.radToDeg(2 * Math.atan(18 / (16 / 9 * frame.focalLength)))
    camera.updateProjectionMatrix()
    draw()
  }
  let recording = false
  async function motion(expected: Position, duration: number, overlay?: (source: HTMLCanvasElement, progress: number) => HTMLCanvasElement) {
    const staging = check(expected)
    if (!staging.motion || recording) {
      throw new Error("请选择动作")
    }
    const previous = { index, mode }
    const size = renderer.getSize(new THREE.Vector2())
    const scale = renderer.getPixelRatio()
    const original = camera.aspect
    recording = true
    try {
      renderer.setPixelRatio(1)
      renderer.setSize(1280, 720, false)
      camera.aspect = 16 / 9
      camera.updateProjectionMatrix()
      orbit(staging.view, "cylinder")
      const center = new THREE.Vector3(expected.x, 1, expected.z)
      camera.position.sub(new THREE.Vector3(0, 1, 0)).setLength(4.8).add(center)
      camera.lookAt(center)
      return await encodeMotion(duration, progress => {
        check(expected)
        rig.pose(expected, progress)
        draw()
        return overlay ? overlay(canvas, progress) : canvas
      })
    } finally {
      recording = false
      rig.pose(position, 0)
      renderer.setPixelRatio(scale)
      renderer.setSize(size.x, size.y)
      camera.aspect = original
      camera.updateProjectionMatrix()
      orbit(previous.index, previous.mode)
    }
  }
  function capture(purpose: "FOUR_VIEWS" | "KEYFRAME", expected: Position) {
    const staging = check(expected)
    const sheet = document.createElement("canvas")
    sheet.width = 1280
    sheet.height = 720
    const ctx = sheet.getContext("2d")!
    const views = purpose === "FOUR_VIEWS" ? [0, 3, 6, 9] : [staging.view]
    const columns = views.length === 4 ? 2 : 1
    const width = sheet.width / columns
    const height = sheet.height / columns
    const size = renderer.getSize(new THREE.Vector2())
    const scale = renderer.getPixelRatio()
    const original = { aspect: camera.aspect, index, mode }
    try {
      renderer.setPixelRatio(1)
      renderer.setSize(width, height, false)
      camera.aspect = width / height
      camera.updateProjectionMatrix()
      views.forEach((view, i) => {
        orbit(view, "cylinder")
        ctx.drawImage(canvas, i % columns * width, Math.floor(i / columns) * height)
      })
    } finally {
      renderer.setPixelRatio(scale)
      renderer.setSize(size.x, size.y)
      camera.aspect = original.aspect
      camera.updateProjectionMatrix()
      orbit(original.index, original.mode)
    }
    return sheet
  }
  function set(next: Position) {
    position = next
    crowd.forEach((person, i) => {
      person.visible = !!next.staging && i < next.staging.extras
      person.position.z = next.z
    })
    const light = next.staging?.light
    key.color.set(light === "COOL" ? 0x8cbcff : light === "WARM" ? 0xffb274 : 0xffeee2)
    key.position.set(light === "COOL" ? -5 : 4, light ? 3 : 8, 5)
    rig.pose(next, 0)
    draw()
  }
  function move(event: PointerEvent) {
    if (recording || !editable || !position || !canvas.hasPointerCapture(event.pointerId)) {
      return
    }
    const rect = canvas.getBoundingClientRect()
    const mouse = new THREE.Vector2(
      (event.clientX - rect.left) / rect.width * 2 - 1,
      1 - (event.clientY - rect.top) / rect.height * 2,
    )
    ray.setFromCamera(mouse, camera)
    const hit = ray.ray.intersectPlane(ground, new THREE.Vector3())
    if (hit && Math.abs(hit.x) <= 10 && Math.abs(hit.z) <= 10) {
      set({ ...position, x: Number(hit.x.toFixed(2)), z: Number(hit.z.toFixed(2)) })
      onMove(position)
    }
  }
  canvas.onpointerdown = event => {
    if (editable && event.button === 0) {
      canvas.setPointerCapture(event.pointerId)
      move(event)
    }
  }
  canvas.onpointermove = move
  canvas.addEventListener("webglcontextlost", onLoss)
  const resize = new ResizeObserver(() => {
    if (!recording && element.clientWidth && element.clientHeight) {
      camera.aspect = element.clientWidth / element.clientHeight
      camera.updateProjectionMatrix()
      renderer.setSize(element.clientWidth, element.clientHeight)
      draw()
    }
  })
  resize.observe(element)
  return {
    set,
    dialogue,
    orbit,
    capture,
    motion,
    dispose() {
      resize.disconnect()
      canvas.removeEventListener("webglcontextlost", onLoss)
      rig.dispose()
      grid.dispose()
      crowdMaterial.dispose()
      renderer.dispose()
      renderer.forceContextLoss()
      canvas.remove()
    },
  }
}
