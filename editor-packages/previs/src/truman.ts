import { debris } from "./debris"
import { particles } from "./particles"
import { weather, type Climate } from "./weather"
import { poseLibrary } from "./pose-library"
import { landscape, type Landscape } from "./landscape"
import { groundRoute } from "./terrain"
import { clearance, firstOverlaps } from "./clearance"
import * as THREE from "three"
import { GLTFLoader } from "three/examples/jsm/loaders/GLTFLoader.js"
import { clone } from "three/examples/jsm/utils/SkeletonUtils.js"
import { bindDrag } from "./drag"
import { capsulePerson } from "./capsule-person"
import { createRiggedPerson } from "./rigged-person"
import { CaptionError, reviewOverlay } from "./review"
import { captureScene } from "./scene-capture"
import { direct, type Plan } from "./performance"
import { followSubject, type Tracking } from "./tracking"
import { sampleShot, type CameraPose, type Shot, type Vector } from "./camera-take"

class MissingPartError extends Error {
}

class ContactError extends Error {
}

type Item = {
  position: Vector; rotation: Vector; scale: Vector; color: string; visible: boolean
  model: number; shape?: string; normalize?: boolean; transform?: { scale: number; offset: Vector }
}
type World = {
  climate: Climate
  terrain?: Landscape
  objects: Item[]
  files: ArrayBuffer[]
  library?: ArrayBuffer
  view: { position: Vector; target: Vector; fov?: number }
  cameras: { frame: CameraPose; shots: (Shot & { track?: Tracking })[]; track?: Tracking }[]
  plans: Plan[]
  grid: boolean
  format: string
  light?: { sun?: number; sunColor?: string; ambient?: number; color?: string; azimuth?: number; elevation?: number }
}
type Direction = Pick<World, "cameras" | "plans" | "light">
type Playback = { time: number; blackout: boolean; running: boolean }
type Edit = { index: number; axis: "x" | "y" | "z" | "focalLength"; value: number }

function primitive(shape: string, color: string) {
  // Toonflow-app 2112d7cd · sceneViewport.ts。尺寸参与机位、贴地、避障和取景判断。
  function geometry() {
    switch (shape) {
      case "box": return new THREE.BoxGeometry(1.5, 1.5, 1.5)
      case "cuboid": return new THREE.BoxGeometry(2.4, 1.2, 1.2)
      case "sphere": return new THREE.SphereGeometry(0.75, 32, 20)
      case "cylinder": return new THREE.CylinderGeometry(0.6, 0.6, 1.8, 32)
      case "cone": return new THREE.ConeGeometry(0.75, 1.8, 32)
      case "frustum": return new THREE.CylinderGeometry(0.4, 0.75, 1.5, 32)
      case "torus": return new THREE.TorusGeometry(0.65, 0.2, 16, 48)
      case "plane": return new THREE.BoxGeometry(3, 0.08, 3)
      case "backdrop": return new THREE.PlaneGeometry(6, 3.4)
      case "disc": return new THREE.CylinderGeometry(0.9, 0.9, 0.08, 48)
      case "pyramid": return new THREE.ConeGeometry(1.5 / Math.sqrt(2), 1.5, 4).rotateY(Math.PI / 4)
      case "capsule": return new THREE.CapsuleGeometry(0.4, 1, 8, 24)
      default: throw new Error("未知场景几何体")
    }
  }
  const mesh = new THREE.Mesh(geometry(), new THREE.MeshStandardMaterial({ color, roughness: 0.72, metalness: 0.05 }))
  mesh.geometry.computeBoundingBox()
  mesh.position.y = -mesh.geometry.boundingBox!.min.y
  return mesh
}

function positionModel(item: Item, model: THREE.Group) {
  const pivot = new THREE.Group()
  pivot.add(clone(model))
  const bounds = new THREE.Box3().setFromObject(pivot)
  const size = bounds.getSize(new THREE.Vector3())
  const extent = Math.max(size.x, size.y, size.z)
  if (bounds.isEmpty() || !Number.isFinite(extent) || extent < 1e-6) {
    throw new Error("模型没有可见几何体")
  }
  const center = bounds.getCenter(new THREE.Vector3())
  if (item.transform) {
    pivot.position.copy(item.transform.offset)
  } else {
    pivot.position.set(-center.x, -bounds.min.y, -center.z)
  }
  const group = new THREE.Group()
  group.add(pivot)
  group.scale.setScalar(item.transform?.scale ?? (item.normalize === false ? 1 : 3 / extent))
  return group
}

function release(roots: THREE.Object3D[]) {
  const resources = new Set<THREE.BufferGeometry | THREE.Material | THREE.Texture | THREE.Skeleton>()
  for (const root of roots) {
    root.traverse(node => {
      if (node instanceof THREE.InstancedMesh) {
        node.dispose()
      }
      if (node instanceof THREE.SkinnedMesh) {
        resources.add(node.skeleton)
      }
      if (node instanceof THREE.Mesh || node instanceof THREE.Line || node instanceof THREE.Points) {
        resources.add(node.geometry)
        for (const material of Array.isArray(node.material) ? node.material : [node.material]) {
          resources.add(material)
          for (const field of Object.values(material)) {
            if (field instanceof THREE.Texture) {
              resources.add(field)
            }
          }
        }
      }
    })
  }
  for (const resource of resources) {
    if (resource instanceof THREE.Texture && resource.image instanceof ImageBitmap) {
      resource.image.close()
    }
    resource.dispose()
  }
}

export async function openWorld(
  world: World, port: MessagePort, instance: string, send: (type: string, value?: unknown) => void, editable: boolean,
) {
  const scene = new THREE.Scene()
  const manager = new THREE.LoadingManager()
  let broken = false
  manager.onError = () => {
    broken = true
  }
  manager.setURLModifier(url => {
    if (!url.startsWith("blob:" + location.origin + "/")) {
      throw new Error("模型含未登记的外部资源")
    }
    return url
  })
  const models: THREE.Group[] = []
  const loader = new GLTFLoader(manager)
  const fail = () => send("error")
  let renderer: THREE.WebGLRenderer | undefined
  let observer: ResizeObserver | undefined
  let closed = false
  let drag: ReturnType<typeof bindDrag> | undefined
  let performance: ReturnType<typeof direct> | undefined

  function dispose() {
    closed = true
    observer?.disconnect()
    drag?.dispose()
    performance?.dispose()
    port.close()
    if (renderer) {
      renderer.domElement.removeEventListener("webglcontextlost", fail)
      renderer.dispose()
      renderer.forceContextLoss()
    }
    release([scene, ...models])
  }
  window.addEventListener("pagehide", dispose, { once: true })
  try {
    for (const bytes of world.files) {
      const file = await loader.parseAsync(bytes, "")
      if (closed) {
        release(file.scenes)
        return
      }
      models.push(file.scene)
      if (broken) {
        throw new Error("模型贴图无法显示")
      }
    }
    const actors = new Map<number, THREE.Group>()
    const people = new Map<string, THREE.Group>()
    const library = world.library && poseLibrary(world.library)
    const groups = world.objects.map((item, index) => {
      const group = new THREE.Group()
      if (item.model >= 0) {
        group.add(positionModel(item, models[item.model]))
      } else if (item.shape === "riggedPerson") {
        const source = people.get(item.color)
        const actor = source ? clone(source) as THREE.Group : createRiggedPerson(item.color)
        if (!source) {
          people.set(item.color, actor)
        }
        if (library && !source) {
          actor.animations = [...actor.animations, ...library]
        }
        actors.set(index, actor)
        group.add(actor)
      } else if (item.shape === "person" || item.shape === "seatedPerson" || item.shape === "kneelingPerson") {
        const actor = capsulePerson(item.shape, item.color, library)
        if (item.shape === "person") {
          actors.set(index, actor)
        }
        group.add(actor)
      } else {
        group.add(primitive(item.shape!, item.color))
      }
      group.visible = item.visible
      const rad = THREE.MathUtils.degToRad
      group.rotation.set(rad(item.rotation.x), rad(item.rotation.y), rad(item.rotation.z))
      group.scale.copy(item.scale)
      scene.add(group)
      return group
    })
    let direction: Direction = world
    let pending: Direction | undefined
    let staging = direct(groups, world.plans, actors)
    performance = staging
    const trackTarget = followSubject(groups, world.cameras.flatMap(camera => [
      camera.track, ...camera.shots.map(shot => shot.track),
    ]))
    const black = new THREE.Scene()
    black.background = new THREE.Color(0)
    let blackout = false
    const atmosphere = weather(scene, world.climate)
    const effects = particles(scene, groups)
    const fragments = debris(scene, groups, world.terrain)
    if (world.terrain) {
      scene.add(landscape(world.terrain))
    }
    if (world.grid) {
      scene.add(new THREE.GridHelper(60, 60))
    }
    const sun = new THREE.DirectionalLight(world.light?.sunColor ?? 0xffeee0, world.light?.sun ?? 2.5)
    const sky = new THREE.HemisphereLight(world.light?.color ?? 0xe1ebff, 0x827c74)
    scene.add(sun, sky)
    function lightScene(light: World["light"]) {
      sun.intensity = light?.sun ?? 2.5
      sky.intensity = light?.ambient ?? 1.6
      const azimuth = light?.azimuth === undefined ? Math.atan2(5, 4) : THREE.MathUtils.degToRad(light.azimuth)
      const elevation = light?.elevation === undefined ? Math.atan2(9, Math.hypot(4, 5)) : THREE.MathUtils.degToRad(light.elevation)
      const radius = Math.cos(elevation)
      sun.position.set(radius * Math.cos(azimuth), Math.sin(elevation), radius * Math.sin(azimuth))
    }
    lightScene(direction.light)
    const [w, h] = world.format.split(":").map(Number)
    const aspect = w / h
    const camera = new THREE.PerspectiveCamera(45, aspect, 0.02, 40000)
    const engine = new THREE.WebGLRenderer({ antialias: true })
    renderer = engine
    engine.setPixelRatio(Math.min(2, devicePixelRatio))
    engine.domElement.addEventListener("webglcontextlost", fail)
    const root = document.getElementById("root")!
    root.append(engine.domElement)
    function draw() {
      engine.render(blackout ? black : scene, camera)
    }
    let seq = 0
    let capturing = false
    if (editable) {
      drag = bindDrag(engine.domElement, camera, groups, draw, (index, x, z) => {
        send("placed", { request: seq, index, x, z })
      })
    }
    const resize = () => {
      engine.setSize(innerWidth, innerHeight)
      if (!capturing) {
        draw()
      }
    }
    // 初次静态绘制早于 mounted。握手完成前不得发送诊断，后续只发送状态变化。
    let mounted = false
    let warning = ""
    function pose(edits: Edit[], time?: number) {
      for (const [i, group] of groups.entries()) {
        group.position.copy(world.objects[i].position)
      }
      for (const edit of edits) {
        if (edit.axis !== "focalLength") {
          groups[edit.index].position[edit.axis] = edit.value
        }
      }
      return staging.sample(time)
    }
    function update(index: number, edits: Edit[], shot: number, playback?: Playback, output: THREE.WebGLRenderer | null = engine) {
      drag?.reset(!playback && !capturing)
      blackout = playback?.blackout === true
      const track = direction.cameras[index]
      const take = track?.shots[shot]
      let focal = track?.frame.focalLength
      for (const edit of edits) {
        if (edit.axis === "focalLength" && shot < 0 && edit.index === index) {
          focal = edit.value
        }
      }
      const missed = pose(edits, playback?.time)
      const missing = output ? fragments(staging.plans, playback?.time, at => pose(edits, at)) : []
      const issues = JSON.stringify([missed, missing])
      if (mounted && output === engine && warning !== issues) {
        warning = issues
        send("contacts", { missed, missing })
      }
      if (capturing && missing.length) {
        throw new MissingPartError()
      }
      if (capturing && missed.length) {
        throw new ContactError()
      }
      const time = playback?.time ?? 0
      const aim = (pose: CameraPose) => trackTarget(index, shot, take?.track ?? track?.track, pose, time, !!playback?.running)
      const frame = take
        ? sampleShot(take, (time - take.start) / (take.end - take.start), aim)
        : track && aim(track.frame)
      if (take) {
        focal = frame.focalLength
      }
      const view = index < 0 ? world.view : frame
      camera.position.copy(view.position)
      if (frame?.up) {
        camera.up.copy(frame.up)
      } else {
        camera.up.set(0, 1, 0)
      }
      camera.lookAt(view.target.x, view.target.y, view.target.z)
      if (index < 0) {
        camera.fov = world.view.fov ?? 45
      } else {
        camera.fov = THREE.MathUtils.radToDeg(2 * Math.atan(18 / (Math.max(1, aspect) * focal)))
        if (!frame.up && frame.roll) {
          camera.rotateZ(-THREE.MathUtils.degToRad(frame.roll))
        }
      }
      camera.updateProjectionMatrix()
      if (output) {
        effects(staging.plans, playback?.time)
        atmosphere(time, camera.position)
        output.render(blackout ? black : scene, camera)
      }
    }
    update(-1, [], -1)
    resize()
    observer = new ResizeObserver(resize)
    observer.observe(document.documentElement)
    let edits: Edit[] = []
    let current: { camera: number; shot: number; playback?: Playback } = { camera: -1, shot: -1 }
    function refresh() {
      try {
        // 导出期间继续使用开始时的运动和灯光，结束后再切换，避免一段视频混用两版。
        if (pending) {
          staging.sample()
          staging.dispose()
          direction = pending
          pending = undefined
          staging = direct(groups, direction.plans, actors)
          performance = staging
          lightScene(direction.light)
        }
        update(current.camera, edits, current.shot, current.playback)
      } catch {
        fail()
      }
    }
    port.onmessage = async ({ data }) => {
      if (data?.protocol !== 1 || data.instanceId !== instance || data.seq !== ++seq) {
        fail()
        return
      }
      if (data.type === "scene") {
        current = data
        if (data.direction) {
          pending = data.direction
        }
        if (data.edits) {
          edits = data.edits
        }
        if (!capturing) {
          refresh()
        }
        return
      }
      if (data.type === "terrain" && !capturing && !current.playback) {
        try {
          drag?.reset(false)
          const moving = new Set(direction.plans.flatMap(plan => [plan.object, ...plan.members]))
          const proposal = groundRoute(groups, data.index, data.floor, data.route, moving, world.terrain)
          send("terrain", { request: seq, proposal })
          drag?.reset(editable)
        } catch {
          fail()
        }
        return
      }
      if (data.type === "clearance" && !capturing) {
        try {
          const request = seq
          const result = clearance(groups, data.index)
          const start = current.playback?.time
          if (data.until !== undefined && (start === undefined || !Number.isFinite(data.until)
              || data.until <= start || data.until > start + 10 || current.playback?.running)) {
            fail()
            return
          }
          const moving = new Set(direction.plans.flatMap(plan => [plan.object, ...plan.members]))
          const hits = data.until !== undefined && start !== undefined && !result.empty
            ? await firstOverlaps(groups, data.index, moving, start, data.until, time => pose(edits, time),
              () => request === seq && !closed && !broken)
            : undefined
          if (!closed) {
            send("clearance", { request, ...result, hits })
          }
        } catch {
          fail()
        }
        return
      }
      if (data.type === "axis" && !capturing) {
        try {
          // 复用实际演绎和机位采样，不绘制检查帧。每个切入点独立跳转，不继承前一镜的跟随惯性。
          const samples = data.cuts.map((cut: { camera: number; shot: number; time: number }) => {
            update(cut.camera, edits, cut.shot, { time: cut.time, blackout: false, running: false }, null)
            const a = groups[data.a].position
            const b = groups[data.b].position
            return [a.x, a.z, b.x, b.z, camera.position.x, camera.position.z]
          })
          refresh()
          send("axis", { request: seq, samples })
        } catch {
          fail()
        }
        return
      }
      const take = direction.cameras[data.camera]?.shots[data.shot]
      if (!editable || capturing || data.type !== "capture" || !take || current.camera !== data.camera ||
          current.shot !== data.shot || !["SCENE_STILL", "SCENE_MOTION", "SCENE_REVIEW"].includes(data.purpose) ||
          Math.round((take.end - take.start) * 1000) !== data.durationMs) {
        fail()
        return
      }
      const source = edits
      const receipt = { request: data.seq, shotId: data.shotId }
      capturing = true
      try {
        const overlay = data.purpose === "SCENE_REVIEW" ? reviewOverlay(data.shotId, data.action, data.durationMs) : undefined
        const blob = await captureScene(take, aspect, data.purpose !== "SCENE_STILL", (target, time, running) => {
          if (closed) {
            throw new Error("预演已关闭")
          }
          update(data.camera, source, data.shot, { time, running, blackout: false }, target)
        }, overlay)
        send("frame", { ...receipt, blob })
      } catch (error) {
        send("captureFailed", {
          ...receipt, caption: error instanceof CaptionError, contact: error instanceof ContactError,
          missing: error instanceof MissingPartError,
        })
      } finally {
        capturing = false
        if (!closed) {
          refresh()
        }
      }
    }
    send("mounted")
    mounted = true
  } catch {
    if (!closed) {
      fail()
      dispose()
    }
  }
}
