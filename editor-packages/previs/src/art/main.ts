import { createApp, h, onMounted, onUnmounted, shallowRef } from "vue"
import { connect } from "../connect"
import { drawLayer, type Point, type View, type Rect, type Stroke } from "./drawing"

type Gesture = {
  pointer: number
  start: Point
  bounds: Rect
  resize: boolean
  stroke?: Stroke
}

function clamp(n: number, min: number, max: number) {
  return Math.max(min, Math.min(max, Math.round(n)))
}

connect("art", ({ input, send, port, instanceId }) => {
  const fail = () => send("error")
  const app = createApp({
    setup() {
      const source = URL.createObjectURL(input.original)
      const images = new Map<string, string>()
      const view = shallowRef<View>()
      let gesture: Gesture | undefined
      let baseline: View
      let request = 0
      let waiting = false

      function point(event: PointerEvent): Point {
        const rect = (event.currentTarget as SVGSVGElement).getBoundingClientRect()
        return [
          (event.clientX - rect.left) * baseline.width / rect.width,
          (event.clientY - rect.top) * baseline.height / rect.height,
        ]
      }
      function cancel() {
        if (gesture) {
          gesture = undefined
          view.value = baseline
        }
      }
      function move(event: PointerEvent, finish: boolean) {
        if (!gesture || gesture.pointer !== event.pointerId) {
          return
        }
        const { bounds, stroke, start, resize } = gesture
        const { x, y, w, h } = bounds
        const [px, py] = point(event)
        const { selected, width, height } = baseline
        const layers = baseline.layers.slice()
        if (stroke) {
          const p: Point = [clamp((px - x) * 10000 / w, 0, 10000), clamp((py - y) * 10000 / h, 0, 10000)]
          const last = stroke.points.at(-1)
          if (!last || last[0] !== p[0] || last[1] !== p[1]) {
            if (stroke.points.length === 512) {
              stroke.points = stroke.points.filter((_, i) => i % 2 === 0)
            }
            stroke.points.push(p)
          }
          const layer = layers[selected]!
          layers[selected] = { ...layer, mask: [...layer.mask!, stroke] }
          view.value = { ...baseline, layers }
          if (finish) {
            send("stroke", { request, points: stroke.points })
          }
        } else {
          const dx = px - start[0]
          const dy = py - start[1]
          const outline = resize ? { x, y, w: clamp(w + dx, 1, width - x), h: clamp(h + dy, 1, height - y) } :
            { x: clamp(x + dx, 0, width - w), y: clamp(y + dy, 0, height - h), w, h }
          if (selected >= 0) {
            layers[selected] = { ...layers[selected]!, ...outline }
          }
          view.value = { ...baseline, layers, outline }
          if (finish) {
            send("rect", { request, ...outline })
          }
        }
        if (finish) {
          gesture = undefined
          waiting = true
        }
      }
      function begin(event: PointerEvent) {
        if (!input.editable || baseline.action === "view" || waiting || gesture || event.button !== 0 || !event.isPrimary) {
          return
        }
        const paint = baseline.action === "paint"
        const bounds = paint ? baseline.layers[baseline.selected]! : baseline.outline!
        const start = point(event)
        if (start[0] < bounds.x || start[1] < bounds.y ||
            start[0] > bounds.x + bounds.w || start[1] > bounds.y + bounds.h) {
          return
        }
        const root = event.currentTarget as SVGSVGElement
        root.setPointerCapture(event.pointerId)
        const inset = baseline.width * 14 / root.getBoundingClientRect().width
        gesture = {
          pointer: event.pointerId, start, bounds,
          resize: start[0] >= bounds.x + bounds.w - Math.min(bounds.w / 3, inset) &&
            start[1] >= bounds.y + bounds.h - Math.min(bounds.h / 3, inset),
          stroke: paint ? { ...baseline.brush!, points: [] } : undefined,
        }
        move(event, false)
      }
      onMounted(() => {
        port.onmessageerror = fail
        port.onmessage = ({ data }) => {
          if (data?.instanceId !== instanceId || data.protocol !== 1 || data.seq !== ++request ||
              data.type !== "layers" || (!input.editable && data.view.action !== "view")) {
            fail()
            return
          }
          gesture = undefined
          waiting = false
          baseline = data.view
          const files = data.files as Map<string, Blob>
          for (const [key, url] of images) {
            if (!files.has(key)) {
              URL.revokeObjectURL(url)
              images.delete(key)
            }
          }
          for (const [key, file] of files) {
            if (!images.has(key)) {
              images.set(key, URL.createObjectURL(file))
            }
          }
          view.value = baseline
        }
        send("mounted")
      })
      onUnmounted(() => {
        port.close()
        URL.revokeObjectURL(source)
        for (const url of images.values()) {
          URL.revokeObjectURL(url)
        }
      })
      return () => {
        if (!view.value) {
          return null
        }
        const { frame, width, height, layers, outline, action } = view.value
        const group = (background: boolean) => layers.map((layer, i) =>
          layer && (layer.kind === "background") === background && drawLayer(layer, i, images, fail))
        return h("svg", {
          width: "100%", height: "100%", viewBox: [frame.x, frame.y, frame.w, frame.h].join(" "),
          preserveAspectRatio: "none", "aria-label": "美术画布",
          cursor: action === "paint" ? "crosshair" : action === "move" ? "move" : "default",
          onPointerdown: begin, onPointermove: (event: PointerEvent) => move(event, false),
          onPointerup: (event: PointerEvent) => move(event, true), onLostpointercapture: cancel,
        }, [
          ...group(true),
          h("image", { href: source, width, height, preserveAspectRatio: "none", onError: fail }),
          ...group(false),
          outline && h("rect", { x: outline.x, y: outline.y, width: outline.w, height: outline.h,
            fill: "none", stroke: "white", "stroke-width": 2, "stroke-dasharray": "6 4", "vector-effect": "non-scaling-stroke" }),
          outline && action === "move" && h("circle", {
            cx: outline.x + outline.w, cy: outline.y + outline.h, r: 0.01,
            fill: "white", stroke: "white", "stroke-width": 16, "vector-effect": "non-scaling-stroke",
          }),
        ])
      }
    },
  })
  app.config.errorHandler = fail
  app.mount("#root")
  window.addEventListener("pagehide", () => app.unmount(), { once: true })
})
