import { textureRows } from "./texture-pixels"
import type { Texture } from "./texture"

self.onmessage = ({ data }: MessageEvent<{ image: ImageData; settings: Texture }>) => {
  const { image, settings } = data
  const out = new ImageData(image.width, image.height)
  let soft = false
  for (let y = 0; y < image.height; y += 128) {
    const end = Math.min(image.height, y + 128)
    soft = textureRows(image, out.data, settings, y, end) || soft
    self.postMessage({ percent: Math.floor(100 * end / image.height) })
  }
  if (!soft && settings.mode === "removeMatte") {
    self.postMessage({ error: "未找到半透明边缘，请核对裁区与图层" })
    return
  }
  self.postMessage({ image: out }, { transfer: [out.data.buffer] })
}
