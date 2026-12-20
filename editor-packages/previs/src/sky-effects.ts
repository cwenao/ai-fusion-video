// Toonflow-app 2112d7cd · weatherModel.ts 图层。在相机远景球面上按时间求值。
import { BackSide, Color, Mesh, ShaderMaterial, SphereGeometry, Vector3, type Scene } from "three"
import type { Climate } from "./weather"

const vertexShader = `
varying vec3 worldRay;
void main() {
  worldRay = position;
  vec4 p = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
  gl_Position = p.xyww;
}
`
const fragmentShader = `
varying vec3 worldRay;
uniform vec3 base;
uniform vec3 hue;
uniform float angle;
uniform float clockTime;
uniform float glow;
uniform float bow;
uniform float storm;
uniform float stars;
float hash(float x) {
  return fract(sin(x * 7.192) * 938.227);
}
void main() {
  vec3 ray = normalize(worldRay);
  vec3 dir = vec3(cos(angle), 0.0, sin(angle));
  vec3 right = vec3(-dir.z, 0.0, dir.x);
  float u = dot(ray, right);
  float v = ray.y;
  float facing = dot(ray, dir);
  vec3 rgb = base;
  if (v > 0.0) {
    float wave = sin(8.0*u + clockTime*0.43) + 0.3*sin(19.0*u - clockTime*0.73);
    float y = v - (0.31 + wave*0.08);
    float curtain = smoothstep(-0.055, 0.025, y) * exp(-max(0.0,y)*6.5);
    float rays = 0.66 + 0.19*sin(75.0*u + wave*3.0) + 0.15*cos(139.0*u - clockTime);
    rgb += mix(hue, vec3(0.26,0.04,0.79), smoothstep(0.0,0.54,y)) *
      curtain * glow * rays * smoothstep(0.12, 0.82, facing);
    float arc = acos(clamp(facing,-1.0,1.0));
    float t = (arc - 0.687)/0.062;
    vec3 band = clamp(1.45 - abs(t - vec3(0.86,0.52,0.16))*3.4, 0.0, 1.0);
    rgb += band * bow * 0.51 * smoothstep(0.0,0.16,v);
    float cycle = floor(clockTime/6.2);
    float strike = mod(clockTime,6.2) - 1.3 - 2.4*hash(cycle);
    float pulse = smoothstep(-0.22,0.0,strike) * exp(-max(strike,0.0)*4.0);
    float bolt = u - hash(cycle+7.0) + 0.5 - 0.02*sin(v*50.0) - 0.009*cos(v*235.0);
    rgb += vec3(0.69,0.81,1.0) * pulse * storm *
      (0.18 + smoothstep(0.15,0.95,facing) * exp(-abs(bolt)*370.0) * 2.0);
    for (int i=0; i<6; i++) {
      float lap = clockTime * 0.38 + float(i)/6.0;
      float k = floor(lap) * 6.0 + float(i);
      vec3 at = normalize(vec3(hash(k)*2.0-1.0, 0.38+hash(k+3.0), hash(k+17.0)*2.0-1.0));
      vec3 axis = normalize(cross(at,vec3(0.25,1.0,-0.63)));
      float age = fract(lap);
      float along = dot(ray,axis) - age*0.8 + 0.3;
      float lateral = dot(ray,cross(at,axis));
      float tail = exp(-abs(lateral)*740.0 - abs(along)*(along>0.0?850.0:19.0));
      rgb += vec3(0.75,0.92,1.0)*tail*stars*step(0.0,dot(at,ray))*sin(age*3.141593);
    }
  }
  gl_FragColor = vec4(rgb,1.0);
  #include <colorspace_fragment>
}
`

export function skyEffects(scene: Scene, climate: Climate, base: Color) {
  const { aurora, rainbow, thunder, meteors, hue, bearing } = climate
  if (!aurora && !rainbow && !thunder && !meteors) {
    return
  }
  const clockTime = { value: 0 }
  const shell = new Mesh(new SphereGeometry(1, 48, 24), new ShaderMaterial({
    vertexShader, fragmentShader, depthWrite: false, side: BackSide, toneMapped: false,
    uniforms: {
      base: { value: base }, hue: { value: new Color(hue ?? "#53ffac") }, clockTime,
      angle: { value: (bearing ?? 0) * Math.PI / 180 }, glow: { value: aurora },
      bow: { value: rainbow }, storm: { value: thunder }, stars: { value: meteors },
    },
  }))
  shell.frustumCulled = false
  scene.add(shell)
  return (time: number, eye: Vector3) => {
    shell.position.copy(eye)
    clockTime.value = time
  }
}
