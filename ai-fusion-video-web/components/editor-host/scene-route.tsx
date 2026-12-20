"use client"

import { useState, type PointerEvent } from "react"
import type { Route } from "@/lib/editor/scene-channels"

// 俯视平面的显示比例只用已提交的锚点计算，拖动期间保持世界坐标不变。
export function SceneRoute({ route, position, move }: {
  route: Route
  position: { x: number; z: number }
  move?: (x: number, z: number) => void
}) {
  const { points, index } = route
  const [dragging, drag] = useState(false)
  const xs = points.map(p => p.x)
  const zs = points.map(p => p.z)
  const mx = (Math.min(...xs) + Math.max(...xs)) / 2
  const mz = (Math.min(...zs) + Math.max(...zs)) / 2
  const unit = Math.max(2, Math.max(...xs) - Math.min(...xs), 1.6 * (Math.max(...zs) - Math.min(...zs))) / 180
  const locations = points.map((point, i) => {
    const p = i === index ? position : point
    return { x: 120 + (p.x - mx) / unit, y: 80 + (p.z - mz) / unit }
  })
  function locate(event: PointerEvent<SVGSVGElement>) {
    const svg = event.currentTarget
    const frame = svg.getScreenCTM()
    if (!move || !frame || !svg.hasPointerCapture(event.pointerId)) {
      return
    }
    const p = new DOMPoint(event.clientX, event.clientY).matrixTransform(frame.inverse())
    const clamp = (n: number) => Math.min(10000, Math.max(-10000, Math.round(n * 1000) / 1000))
    move(clamp(mx + (Math.min(232, Math.max(8, p.x)) - 120) * unit),
      clamp(mz + (Math.min(152, Math.max(8, p.y)) - 80) * unit))
  }
  return (
    <figure className="flex flex-col gap-2">
      <svg viewBox="0 0 240 160" aria-label="轨迹俯视图" role="img"
        className="w-full rounded-lg border border-border/20 bg-background/70 text-muted-foreground"
        style={move && dragging ? { cursor: "grabbing" } : undefined}
        onPointerMove={locate} onLostPointerCapture={() => drag(false)}
        onPointerUp={event => {
          if (event.currentTarget.hasPointerCapture(event.pointerId)) {
            event.currentTarget.releasePointerCapture(event.pointerId)
          }
        }}>
        {Array.from({ length: 11 }, (_, i) =>
          <path key={i} d={`M${20 * (i + 1)},0v160 M0,${20 * (i + 1)}h240`} stroke="currentColor" opacity=".12" />)}
        <path d="M12 26V10H28 M24 7l4 3 -4 3 M9 22l3 4 3 -4" fill="none" stroke="currentColor" />
        <text x="32" y="13" fontSize="9" fill="currentColor">X</text>
        <text x="9" y="38" fontSize="9" fill="currentColor">Z</text>
        <polyline points={locations.map(p => p.x + "," + p.y).join(" ")} fill="none" stroke="currentColor"
          strokeDasharray="4 3" strokeWidth="1.5" />
        {locations.map((p, i) => <circle key={i} cx={p.x} cy={p.y} r={4} fill="currentColor" />)}
        <g className="text-primary" transform={`translate(${locations[index].x} ${locations[index].y})`}>
          <circle r={7} fill="currentColor" className="stroke-background" strokeWidth={2} />
          <circle r={13} fill="currentColor" opacity=".15" className={move ? "touch-none cursor-grab" : undefined}
            onPointerDown={event => {
              if (move && event.isPrimary && event.button === 0) {
                event.currentTarget.ownerSVGElement!.setPointerCapture(event.pointerId)
                drag(true)
              }
            }} />
        </g>
      </svg>
      <figcaption className="text-xs text-muted-foreground">
        俯视 · 锚点 {index + 1}/{points.length}{move && " · 拖动选中点调整 X、Z"}
      </figcaption>
    </figure>
  )
}
