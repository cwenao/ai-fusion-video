import { WebGLRenderer } from "three"
import { encodeMotion } from "./motion"
import type { Shot } from "./camera-take"

// 只渲染三维画面，备注与播放控件留在宿主。首帧保留场景画幅，动作段装入现有的 720p 附件。
export async function captureScene(
  take: Shot, aspect: number, motion: boolean, draw: (target: WebGLRenderer, time: number, running: boolean) => void,
  overlay?: (source: HTMLCanvasElement, progress: number) => HTMLCanvasElement,
) {
  const target = new WebGLRenderer({ antialias: true })
  try {
    const scale = motion ? Math.min(1280 / aspect, 720) : 1280 / Math.max(1, aspect)
    const width = Math.round(aspect * scale)
    const height = Math.round(scale)
    const canvas = target.domElement
    target.setSize(motion ? 1280 : width, motion ? 720 : height, false)
    const x = Math.floor((canvas.width - width) / 2)
    const y = Math.floor((canvas.height - height) / 2)
    target.setViewport(x, y, width, height)
    target.setScissor(x, y, width, height)
    function render(progress: number) {
      target.setScissorTest(false)
      target.setClearColor(0, 1)
      target.clear()
      target.setScissorTest(true)
      draw(target, take.start + progress * (take.end - take.start), progress > 0)
      return overlay ? overlay(canvas, progress) : canvas
    }
    if (motion) {
      return await encodeMotion(Math.round((take.end - take.start) * 1000), render)
    }
    return await new Promise<Blob>((resolve, reject) => {
      render(0).toBlob(blob => {
        if (blob) {
          resolve(blob)
        } else {
          reject(new Error("无法导出场景首帧"))
        }
      }, "image/png")
    })
  } finally {
    target.dispose()
    target.forceContextLoss()
  }
}
