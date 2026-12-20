import { openChannel } from "@/lib/editor/channel"
import { raster } from "@/lib/editor/art-layers"
import type { ArtDraft, Layer, LayerChange, Rect } from "@/lib/editor/types"
import type { Brush } from "./brush"
import { selection } from "./retouch"

export type Preview = {
  value: ArtDraft
  source: Blob
  bundle: string
  index: number
  edit: boolean
  retouch: boolean
  preview: boolean
  brush: Brush
  update: (fields: LayerChange) => void
  drawSelection: (fields: LayerChange) => void
}

export function viewport({ value, preview }: Preview) {
  return preview ? value.crop : { x: 0, y: 0, w: value.width, h: value.height }
}

function project(props: Preview) {
  const { value, retouch, index, preview, brush, edit } = props
  const { width, height, crop } = value
  const layers = retouch ? (value.retouch ? [selection(value)] : []) : value.layers
  const selected = retouch ? 0 : index
  const target = layers[selected]
  const files = new Map<string, Blob>()
  function layerView(item: Layer) {
    if (!item.visible) {
      return null
    }
    const { x, y, w, h, opacity, mask, kind } = item
    const base = { x, y, w, h, opacity, mask, kind }
    if ("sha256" in item) {
      files.set(item.sha256, item[raster].blob)
      return { ...base, sha256: item.sha256 }
    }
    return { ...base, color: item.color }
  }
  const { x, y, w, h } = retouch || !target ? crop : target
  const outline = preview ? undefined : { x, y, w, h }
  const editable = edit && !preview
  const paint = editable && target?.visible && target.mask && target.mask.length < 128
  const move = editable && !retouch && (!target || target.visible && !target.mask)
  const view = {
    width, height, selected, frame: viewport(props), layers: layers.map(layerView), outline,
    action: paint ? "paint" : move ? "move" : "view", brush: paint ? brush : undefined,
  }
  return { view, files, target }
}

function validPoints(points: unknown): points is [number, number][] {
  return Array.isArray(points) && points.length > 0 && points.length <= 512 &&
    points.every(pair => Array.isArray(pair) && pair.length === 2 &&
      pair.every(n => Number.isInteger(n) && n >= 0 && n <= 10000))
}

function validRect({ x, y, w, h }: Rect, bounds: Rect, width: number, height: number) {
  return [x, y, w, h].every(Number.isInteger) && x >= 0 && y >= 0 && w > 0 && h > 0 &&
    x + w <= width && y + h <= height &&
    (x === bounds.x && y === bounds.y || w === bounds.w && h === bounds.h)
}

// 子窗口只能返回当前选中的一个矩形或一笔。对象、图层、笔宽与擦除模式完全取自主站。
export function openArt(root: HTMLElement, bundle: string, original: Blob, editable: boolean, error: () => void) {
  let current: Preview
  let request = 0
  let consumed = 0
  const channel = openChannel(root, bundle, "图层与蒙版", "art", { original, editable }, publish, ({ type, value }, fail) => {
    if (!editable || !Number.isSafeInteger(value?.request) || value.request <= 0 || value.request > request) {
      fail()
      return
    }
    if (value.request !== request || consumed === request) {
      return
    }
    const { view, target } = project(current)
    if (type === "stroke" && view.action === "paint" && validPoints(value.points)) {
      const commit = current.retouch ? current.drawSelection : current.update
      commit({ mask: [...target.mask!, { ...current.brush, points: value.points }] })
    } else if (type === "rect" && view.action === "move" &&
        validRect(value, view.outline!, view.width, view.height)) {
      const { x, y, w, h } = value
      if (x !== view.outline!.x || y !== view.outline!.y || w !== view.outline!.w || h !== view.outline!.h) {
        current.update({ x, y, w, h })
      }
    } else {
      fail()
      return
    }
    // 宿主可能拒绝超限笔画。等待下一次绘制再回显已接受的草稿，不能让预览停留在未采纳的手势上。
    consumed = request
    requestAnimationFrame(() => {
      if (channel.connected() && request === consumed) {
        publish()
      }
    })
  }, () => undefined, error)
  function publish() {
    const { view, files } = project(current)
    channel.send({ type: "layers", view, files, seq: ++request })
  }
  return {
    dispose: channel.dispose,
    update(props: Preview) {
      const same = current && current.value === props.value && current.index === props.index &&
        current.retouch === props.retouch && current.brush === props.brush && current.preview === props.preview
      current = props
      if (!same && channel.connected()) {
        publish()
      }
    },
  }
}
