"use client"

import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { checkCapacity, layerImages } from "@/lib/editor/art-layers"
import type { Layer } from "@/lib/editor/types"
import { downloadArt } from "./art-files"
import { readOra } from "./ora-reader"
import { writeOra } from "./ora-writer"
import type { ArtProps } from "./editor"

export function OraExchange({ session, saved, value, change }: ArtProps) {
  const [background, place] = useState(false)
  const [chosen, show] = useState<Layer[]>()
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const active = useRef<AbortController | null>(null)
  const field = useRef<HTMLInputElement>(null)
  useEffect(() => () => active.current?.abort(), [])
  const count = value.layers.filter(layer => (layer.kind === "background") === background).length
  async function processFile(file?: File) {
    fail("")
    wait(true)
    const controller = new AbortController()
    active.current = controller
    const { signal } = controller
    try {
      if (file) {
        show(undefined)
        const layers = await readOra(file, value.width, value.height, background)
        signal.throwIfAborted()
        show(layers)
      } else {
        const blob = await writeOra(value, background, signal)
        signal.throwIfAborted()
        downloadArt(blob, (background ? "背景" : "前景") + "-v" + session.snapshot.revision + ".ora")
      }
    } catch (cause) {
      if (!signal.aborted) {
        fail((cause as Error).message)
      }
    } finally {
      wait(false)
    }
  }
  function append() {
    const draft = { ...value, layers: [...value.layers, ...chosen!] }
    try {
      if (draft.layers.length > 32) {
        throw new Error("最多保存 32 层，请减少图层")
      }
      checkCapacity(layerImages(draft))
      change(draft)
      show(undefined)
      field.current!.value = ""
      fail("")
    } catch (cause) {
      fail((cause as Error).message)
    }
  }
  return (
    <details>
      <summary className="cursor-pointer font-medium">交换 OpenRaster 图层</summary>
      <div className="flex min-w-0 flex-col gap-3 p-1 pt-3 text-sm">
        <div className="flex flex-wrap items-center gap-2">
          {[false, true].map(behind => (
            <Button key={String(behind)} variant={behind === background ? "secondary" : "ghost"}
              aria-pressed={behind === background} disabled={busy} onClick={() => {
                place(behind)
                show(undefined)
                fail("")
              }}>{behind ? "背景" : "前景"}</Button>
          ))}
          <Button variant="outline" disabled={!saved || !count || busy} onClick={() => processFile()}>导出 {count} 层</Button>
        </div>
        <p className="text-muted-foreground">导出含隐藏图层，文字、光照和蒙版转为像素。原图、重绘选区和裁剪设置留在工程内。</p>
        {session.privateDraft && (
          <>
            <label className="flex min-w-0 flex-col gap-2">导入同画幅图层 · {value.width} × {value.height}
              <Input type="file" key={String(background)} ref={field} accept=".ora,image/openraster" disabled={busy}
                onChange={event => {
                  const file = event.target.files?.[0]
                  show(undefined)
                  if (file) {
                    void processFile(file)
                  }
                }} />
            </label>
            {chosen && (
              <div className="flex flex-wrap items-center gap-2">
                <span>{chosen.length} 层 · 隐藏 {chosen.filter(item => !item.visible).length} 层 · 不透明度按整数百分比保留</span>
                <Button variant="outline" disabled={busy} onClick={append}>追加到{background ? "背景" : "前景"}</Button>
              </div>
            )}
          </>
        )}
        {busy && <p role="status">正在处理图层…</p>}
        {!!error && <p role="alert" className="text-destructive">{error}</p>}
      </div>
    </details>
  )
}
