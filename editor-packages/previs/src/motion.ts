import { ArrayBufferTarget, Muxer } from "mp4-muxer"

export type Position = {
  x: number
  z: number
  yaw: number
  staging?: { view: number; extras: number; motion?: "TURN" | "WALK" | "WAVE"; light?: "COOL" | "WARM" }
}

// 每一帧从同一份工程和绝对时码求值。编码速度、屏幕刷新率与导出时长无关。
export async function encodeMotion(durationMs: number, render: (progress: number) => HTMLCanvasElement) {
  if (!Number.isInteger(durationMs) || durationMs < 250 || durationMs > 15000 || !globalThis.VideoEncoder) {
    throw new Error("当前镜头或浏览器无法导出动作段")
  }
  const width = 1280
  const height = 720
  const config: VideoEncoderConfig = {
    codec: "avc1.42001f", width, height, bitrate: 2_500_000, framerate: 24, latencyMode: "realtime",
  }
  if (!(await VideoEncoder.isConfigSupported(config)).supported) {
    throw new Error("当前浏览器无法编码 H.264 视频")
  }
  const target = new ArrayBufferTarget()
  const muxer = new Muxer({ target, video: { codec: "avc", width, height }, fastStart: "in-memory" })
  let failure: Error | undefined
  let output = 0
  const encoder = new VideoEncoder({
    output(chunk, metadata) {
      muxer.addVideoChunk(chunk, metadata)
      output++
    },
    error(error) {
      failure = error
    },
  })
  const frames = Math.ceil(durationMs * 24 / 1000)
  const timestamp = (i: number) => Math.round(durationMs * 1000 * i / frames)
  try {
    encoder.configure(config)
    for (let i = 0; i < frames; i++) {
      const frame = new VideoFrame(render(i / (frames - 1)), {
        timestamp: timestamp(i), duration: timestamp(i + 1) - timestamp(i),
      })
      try {
        encoder.encode(frame, { keyFrame: i % 48 === 0 })
      } finally {
        frame.close()
      }
      if (encoder.encodeQueueSize >= 6) {
        await encoder.flush()
      }
      if (failure) {
        throw failure
      }
    }
    await encoder.flush()
    if (output !== frames) {
      throw new Error("请重新导出完整的动作段")
    }
    muxer.finalize()
    return new Blob([target.buffer], { type: "video/mp4" })
  } finally {
    if (encoder.state !== "closed") {
      encoder.close()
    }
  }
}
