"use client"

import { useEffect, useState } from "react"
import { LayerPreview } from "./layer-preview"
import { BrushControls, maskError } from "./brush"
import { toast } from "sonner"
import { getApiErrorMessage } from "@/lib/api/api-error"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Outputs } from "./outputs"
import { Looks } from "./looks"
import { Retouch } from "./retouch"
import { LayerTools } from "./layer-tools"
import { layerImages, checkCapacity, neighbor, type Bitmap } from "@/lib/editor/art-layers"
import type { EditorApi } from "@/lib/api/production/editor"
import type { ArtDraft, Layer, LayerChange, Rect, Ref, Session } from "@/lib/editor/types"

export type ArtProps = {
  api: EditorApi
  session: Session
  value: ArtDraft
  edit: boolean
  publish: boolean
  saved: boolean
  obsolete: boolean
  updateParent: (parent: Ref) => void
  restore: (body: Blob, images: Map<string, Bitmap>) => void
  change: (draft: ArtDraft) => void
}

const fields = { x: "左边距", y: "上边距", w: "宽度", h: "高度" }
const kind = { light: "光照", fill: "色块", text: "文字", image: "图片", background: "背景" }
export default function ArtEditor(props: ArtProps) {
  const { mediaId, sha256 } = props.session.snapshot.media[0]
  return <CanvasSource key={mediaId + sha256} {...props} />
}

// 编辑坐标与归档使用相同的原始像素，不能以缩略图或同名的新版资产作为绘制底图。
function CanvasSource(props: ArtProps) {
  const { api, session } = props
  const { mediaId, sha256 } = session.snapshot.media[0]
  const [original, loaded] = useState<{ url: string; blob: Blob }>()
  const [error, fail] = useState("")
  const [attempt, retry] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    let source: string
    void api.mediaFile({ mediaId, sha256 }, controller.signal).then(bytes => {
      if (!controller.signal.aborted) {
        const blob = new Blob([bytes], { type: bytes[0] === 0x89 ? "image/png" : "image/jpeg" })
        source = URL.createObjectURL(blob)
        loaded({ url: source, blob })
      }
    }).catch(cause => {
      if (!controller.signal.aborted) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      controller.abort()
      if (source) {
        URL.revokeObjectURL(source)
      }
    }
  }, [api, mediaId, sha256, attempt])
  if (error) {
    return (
      <div className="flex flex-wrap items-center gap-2 p-1">
        <p role="alert" className="text-sm text-destructive">{error}</p>
        <Button variant="outline" onClick={() => {
          fail("")
          retry(n => n + 1)
        }}>重新读取原图</Button>
      </div>
    )
  }
  return original ? <Canvas {...props} source={original.url} original={original.blob} /> : <p role="status">正在读取原图…</p>
}

type Review = { parent: Ref; name: string }

function useParent({ edit, session, api, obsolete }: ArtProps, tick: number) {
  const [state, display] = useState<{ result?: Review; error?: string }>({})
  useEffect(() => {
    if (!edit) {
      return
    }
    let active = true
    void api.get<Review>("/documents/" + session.snapshot.documentId + "/art-parent", session)
      .then(result => {
        if (active) {
          display({ result })
        }
      }).catch(cause => {
        if (active) {
          display({ error: getApiErrorMessage(cause) })
        }
      })
    return () => {
      active = false
    }
  }, [api, edit, session, obsolete, tick])
  return state
}

function Canvas(props: ArtProps & { source: string; original: Blob }) {
  const { value, change, edit, source } = props
  const [tick, reload] = useState(0)
  const [offset, page] = useState(0)
  const refresh = () => reload(n => n + 1)
  const { result, error } = useParent(props, tick)
  const parent = props.session.snapshot.baseRefs[1]
  const outdated = result && result.parent.version !== parent.version
  const canSubmit = !!result && !outdated && !props.obsolete && props.saved
  const [mode, tool] = useState("图层与裁剪")
  const retouch = mode === "局部重绘"
  const [brush, setBrush] = useState({ size: 8, erase: false })
  const [selected, select] = useState(-1)
  const [preview, show] = useState(false)
  const { crop, layers, width, height } = value
  const index = Math.min(selected, layers.length - 1)
  const layer = layers[index]
  const region = layer ?? crop
  function apply(next: ArtDraft) {
    const error = maskError(next)
    if (error) {
      toast.error(error)
      return false
    }
    change(next)
    return true
  }
  function drawSelection(fields: LayerChange) {
    apply({ ...value, retouch: { prompt: value.retouch?.prompt ?? "", mask: fields.mask! } })
  }
  function update(fields: LayerChange) {
    if (!layer) {
      change({ ...value, crop: { ...crop, ...fields } })
      return
    }
    const next = layers.map((v, i) => i === index ? { ...v, ...fields } : v)
    apply({ ...value, layers: next })
  }
  function add(type: "light" | "fill") {
    const item: Layer = { ...crop, kind: type, opacity: 50, color: "#ffc273", visible: true }
    select(layers.length)
    change({ ...value, layers: [...layers, item] })
  }
  function insert(item: Layer, replace: boolean) {
    const next = layers.slice()
    const slot = replace ? index : next.length
    next[slot] = item
    const draft = { ...value, layers: next }
    checkCapacity(layerImages(draft))
    if (!apply(draft)) {
      return false
    }
    select(slot)
    return true
  }
  function reorder(target: number) {
    const next = layers.slice()
    next[index] = next[target]
    next[target] = layer
    change({ ...value, layers: next })
    select(target)
  }
  const higher = layer ? neighbor(layers, index, 1) : -1
  const lower = layer ? neighbor(layers, index, -1) : -1
  const max = { x: width - region.w, y: height - region.h, w: width - region.x, h: height - region.y }
  return (
    <div className="flex min-w-0 flex-col gap-4">
      {edit && (
        <div className="flex min-w-0 flex-wrap items-center gap-2 p-1 text-sm">
          {error ? (
            <>
              <p className="text-destructive" role="alert">{error}</p>
              <span>造型已变更时，请从资产页重新打开。</span>
              <Button variant="outline" onClick={refresh}>重新核对</Button>
            </>
          ) : result ? (
            <>
              <span className="wrap-anywhere">父资产 · {result.name} · 版本 {parent.version}</span>
              {outdated && (
                <>
                  <span role="status">当前版本 {result.parent.version}。更新后保留图层和选区，需重新导出。</span>
                  <Button variant="outline" disabled={!props.saved}
                    onClick={() => props.updateParent(result.parent)}>使用新版父资产</Button>
                </>
              )}
            </>
          ) : <span role="status">正在核对资产版本…</span>}
        </div>
      )}
      <div className="flex flex-wrap gap-2 p-1">
        {["图层与裁剪", "视角与灯光", "局部重绘"].map(label => (
          <Button key={label} variant={mode === label ? "secondary" : "ghost"} aria-pressed={mode === label}
            onClick={() => {
              tool(label)
              show(false)
              setBrush(current => ({ ...current, erase: false }))
            }}>{label}</Button>
        ))}
      </div>
      {mode === "视角与灯光" ? <Looks source={source} value={value} edit={edit} change={change} /> : (
        <div className="grid min-w-0 items-start gap-4 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
          <div className="flex min-w-0 flex-col gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-sm tabular-nums">{crop.w} × {crop.h} 像素</span>
              {!retouch && <Button variant="outline" className="ml-auto" aria-pressed={preview} onClick={() => show(!preview)}>
                {preview ? "查看全图" : "预览裁剪"}
              </Button>}
            </div>
            <LayerPreview bundle={props.session.descriptor.bundleSha256} source={props.original}
              value={value} index={index} edit={edit} preview={preview} retouch={retouch}
              brush={brush} update={update} drawSelection={drawSelection} />
            {retouch && <p className="text-xs text-muted-foreground">虚线内为导出裁区。分层包包含原图，绘制有效选区后附带标注图和蒙版。</p>}
          </div>
          {retouch ? <Retouch {...props} saved={canSubmit} brush={brush} set={setBrush} update={drawSelection} refresh={() => {
            page(0)
            refresh()
          }} /> : (
            <section className="flex min-w-0 flex-col gap-4 p-1">
              <h3 className="font-medium">图层</h3>
              <div className="flex flex-wrap gap-2">
                <Button aria-pressed={!layer} variant={!layer ? "secondary" : "ghost"} onClick={() => select(-1)}>裁剪</Button>
                {layers.map((item, i) => (
                  <Button key={i} variant={index === i ? "secondary" : "ghost"} aria-pressed={index === i}
                    onClick={() => select(i)}>{kind[item.kind]} {i + 1}{!item.visible && " · 已隐藏"}</Button>
                ))}
              </div>
              {edit && (
                <div className="flex flex-wrap gap-2">
                  <Button variant="outline" disabled={layers.length >= 32} onClick={() => add("light")}>添加光照</Button>
                  <Button variant="outline" disabled={layers.length >= 32} onClick={() => add("fill")}>添加色块</Button>
                </div>
              )}
              {edit && <LayerTools crop={crop} frame={{ x: 0, y: 0, w: width, h: height }} layer={layer}
                disabled={layers.length >= 32} insert={insert} update={update} />}
              {layer?.kind === "text" && <p className="whitespace-pre-wrap wrap-anywhere text-sm">
                {layer.caption.text} · {layer.caption.size} px · {layer.caption.color}
              </p>}
              {layer && edit && (
                <div className="flex flex-wrap gap-2">
                  <Button variant="ghost" disabled={higher < 0} onClick={() => reorder(higher)}>上移</Button>
                  <Button variant="ghost" disabled={lower < 0} onClick={() => reorder(lower)}>下移</Button>
                  <Button variant="ghost" disabled={layers.length >= 32} onClick={() => insert({ ...layer }, false)}>复制图层</Button>
                  <Button variant="ghost" onClick={() => update({ visible: !layer.visible })}>{layer.visible ? "隐藏" : "显示"}</Button>
                  <Button variant="destructive-ghost" onClick={() => {
                    change({ ...value, layers: layers.filter((_, i) => i !== index) })
                    select(-1)
                  }}>移除</Button>
                </div>
              )}
              {layer && edit && !preview && <BrushControls layer={layer} brush={brush} set={setBrush} update={update} />}
              <div className="grid min-w-0 grid-cols-2 gap-3">
                {(Object.keys(fields) as (keyof Rect)[]).map(field => {
                  const min = field === "x" || field === "y" ? 0 : 1
                  return (
                    <label key={field} className="flex min-w-0 flex-col gap-2 text-sm">
                      {fields[field]} · {region[field]} px
                      <Input type="range" step={1} min={min} max={max[field]} value={region[field]}
                        disabled={!edit || min === max[field]} onChange={e => update({ [field]: e.target.valueAsNumber })} />
                    </label>
                  )
                })}
                {layer && (
                  <>
                    {"color" in layer && (
                      <label className="flex min-w-0 flex-col gap-2 text-sm">颜色
                        <Input type="color" value={layer.color} disabled={!edit} onChange={e => update({ color: e.target.value })} />
                      </label>
                    )}
                    <label className="flex min-w-0 flex-col gap-2 text-sm">不透明度 · {layer.opacity}%
                      <Input type="range" min={0} max={100} disabled={!edit} value={layer.opacity}
                        onChange={e => update({ opacity: e.target.valueAsNumber })} />
                    </label>
                  </>
                )}
              </div>
            </section>
          )}
        </div>
      )}
      <Outputs props={props} canSubmit={canSubmit} tick={tick} reload={refresh} offset={offset} page={page} />
    </div>
  )
}
