"use client"

import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import type { ArtDraft } from "@/lib/editor/types"
import type { Texture } from "./texture"
import { textureInput } from "./ora-writer"

type Props = { draft: ArtDraft; original: Blob; settings: Texture }
type Result = { image: ImageData } | { error: string } | { percent: number }

function Surface({ draft, settings, original }: Props) {
  const canvas = useRef<HTMLCanvasElement>(null)
  const [percent, progress] = useState(0)
  const [ready, done] = useState(false)
  const [error, fail] = useState("")
  useEffect(() => {
    const controller = new AbortController()
    let worker: Worker | undefined
    async function run() {
      const image = await textureInput(draft, original, controller.signal)
      controller.signal.throwIfAborted()
      worker = new Worker(new URL("./texture.worker.ts", import.meta.url), { type: "module" })
      worker.onmessage = ({ data }: MessageEvent<Result>) => {
        if (controller.signal.aborted) {
          return
        }
        if ("percent" in data) {
          progress(data.percent)
          return
        }
        worker?.terminate()
        if ("error" in data) {
          fail(data.error)
          return
        }
        const context = canvas.current!.getContext("2d")
        if (!context) {
          fail("无法显示贴图，请缩小裁区后重试")
          return
        }
        context.putImageData(data.image, 0, 0)
        done(true)
      }
      worker.onerror = () => {
        worker?.terminate()
        if (!controller.signal.aborted) {
          fail("贴图预览失败，请核对浏览器和图片尺寸")
        }
      }
      worker.postMessage({ image, settings }, [image.data.buffer])
    }
    void run().catch(() => {
      if (!controller.signal.aborted) {
        fail("图层读取失败，请核对原图、裁区和图层")
      }
    })
    return () => {
      controller.abort()
      worker?.terminate()
    }
  }, [draft, original, settings])
  return (
    <div className="flex min-w-0 flex-col items-start gap-2">
      {error ? <p role="alert" className="text-destructive">{error}</p> :
        !ready && <p role="status">正在处理贴图 · {percent}%</p>}
      <canvas ref={canvas} width={draft.crop.w} height={draft.crop.h} aria-label="当前图层贴图预览"
        hidden={!ready} className="max-h-96 max-w-full rounded-lg object-contain" />
      {ready && <p className="text-muted-foreground">当前草稿预览 · 导出使用已保存版本</p>}
    </div>
  )
}

export function TexturePreview(props: Props) {
  const [selected, choose] = useState<Props>()
  const open = !!selected && selected.draft === props.draft && selected.settings === props.settings
  return (
    <div className="flex min-w-0 flex-col items-start gap-2">
      <Button variant="outline" aria-expanded={open} onClick={() => choose(open ? undefined : props)}>
        {open ? "停止预览" : "预览当前贴图"}
      </Button>
      {open && <Surface {...props} />}
    </div>
  )
}
