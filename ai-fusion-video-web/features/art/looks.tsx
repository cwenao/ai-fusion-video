"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import type { ArtAngle, ArtDraft, ArtLight, ArtLook } from "@/lib/editor/types"
import { LookPreview } from "./look-preview"
import { framing, lights, lookPlan, newLook, position, viewpoints } from "./direction"

interface Props {
  source: string
  value: ArtDraft
  edit: boolean
  change: (value: ArtDraft) => void
}

type DialProps = { label: string; value: number; min: number; max: number; edit: boolean; unit: string; set: (n: number) => void }
function Dial({ label, value, min, max, edit, unit, set }: DialProps) {
  return (
    <label className="flex min-w-0 flex-col gap-2 text-sm">
      {label} · {unit ? value + unit : (value / 10).toFixed(1)}
      <Input aria-label={label} type="range" min={min} max={max} step={1} disabled={!edit} value={value}
        onChange={event => set(event.target.valueAsNumber)} />
    </label>
  )
}

function Angle({ angle, name, edit, set, limit }: {
  angle: ArtAngle; name: string; edit: boolean; limit: number; set: (angle: ArtAngle) => void
}) {
  return (
    <div className="grid min-w-0 grid-cols-2 gap-3">
      <Dial label={name + "方位"} value={angle.azimuth} min={-180} max={179} unit="°" edit={edit}
        set={azimuth => set({ ...angle, azimuth })} />
      <Dial label={name + "仰角"} value={angle.elevation} min={-limit} max={limit} unit="°" edit={edit}
        set={elevation => set({ ...angle, elevation })} />
    </div>
  )
}

function Lamp({ name, lamp, set, edit }: {
  name: string; lamp: ArtLight; set: (lamp: ArtLight) => void; edit: boolean
}) {
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <Angle name={name} angle={lamp} limit={90} set={angle => set({ ...lamp, ...angle })} edit={edit} />
      <div className="grid min-w-0 grid-cols-2 gap-3">
        <Dial label={name + "强度"} value={lamp.brightness} min={0} max={100} unit="%" edit={edit}
          set={brightness => set({ ...lamp, brightness })} />
        <label className="flex min-w-0 flex-col gap-2 text-sm">
          {name}颜色
          <Input type="color" disabled={!edit} value={lamp.color} onChange={e => set({ ...lamp, color: e.target.value })} />
        </label>
      </div>
    </div>
  )
}

function Diagram({ look }: { look: ArtLook }) {
  const { camera, key, rim } = look
  const [x, , z] = position(camera, 34 + camera.distance / 2)
  const sources = rim ? [key, rim] : [key]
  return (
    <svg className="w-full max-w-72 text-muted-foreground" viewBox="-128 -108 256 216" role="img" aria-label="机位与灯位俯视图">
      <circle r={80} fill="none" stroke="currentColor" strokeOpacity=".3" strokeDasharray="4 5" />
      <path d="M-88 0H88M0 -84V84" stroke="currentColor" strokeOpacity=".3" />
      <g textAnchor="middle" fontSize={11} fill="currentColor">
        <text y="-92">后</text><text y="102">前</text><text x="-103" y="4">左</text><text x="103" y="4">右</text>
      </g>
      <g transform={`rotate(${-camera.azimuth})`} className="text-primary">
        <path d={`M0 ${Math.hypot(x, z)} L-${camera.lens === 24 ? 40 : 20} 0 H${camera.lens === 24 ? 40 : 20} Z`}
          fill="currentColor" opacity=".15" />
        <rect x={-8} y={Math.hypot(x, z) - 5} width={16} height={10} rx={3} fill="currentColor" />
      </g>
      {sources.map((source, i) => {
        const [sx, , sz] = position(source, i === 0 ? 70 : 46)
        return (
          <g key={i}>
            <line x1={sx} y1={sz} x2={0} y2={0} stroke="currentColor" strokeDasharray="3 3" />
            <circle cx={sx} cy={sz} r="8" fill={source.color} stroke="currentColor" />
            <text x={sx + 11} y={sz - 6} fontSize={11} className="fill-foreground">{i ? "轮" : "主"}</text>
          </g>
        )
      })}
      <path d="M-9 -5 H9 V0 Q9 9 0 12 Q-9 9 -9 0Z" className="fill-foreground" />
    </svg>
  )
}

export function Looks({ value, source, change, edit }: Props) {
  const looks = value.looks ?? []
  const [selected, select] = useState(0)
  const index = Math.min(selected, looks.length - 1)
  const look = looks[index]
  const camera = look?.camera
  function update(part: Partial<ArtLook>) {
    change({ ...value, looks: looks.map((item, i) => i === index ? { ...item, ...part } : item) })
  }
  return (
    <section className="flex min-w-0 flex-col gap-4 p-1">
      <div className="flex flex-wrap items-center gap-2">
        <h3 className="mr-auto font-medium">取景方案</h3>
        {edit && <Button variant="outline" disabled={looks.length >= 12} onClick={() => {
          select(looks.length)
          change({ ...value, looks: [...looks, look ? { ...look, crop: value.crop } : newLook(value.crop)] })
        }}>{look ? "复制到当前裁区" : "保存当前裁区"}</Button>}
      </div>
      {!look ? <p className="text-sm text-muted-foreground">暂无方案{edit && "，保存裁区后可设置视角和灯光。"}</p> : (
        <>
          <p className="text-sm text-muted-foreground">方案用于取景提示词，保留原图与图层。选择方案后可将裁区应用到当前画面。</p>
          <div className="overflow-x-auto p-1">
            <table className="w-full whitespace-nowrap text-left text-sm tabular-nums">
              <thead className="text-muted-foreground">
                <tr>{["方案", "裁区起点", "像素", "方位 / 仰角", "镜头", "主光", "轮廓光"].map(v =>
                  <th className="px-2 py-1 font-normal" key={v}>{v}</th>)}</tr>
              </thead>
              <tbody>
                {looks.map((item, i) => (
                  <tr key={i} className={i === index ? "bg-muted" : "border-t border-border/20"}>
                    <td className="p-1"><Button variant={i === index ? "secondary" : "ghost"}
                      onClick={() => select(i)} aria-pressed={i === index}>方案 {i + 1}</Button></td>
                    <td className="px-2">{item.crop.x}, {item.crop.y}</td>
                    <td className="px-2">{item.crop.w} × {item.crop.h}</td>
                    <td className="px-2">{item.camera.azimuth}° / {item.camera.elevation}°</td>
                    <td className="px-2">{framing(item.camera)} · {item.camera.lens} mm</td>
                    {[item.key, item.rim].map((light, n) => (
                      <td key={n} className="px-2">{light ? `${light.color} · ${light.brightness}%` : "—"}</td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {edit && <div className="flex flex-wrap gap-2">
            <Button variant="outline" onClick={() => change({ ...value, crop: look.crop })}>应用此裁区</Button>
            <Button variant="destructive-ghost" onClick={() => change({
              ...value, looks: looks.filter((_, i) => i !== index),
            })}>删除方案 {index + 1}</Button>
          </div>}
          <LookPreview look={look} order={index + 1} />
          <div className="grid min-w-0 gap-4 lg:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-3">
              <h4 className="font-medium">方案 {index + 1} · 机位</h4>
              <div className="grid grid-cols-2 items-center gap-2 rounded-lg border border-border/20 bg-background/70 p-2">
                <svg role="img" aria-label="方案原图裁区" className="max-h-48 w-full"
                  viewBox={`${look.crop.x} ${look.crop.y} ${look.crop.w} ${look.crop.h}`}>
                  <svg x={look.crop.x} y={look.crop.y} width={look.crop.w} height={look.crop.h} overflow="hidden">
                    <image href={source} x={-look.crop.x} y={-look.crop.y} width={value.width} height={value.height} />
                  </svg>
                </svg>
                <Diagram look={look} />
              </div>
              {edit && <div className="flex flex-wrap gap-2">
                {viewpoints.map(([name, azimuth, elevation]) => {
                  const active = camera.azimuth === azimuth && camera.elevation === elevation
                  return <Button key={name} aria-pressed={active} variant={active ? "secondary" : "ghost"}
                    onClick={() => update({ camera: { ...camera, azimuth, elevation } })}>{name}</Button>
                })}
              </div>}
              <Angle name="机位" limit={80} angle={camera} edit={edit} set={angle => update({ camera: { ...camera, ...angle } })} />
              <Dial label="镜距" value={camera.distance} min={20} max={100} edit={edit} unit=""
                set={distance => update({ camera: { ...camera, distance } })} />
              <div className="flex flex-wrap gap-2">
                {([50, 24] as const).map(lens => <Button key={lens} disabled={!edit} aria-pressed={camera.lens === lens}
                  variant={camera.lens === lens ? "secondary" : "ghost"} onClick={() => update({ camera: { ...camera, lens } })}>
                  {lens === 24 ? "广角" : "标准"} · {lens} mm
                </Button>)}
              </div>
            </div>
            <div className="flex min-w-0 flex-col gap-3">
              <h4 className="font-medium">灯光</h4>
              {edit && <div className="flex flex-wrap gap-2">
                {lights.map(({ name, key, rim }) => (
                  <Button key={name} variant="ghost" onClick={() => update({ key, rim })}>{name}</Button>
                ))}
              </div>}
              <Lamp name="主光" lamp={look.key} edit={edit} set={key => update({ key })} />
              {edit && <Button variant="outline" className="self-start" onClick={() => update({
                rim: look.rim ? undefined : lights[1].rim,
              })}>{look.rim ? "关闭轮廓光" : "添加轮廓光"}</Button>}
              {look.rim && <Lamp name="轮廓光" lamp={look.rim} edit={edit} set={rim => update({ rim })} />}
            </div>
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <h4 className="font-medium">取景提示词</h4>
            <p className="select-text whitespace-pre-wrap wrap-anywhere text-sm text-muted-foreground">{lookPlan(look).prompt}</p>
          </div>
        </>
      )}
    </section>
  )
}
