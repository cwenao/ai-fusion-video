"use client"

import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import type { ArtLook } from "@/lib/editor/types"
import { lookPixels } from "./look-render"

function LightStudy({ look, title }: { look: ArtLook; title: string }) {
  const ref = useRef<HTMLCanvasElement>(null)
  const [error, report] = useState(false)
  useEffect(() => {
    const handle = requestAnimationFrame(() => {
      const canvas = ref.current!
      const context = canvas.getContext("2d")
      if (!context) {
        report(true)
        return
      }
      const { width, height, pixels } = lookPixels(look, 320)
      canvas.width = width
      canvas.height = height
      context.putImageData(new ImageData(pixels, width, height), 0, 0)
    })
    return () => cancelAnimationFrame(handle)
  }, [look])
  return (
    <figure className="flex min-w-0 flex-col items-center gap-2">
      <canvas ref={ref} role="img" aria-label={title + "的白模受光效果"} hidden={error}
        className="max-h-52 max-w-full rounded-lg" />
      {error && <span role="alert">无法绘制白模，请检查浏览器的图形支持。</span>}
      <figcaption className="text-center text-xs text-muted-foreground">
        {title} · {look.camera.lens} mm · {look.camera.azimuth}° / {look.camera.elevation}°
      </figcaption>
    </figure>
  )
}

export function LookPreview({ look, order }: { look: ArtLook; order: number }) {
  const [pinned, pin] = useState<ArtLook>()
  return (
    <section className="flex min-w-0 flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2">
        <h4 className="mr-auto font-medium">白模取景与受光</h4>
        <Button variant="outline" onClick={() => pin(pinned ? undefined : look)}>
          {pinned ? "结束对照" : "固定当前画面"}
        </Button>
      </div>
      <div className="flex min-w-0 flex-wrap items-end justify-center gap-4">
        {pinned && <LightStudy title="固定画面" look={pinned} />}
        <LightStudy title={"方案 " + order} look={look} />
      </div>
    </section>
  )
}
