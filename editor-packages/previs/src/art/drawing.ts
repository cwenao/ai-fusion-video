import { h } from "vue"

export type Rect = { x: number; y: number; w: number; h: number }
export type Point = [number, number]
export type Stroke = { erase: boolean; size: number; points: Point[] }
export type Layer = Rect & { opacity: number; mask?: Stroke[] } & (
  { kind: "fill" | "light"; color: string } | { kind: "image" | "background" | "text"; sha256: string }
)
export type View = {
  width: number
  height: number
  frame: Rect
  layers: (Layer | null)[]
  selected: number
  action: "move" | "paint" | "view"
  outline?: Rect
  brush?: Pick<Stroke, "erase" | "size">
}

function mark(stroke: Stroke, width: number, height: number) {
  const points = stroke.points.map(([x, y]) => [x * width / 10000, y * height / 10000])
  const color = stroke.erase ? "black" : "white"
  const size = Math.min(width, height) * stroke.size / 100
  if (points.length === 1) {
    return h("circle", { cx: points[0][0], cy: points[0][1], r: size / 2, fill: color })
  }
  return h("polyline", {
    points: points.map(value => value.join(",")).join(" "), stroke: color, "stroke-width": size,
    "stroke-linecap": "round", "stroke-linejoin": "round", fill: "none",
  })
}

export function drawLayer(layer: Layer, id: number, images: Map<string, string>, fail: () => void) {
  const { w: width, h: height, x, y, mask } = layer
  const bounds = { x: 0, y: 0, width, height }
  const light = "light-" + id
  const filter = "mask-" + id
  const props = { width, height, mask: mask && "url(#" + filter + ")" }
  return h("svg", { key: id, width, height, x, y, opacity: layer.opacity / 100, overflow: "hidden" }, [
    h("defs", [
      layer.kind === "light" && h("radialGradient", { id: light }, [
        h("stop", { "stop-color": layer.color }),
        h("stop", { offset: "100%", "stop-color": layer.color, "stop-opacity": 0 }),
      ]),
      mask && h("mask", { id: filter, maskUnits: "userSpaceOnUse", ...bounds }, [
        h("rect", { ...bounds, fill: "black" }),
        ...mask.map(stroke => mark(stroke, width, height)),
      ]),
    ]),
    "sha256" in layer ? h("image", {
      ...props, preserveAspectRatio: "none", href: images.get(layer.sha256), onError: fail,
    }) : h("rect", { ...props, fill: layer.kind === "fill" ? layer.color : "url(#" + light + ")" }),
  ])
}
