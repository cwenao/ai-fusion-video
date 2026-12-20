// Toonflow-app 2112d7cd · performanceEffects.ts。MIT，见 ../Toonflow.LICENSE。
// Copyright (c) 2026 HBAI-Ltd. 保留粒子着色器，重接场景生命周期和绝对时间采样。
import {
  Box3, Group, InstancedBufferAttribute, InstancedBufferGeometry, Mesh, PlaneGeometry, PointLight,
  ShaderMaterial, Vector3, type Scene,
} from "three"
import type { Plan } from "./performance"

const vertexShader = `
  attribute vec4 particleSeed;
  uniform float effectTime;
  uniform float effectKind;
  uniform float intensity;
  uniform float seedOffset;
  uniform vec3 volume;
  varying vec2 spriteUv;
  varying float particleAge;
  varying float smokeParticle;
  varying float particleOpacity;
  varying float randomValue;
  void main() {
    vec4 s = fract(particleSeed + vec4(seedOffset, seedOffset * 0.73, seedOffset * 0.31, seedOffset * 0.51));
    float smoke = effectKind > 0.5 && effectKind < 1.5 ? 1.0 : step(0.63, s.w);
    float life = mix(0.7 + s.z * 0.9, 2.0 + s.z * 3.0, smoke);
    float age = fract(effectTime / life + s.x);
    float a = s.y * 6.2831853;
    float spread = sqrt(s.z);
    vec3 center = vec3(cos(a) * volume.x, 0.0, sin(a) * volume.z) * spread;
    float size;
    float opacity = 1.0;
    if (effectKind > 1.5) {
      float t = max(0.0, effectTime);
      float burst = 1.0 - exp(-t * 2.1);
      vec3 direction = normalize(vec3(cos(a) * (0.4 + s.z), 0.25 + s.x, sin(a) * (0.4 + s.z)));
      center = direction * burst * (1.0 + s.z * 1.8) * max(volume.x, volume.z) * (0.7 + intensity * 0.4);
      center.y += smoke * t * volume.y * 0.28;
      age = clamp(t / mix(1.0, 5.5, smoke), 0.0, 1.0);
      size = mix(0.9, 1.6, smoke) * (0.3 + burst) * max(volume.x, volume.z) * (0.6 + s.y * 0.7);
      opacity = smoke > 0.5 ? exp(-t * 0.5) : exp(-t * 3.7);
    } else {
      center.xz *= 1.0 + smoke * age * 0.9;
      center.y += age * volume.y * mix(1.9, 3.4, smoke);
      center.x += sin(effectTime * 1.7 + s.y * 12.0 + age * 5.0) * volume.x * age * 0.35;
      center.z += cos(effectTime * 1.3 + s.x * 17.0) * volume.z * age * 0.25;
      size = max(volume.x, volume.z) * mix(0.8, 1.5, smoke) * (0.4 + s.z * 0.7) * mix(1.0 - age * 0.65, 0.5 + age, smoke);
      opacity = sin(age * 3.14159265) * mix(1.0, 0.46, smoke);
    }
    vec4 viewCenter = modelViewMatrix * vec4(center, 1.0);
    viewCenter.xy += position.xy * size;
    gl_Position = projectionMatrix * viewCenter;
    spriteUv = uv;
    particleAge = age;
    smokeParticle = smoke;
    particleOpacity = opacity;
    randomValue = s.y;
  }
`;
const fragmentShader = `
  uniform float effectTime;
  uniform float envelope;
  uniform float intensity;
  varying vec2 spriteUv;
  varying float particleAge;
  varying float smokeParticle;
  varying float particleOpacity;
  varying float randomValue;
  float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
  }
  float noise(vec2 p) {
    vec2 i = floor(p), f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1, 0)), f.x), mix(hash(i + vec2(0, 1)), hash(i + vec2(1, 1)), f.x), f.y);
  }
  void main() {
    vec2 p = spriteUv * 2.0 - 1.0;
    float n = noise(spriteUv * 5.0 + vec2(randomValue * 30.0, -effectTime * 1.5));
    n += noise(spriteUv * 11.0 - vec2(effectTime * 0.6, effectTime * 2.0)) * 0.35;
    float edge = 1.0 - smoothstep(0.3, 1.0, length(p) + (n - 0.65) * 0.28);
    float alpha = edge * particleOpacity * envelope * min(1.0, intensity) * mix(0.78, 0.23, smokeParticle);
    if (alpha < 0.005) {
      discard;
    }
    float heat = clamp((1.0 - particleAge) * 0.7 + (1.0 - length(p)) * 0.5 + n * 0.15, 0.0, 1.0);
    vec3 fire = mix(vec3(0.65, 0.025, 0.002), vec3(1.8, 0.38, 0.025), smoothstep(0.1, 0.65, heat));
    fire = mix(fire, vec3(2.0, 1.35, 0.42), smoothstep(0.65, 1.0, heat));
    vec3 smoke = mix(vec3(0.055, 0.06, 0.067), vec3(0.28, 0.27, 0.25), n * 0.55 + particleAge * 0.2);
    gl_FragColor = vec4(mix(fire * (0.8 + intensity * 0.25), smoke, smokeParticle), alpha);
    #include <tonemapping_fragment>
    #include <colorspace_fragment>
  }
`;

function seed(index: number) {
  const n = Math.sin(index * 127.1 + 43.7) * 43758.5453
  return n - Math.floor(n)
}

export function particles(scene: Scene, groups: Group[]) {
  const geometry = new InstancedBufferGeometry()
  const quad = new PlaneGeometry()
  geometry.setAttribute("position", quad.getAttribute("position"))
  geometry.setAttribute("uv", quad.getAttribute("uv"))
  geometry.setIndex(quad.getIndex())
  geometry.setAttribute("particleSeed", new InstancedBufferAttribute(Float32Array.from({ length: 640 }, (_, i) => seed(i)), 4))
  geometry.instanceCount = 160
  quad.dispose()
  const light = new PointLight("#ff9335", 0, 30, 2)
  const layer = new Group()
  layer.add(light)
  scene.add(layer)
  function make() {
    const material = new ShaderMaterial({
      vertexShader, fragmentShader, transparent: true, depthWrite: false, toneMapped: false,
      uniforms: {
        effectTime: { value: 0 }, effectKind: { value: 0 }, intensity: { value: 1 },
        seedOffset: { value: 0 }, volume: { value: new Vector3() }, envelope: { value: 0 },
      },
    })
    const mesh = new Mesh(geometry, material)
    mesh.frustumCulled = false
    layer.add(mesh)
    return mesh
  }
  const pool: ReturnType<typeof make>[] = [make()]
  pool[0].visible = false
  const bounds = new Box3()
  const size = new Vector3()
  function show(plans: Plan[], time?: number) {
    let count = 0
    light.intensity = 0
    if (time !== undefined) {
      for (const plan of plans) {
        const group = groups[plan.object]
        const clock = time - plan.start
        for (const clip of plan.clips) {
          if (clip.kind !== "effect" || !group.visible || clock < clip.start || clock >= clip.end) {
            continue
          }
          group.updateWorldMatrix(true, true)
          bounds.setFromObject(group)
          if (bounds.isEmpty()) {
            continue
          }
          const mesh = pool[count] ??= make()
          count++
          mesh.visible = true
          const uniforms = mesh.material.uniforms
          const elapsed = (clock - clip.start) * clip.rate
          const power = clip.intensity ?? 1
          const fade = Math.min(1, elapsed / 0.12, (clip.end - clock) * clip.rate / 0.65)
          uniforms.effectTime.value = clip.sourceIn + elapsed
          uniforms.effectKind.value = clip.effect === "fire" ? 0 : clip.effect === "smoke" ? 1 : 2
          uniforms.intensity.value = power
          uniforms.seedOffset.value = seed(plan.object + clip.start)
          uniforms.envelope.value = fade
          bounds.getSize(size)
          uniforms.volume.value.set(Math.max(0.3, size.x * 0.4), Math.max(0.8, size.y), Math.max(0.3, size.z * 0.4))
          if (clip.offset) {
            mesh.position.fromArray(clip.offset).applyMatrix4(group.matrixWorld)
          } else {
            bounds.getCenter(mesh.position)
            mesh.position.y = bounds.min.y + size.y * 0.2
          }
          const energy = clip.effect === "explosion" ? Math.exp(-uniforms.effectTime.value * 4) * 150 :
            clip.effect === "fire" ? 18 + 3 * Math.sin(elapsed * 17) : 0
          if (energy * power * fade > light.intensity) {
            light.position.copy(mesh.position)
            light.intensity = energy * power * fade
          }
        }
      }
    }
    for (let i = count; i < pool.length; i++) {
      pool[i].visible = false
    }
  }
  return show
}
