// 按 Toonflow-app 2112d7cd · worldWeather.ts 的风向、阵风积分和分层强度适配，MIT。
import { skyEffects } from "./sky-effects"
import {
  BufferAttribute, BufferGeometry, Color, FogExp2, LineBasicMaterial, LineSegments, Points, PointsMaterial, Vector3,
  type Scene,
} from "three"

export type Climate = {
  aurora: number; hue?: string; bearing?: number; rainbow: number; thunder: number; meteors: number; sand: number
  rain: number; snow: number; hail: number; mist: number; cover: number; angle: number; wind: number
}

function gust(time: number, wind: number) {
  const speed = 38 * wind ** 1.35
  const phase = time + 0.24 * (1 - Math.cos(time * 0.67)) / 0.67 +
    0.14 * (Math.cos(1.1) - Math.cos(time * 1.73 + 1.1)) / 1.73 +
    0.08 * (Math.cos(0.7) - Math.cos(time * 0.23 + 0.7)) / 0.23
  return speed * phase
}

function repeat(value: number, side: number) {
  return value - side * Math.floor(value / side + 0.5)
}

function random(seed: number) {
  const result = Math.sin(seed * 127.1 + 43.7) * 43758.5453
  return result - Math.floor(result)
}

export function weather(scene: Scene, climate: Climate) {
  const { rain, snow, hail, mist, cover, angle, wind } = climate
  const direction = new Vector3(Math.cos(angle * Math.PI / 180), 0, Math.sin(angle * Math.PI / 180))
  const sky = new Color(0x252c34).lerp(new Color(0x8e9da6), cover)
  const fog = new Color(0xbac1c8).lerp(new Color(0xbc8a53), climate.sand)
  scene.background = sky.lerp(fog, mist)
  if (mist > 0) {
    scene.fog = new FogExp2(fog, 0.055 * mist)
  }
  const sampleSky = skyEffects(scene, climate, sky)
  const layers: ((time: number, eye: Vector3) => void)[] = []
  function add(amount: number, speed: number, size: number, seed: number) {
    if (!amount) {
      return
    }
    const count = Math.ceil(amount * 3000)
    const streak = !size
    const geometry = new BufferGeometry()
    const positions = new BufferAttribute(new Float32Array(count * (streak ? 6 : 3)), 3)
    geometry.setAttribute("position", positions)
    const style = { color: 0xe3edf5, transparent: true, opacity: streak ? 0.37 : 0.8, depthWrite: false }
    const layer = streak ? new LineSegments(geometry, new LineBasicMaterial(style)) :
      new Points(geometry, new PointsMaterial({ ...style, size }))
    layer.frustumCulled = false
    scene.add(layer)
    const source = Array.from({ length: count }, (_, i) => {
      const value = i * 4 + seed
      return new Vector3(random(value) * 24, random(value + 1) * 20, random(value + 2) * 24)
    })
    layers.push((time, eye) => {
      const shift = gust(time, wind)
      const delta = streak ? gust(time - 0.011, wind) - shift : 0
      for (let i = 0; i < count; i++) {
        const p = source[i]
        const x = eye.x + repeat(p.x + shift * direction.x - eye.x, 24)
        const z = eye.z + repeat(p.z + shift * direction.z - eye.z, 24)
        const y = eye.y + repeat(p.y - speed * time - eye.y, 20)
        if (streak) {
          positions.setXYZ(2 * i, x, y, z)
          positions.setXYZ(2 * i + 1, x + delta * direction.x, y + speed * 0.011, z + delta * direction.z)
        } else {
          positions.setXYZ(i, x, y, z)
        }
      }
      positions.needsUpdate = true
    })
  }
  add(rain, 11, 0, 1)
  add(snow, 1.4, 0.042, 60001)
  add(hail, 16, 0.06, 120001)
  return (time: number, eye: Vector3) => {
    sampleSky?.(time, eye)
    for (const sample of layers) {
      sample(time, eye)
    }
  }
}
