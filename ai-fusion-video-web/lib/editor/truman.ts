import type { Landscape, SourceTrack, SourceTracking } from "./performance-source"
import type { Rehearsal } from "./rehearsal"

export type AssetFile = { objectId: string; sha256: string }
export type Edit = { axis: "x" | "y" | "z" | "focalLength"; index: number; value: number }
export type SceneLink = { camera: number; shot: number; shotId: string }
export type World = {
  scene: AssetFile
  library?: AssetFile
  models: (AssetFile & { path: string })[]
  edits: Edit[]
  motion?: Motion
  links?: SceneLink[]
}
export type LensKey = { id: string; at: number; focal: number; pan: number; tilt: number; roll: number }
export type Motion = Record<string, number | Vector[] | LensKey[]>
export type Vector = { x: number; y: number; z: number }
export type Frame = { position: Vector; target: Vector; focalLength: number; roll?: number }
export type CameraShot = {
  id: string
  start: number
  end: number
  frame: Frame
  path?: Vector[]
  aimEnd?: Vector
  keys?: LensKey[]
  track?: SourceTracking
  easing?: "linear" | "smooth"
  shake?: number
  shakeRate?: number
  note?: string
}
type ObjectItem = {
  id: string
  name: string
  position: Vector
  rotation: Vector
  scale: Vector
  visible: boolean
  color: string
  asset: { shape?: string; path?: string; normalize?: boolean; contentTransform?: { offset: Vector; scale: number } }
}
export interface Scene {
  terrain?: Landscape
  objects: ObjectItem[]
  view: { position: Vector; target: Vector; fov?: number }
  cameras?: { name: string; frame: Frame; track?: SourceTracking; shots?: CameraShot[] }[]
  life?: { enabled: boolean; tracks?: SourceTrack[] }
  gridVisible: boolean
  film?: { format?: "16:9" | "9:16" | "2.39:1" | "1.85:1" | "4:3" }
  weather?: { lighting?: {
    sunColor?: string; sunIntensity?: number; ambientColor?: string; ambientIntensity?: number
    sunAzimuth?: number; sunElevation?: number
  } }
}

export function requiredModels(text: string) {
  let data
  try {
    data = JSON.parse(text)
  } catch {
    throw new Error("无法读取 JSON，请选择 Toonflow 场景文件")
  }
  if (data?.version !== 1 || !Array.isArray(data.objects) || data.objects.length > 500) {
    throw new Error("请选择第 1 版场景，物体数量不超过 500")
  }
  const paths = new Set<string>()
  for (const item of data.objects) {
    const asset = item?.asset
    if (asset?.kind === "model") {
      if (typeof asset.path !== "string" || !/^assets\/.+\.glb$/i.test(asset.path)) {
        throw new Error("请先将模型转换为 assets 目录下的独立 GLB")
      }
      paths.add(asset.path)
    }
  }
  if (paths.size > 16) {
    throw new Error("一个场景最多可导入 16 份模型")
  }
  return Array.from(paths)
}

export function adjust(edits: Edit[], next: Edit, original: number) {
  const result = edits.filter(item => item.axis !== next.axis || item.index !== next.index)
  if (next.value !== original) {
    result.push(next)
  }
  return result
}

// 只向隔离视图传递显示数据，附件内容已在主站逐个核对，工程凭证和未编辑的元数据留在主站。
export function projection(scene: Scene, files: ArrayBuffer[], world: World, data: Rehearsal, library?: ArrayBuffer) {
  const vector = ({ x, y, z }: Vector) => ({ x, y, z })
  return {
    objects: scene.objects.map(({ position, rotation, scale, visible, color, asset }) => ({
      position: vector(position), rotation: vector(rotation), scale: vector(scale), visible, color,
      shape: asset.shape, model: world.models.findIndex(row => row.path === asset.path),
      normalize: asset.normalize, transform: asset.contentTransform,
    })),
    view: scene.view, grid: scene.gridVisible, format: scene.film?.format ?? "16:9",
    files, library, climate: data.climate, terrain: data.terrain, ...direction(scene, data),
  }
}
export type Projection = ReturnType<typeof projection>

export function direction(scene: Scene, data: Rehearsal) {
  const light = scene.weather?.lighting
  return {
    plans: data.plans,
    cameras: scene.cameras?.map((camera, i) => ({
      frame: camera.frame, track: data.directors[i].track,
      shots: camera.shots?.map(({ id, start, end, frame, path, aimEnd, keys, easing, shake, shakeRate }, j) => ({
        id, start, end, frame, path, aimEnd, keys, easing, shake, shakeRate, track: data.directors[i].shots[j].track,
      })) ?? [],
    })) ?? [],
    light: light && {
      sun: light.sunIntensity, sunColor: light.sunColor, ambient: light.ambientIntensity, color: light.ambientColor,
      azimuth: light.sunAzimuth, elevation: light.sunElevation,
    },
  }
}
export type Direction = ReturnType<typeof direction>
