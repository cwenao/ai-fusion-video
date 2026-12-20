import type { Texture } from "./texture"

// 与 ArtTexture 的 RGBA 公式一致。保留整份输入，使条带边界可读取邻行以及相反方向的边缘像素。
function luma(pixels: Uint8ClampedArray, i: number) {
  return (pixels[i] * 0.2126 + pixels[i + 1] * 0.7152 + pixels[i + 2] * 0.0722) / 255
}

function weight(index: number, size: number, band: number) {
  const t = Math.max(0, 1 - Math.min(index, size - 1 - index) / Math.max(1, size * band / 100))
  return t * t * (3 - 2 * t) / 2
}

export function textureRows(image: ImageData, out: Uint8ClampedArray, settings: Texture, start: number, end: number) {
  const { data, width: w, height: h } = image
  let soft = false
  for (let y = start; y < end; y++) {
    const v = settings.mode === "seamlessTile" ? weight(y, h, settings.band) : 0
    for (let x = 0; x < w; x++) {
      const i = 4 * (y * w + x)
      const alpha = data[i + 3]
      out[i + 3] = alpha
      if (settings.mode === "heightNormal") {
        const strength = settings.strengthTenths / 10
        const nx = (luma(data, x ? i - 4 : i) - luma(data, x + 1 < w ? i + 4 : i)) * strength
        const ny = (luma(data, y + 1 < h ? i + 4 * w : i) - luma(data, y ? i - 4 * w : i)) *
          strength * (settings.convention === "openGl" ? 1 : -1)
        const length = Math.sqrt(1 + nx * nx + ny * ny)
        out[i] = 127.5 * (1 + nx / length)
        out[i + 1] = 127.5 * (1 + ny / length)
        out[i + 2] = 127.5 * (1 + 1 / length)
      } else if (settings.mode === "removeMatte") {
        if (alpha) {
          soft ||= alpha < 255
          const matte = settings.matte === "white" ? 255 : 0
          const opacity = alpha / 255
          for (let c = 0; c < 3; c++) {
            out[i + c] = (data[i + c] - (1 - opacity) * matte) / opacity
          }
        }
      } else {
        const u = weight(x, w, settings.band)
        const right = i + 4 * (w - 1 - 2 * x)
        const bottom = i + 4 * (h - 1 - 2 * y) * w
        const opposite = bottom + right - i
        const a = alpha * (1 - u) * (1 - v)
        const b = data[right + 3] * u * (1 - v)
        const c = data[bottom + 3] * (1 - u) * v
        const d = data[opposite + 3] * u * v
        const total = a + b + c + d
        out[i + 3] = total
        if (total) {
          for (let k = 0; k < 3; k++) {
            out[i + k] = (data[i + k] * a + data[right + k] * b + data[bottom + k] * c +
              data[opposite + k] * d) / total
          }
        }
      }
    }
  }
  return soft
}
