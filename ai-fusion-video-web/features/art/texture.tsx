"use client"

import { useEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { TexturePreview } from "./texture-preview"
import type { ArtProps } from "./editor"

export type Texture =
  | { mode: "heightNormal"; strengthTenths: number; convention: "openGl" | "directX" }
  | { mode: "seamlessTile"; band: number }
  | { mode: "removeMatte"; matte: "white" | "black" }

const presets: { title: string; settings: Texture }[] = [
  { title: "高度转法线", settings: { mode: "heightNormal", strengthTenths: 20, convention: "openGl" } },
  { title: "平铺接缝", settings: { mode: "seamlessTile", band: 12 } },
  { title: "清除杂边", settings: { mode: "removeMatte", matte: "white" } },
]

export function textureName(settings: Texture) {
  switch (settings.mode) {
    case "heightNormal":
      return `法线 · ${settings.convention === "openGl" ? "OpenGL" : "DirectX"} · 强度 ${settings.strengthTenths / 10}`
    case "seamlessTile":
      return `平铺 · 过渡 ${settings.band}%`
    case "removeMatte":
      return settings.matte === "white" ? "清除白边" : "清除黑边"
  }
}

export function TextureTools({ props, canSubmit, refresh }: {
  props: ArtProps & { original: Blob }; canSubmit: boolean; refresh: () => void
}) {
  const [settings, set] = useState(presets[0].settings)
  const [busy, wait] = useState(false)
  const [error, fail] = useState("")
  const pending = useRef(new Map<string, string>())
  const { session, api, value } = props
  const { documentId, revision, contentDigest } = session.snapshot
  function change(next: Texture) {
    fail("")
    set(next)
  }
  async function submit() {
    const input = { source: { revision, digest: contentDigest }, settings }
    const signature = JSON.stringify(input)
    const key = pending.current.get(signature) ?? crypto.randomUUID()
    pending.current.set(signature, key)
    wait(true)
    fail("")
    try {
      await api.post("/documents/" + documentId + "/art-textures", input, session, key)
      pending.current.delete(signature)
      refresh()
    } catch (cause) {
      fail(getApiErrorMessage(cause))
    } finally {
      wait(false)
    }
  }
  return (
    <details>
      <summary className="cursor-pointer font-medium">制作贴图</summary>
      <div className="flex min-w-0 flex-col gap-3 p-1 pt-3 text-sm">
        <p className="text-muted-foreground">使用已保存的裁区和可见图层，另存为 {value.crop.w} × {value.crop.h} 像素的 PNG。</p>
        <div className="flex flex-wrap gap-2">
          {presets.map(({ title, settings: option }) => (
            <Button key={option.mode} disabled={busy} aria-pressed={settings.mode === option.mode}
              variant={settings.mode === option.mode ? "secondary" : "ghost"}
              onClick={() => change(option)}>{title}</Button>
          ))}
        </div>
        {settings.mode === "heightNormal" ? (
          <>
            <label className="flex min-w-0 flex-col gap-2">
              凹凸强度 · {(settings.strengthTenths / 10).toFixed(1)}
              <Input type="range" disabled={busy} min={1} max={100} step={1} value={settings.strengthTenths}
                aria-valuetext={(settings.strengthTenths / 10).toFixed(1)}
                onChange={e => change({ ...settings, strengthTenths: e.target.valueAsNumber })} />
            </label>
            <div className="flex flex-wrap gap-2">
              {(["openGl", "directX"] as const).map(convention => (
                <Button key={convention} disabled={busy} aria-pressed={settings.convention === convention}
                  variant={settings.convention === convention ? "secondary" : "ghost"}
                  onClick={() => change({ ...settings, convention })}>
                  {convention === "openGl" ? "OpenGL（Y+）" : "DirectX（Y−）"}
                </Button>
              ))}
            </div>
          </>
        ) : settings.mode === "seamlessTile" ? (
          <label className="flex min-w-0 flex-col gap-2">
            边缘过渡宽度 · {settings.band}%
            <Input type="range" min={1} max={50} disabled={busy} value={settings.band}
              onChange={e => change({ ...settings, band: e.target.valueAsNumber })} />
          </label>
        ) : (
          <>
            <p>请选择保留半透明边缘的抠图。</p>
            <div className="flex flex-wrap gap-2">
              {(["white", "black"] as const).map(matte => (
                <Button key={matte} disabled={busy} aria-pressed={settings.matte === matte}
                  variant={settings.matte === matte ? "secondary" : "ghost"}
                  onClick={() => change({ ...settings, matte })}>{matte === "white" ? "白边" : "黑边"}</Button>
              ))}
            </div>
          </>
        )}
        <TexturePreview draft={value} original={props.original} settings={settings} />
        <div>
          <Button variant="outline" disabled={busy || !canSubmit} onClick={submit}>
            {busy ? "正在提交…" : "导出贴图"}
          </Button>
        </div>
        {error && <p role="alert" className="text-destructive">{error}</p>}
      </div>
    </details>
  )
}

// 用实际导出的 PNG 检查接缝，避免在浏览器中重复近似后端的合层和蒙版运算。
export function TextureView({ props, settings, output }: {
  props: ArtProps; settings: Texture; output: { mediaId: string; sha256: string }
}) {
  const { api } = props
  const { mediaId, sha256 } = output
  const [url, show] = useState("")
  const [error, fail] = useState("")
  const [repeat, tile] = useState(settings.mode === "seamlessTile")
  useEffect(() => {
    let local: string
    const controller = new AbortController()
    void api.mediaFile({ mediaId, sha256 }, controller.signal).then(bytes => {
      if (!controller.signal.aborted) {
        local = URL.createObjectURL(new Blob([bytes], { type: "image/png" }))
        show(local)
      }
    }).catch(cause => {
      if (!controller.signal.aborted) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      controller.abort()
      if (local) {
        URL.revokeObjectURL(local)
      }
    }
  }, [api, mediaId, sha256])
  if (error) {
    return <p role="alert" className="text-destructive">{error}</p>
  }
  if (!url) {
    return <p role="status">正在读取贴图…</p>
  }
  return (
    <div className="flex min-w-0 flex-col items-start gap-2">
      <Button variant="ghost" aria-pressed={repeat} onClick={() => tile(!repeat)}>四格平铺</Button>
      <div className="flex w-full justify-center rounded-lg border border-border/20 bg-background/70 p-2">
        <div className={repeat ? "grid min-w-0 grid-cols-2" : "min-w-0"}>
          {Array.from({ length: repeat ? 4 : 1 }, (_, i) => (
            // eslint-disable-next-line @next/next/no-img-element
            <img key={i} alt={i === 0 ? "贴图预览" : ""} src={url} className={repeat ? "max-h-64" : "max-h-128"} />
          ))}
        </div>
      </div>
    </div>
  )
}
