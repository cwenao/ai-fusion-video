"use client"

import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { addMovement, changeMotion, directedScene, movements, originalValue, validateCamera, validateWalk } from "@/lib/editor/scene-motion"
import { cameraChannels, lighting, performerChannels, type Channel, type Panel } from "@/lib/editor/scene-channels"
import { rehearsal } from "@/lib/editor/rehearsal"
import type { Direction, Scene, World } from "@/lib/editor/truman"
import { SceneRoute } from "./scene-route"
import { ScenePicker } from "./scene-picker"

interface Props {
  world: World
  source: Scene
  scene: Scene
  camera: number
  shot: number
  direction: Direction
  editable: boolean
  change: (world: World) => void
}

function Positions({ panel, source, world, editable, apply }: Pick<Props, "source" | "world" | "editable"> & {
  panel: Panel; apply: (world: World) => void
}) {
  const { fields, route } = panel
  // 短显示不改写原件的长小数。只提交用户确实改动的字段。
  const current = fields.map(f => String(Number(f.value.toPrecision(7))))
  const [values, set] = useState(current)
  const numbers = values.map((value, i) => value === current[i] ? fields[i].value : Number(value))
  const invalid = fields.map((f, i) => values[i] === "" || numbers[i] < f.min || numbers[i] > f.max)
  const error = fields[invalid.indexOf(true)]
  const modified = fields.some((f, i) => f.value !== numbers[i])
  const changed = fields.some(f => Object.hasOwn(world.motion ?? {}, f.name))
  const [issue, fail] = useState("")
  function submit(restore: boolean) {
    try {
      const entries = fields.flatMap((f, i) => {
        if (!restore && numbers[i] === f.value) {
          return []
        }
        const remove = restore || (numbers[i] === f.defaultValue && originalValue(source, f.name) === undefined)
        return [[f.name, remove ? undefined : numbers[i]] as const]
      })
      apply(changeMotion(source, world, Object.fromEntries(entries)))
      fail("")
      if (restore) {
        set(current)
      }
    } catch (cause) {
      fail((cause as Error).message)
    }
  }
  return (
    <div className="flex min-w-0 flex-col gap-3">
      {route && <SceneRoute route={route}
        position={invalid[0] || invalid[2] ? route.points[route.index] : { x: numbers[0], z: numbers[2] }}
        move={editable ? (x, z) => {
          set([String(x), values[1], String(z)])
          fail("")
        } : undefined} />}
      <div className="grid min-w-0 grid-cols-2 gap-3">
        {fields.map(({ label, name, min, max }, i) => (
          <label className="flex min-w-0 flex-col gap-2 text-sm" key={name}>
            {label}
            <Input type="number" step="any" disabled={!editable} min={min} max={max} value={values[i]}
              aria-label={label} aria-invalid={invalid[i]} onChange={event => {
                const next = [...values]
                next[i] = event.target.value
                set(next)
                fail("")
              }}
              onKeyDown={event => {
                if (event.key === "Enter" && !event.nativeEvent.isComposing && !error && modified) {
                  submit(false)
                }
              }} />
          </label>
        ))}
      </div>
      {error ? <p role="alert" className="text-sm text-destructive">
        {error.label}{error.min === Number.MIN_VALUE ? "应大于 0 且不超过 " : "范围为 " + error.min + " 至 "}{error.max}
      </p> : issue && <p role="alert" className="text-sm text-destructive">{issue}</p>}
      {editable && (
        <div className="flex flex-wrap items-center gap-2">
          <Button disabled={!!error || !modified} onClick={() => submit(false)}>应用调整</Button>
          {changed && <Button variant="ghost" onClick={() => submit(true)}>还原本组</Button>}
        </div>
      )}
    </div>
  )
}

function Channels({ channels, source, world, editable, apply }: Pick<Props, "source" | "world" | "editable"> & {
  channels: Channel[]; apply: (world: World) => void
}) {
  const [selected, choose] = useState(0)
  const [index, pick] = useState(0)
  if (!channels.length) {
    return null
  }
  const channel = channels[selected]
  const panel = channel.panels[index]
  const options = (items: { label: string }[]) => items.map(({ label }, value) => ({ label, value }))
  return (
    <>
      {channels.length > 1 ? (
        <ScenePicker label="调整项目" items={options(channels)} value={selected} select={value => {
          choose(value)
          pick(0)
        }} />
      ) : <h4 className="text-sm font-medium">{channel.label}</h4>}
      {channel.panels.length > 1 ? (
        <ScenePicker label="调整点" items={options(channel.panels)} value={index} select={pick} />
      ) : panel.label !== channel.label && <p className="text-sm">{panel.label}</p>}
      <Positions key={JSON.stringify(panel.fields)} panel={panel} source={source} world={world} editable={editable} apply={apply} />
    </>
  )
}

function Presets({ camera, shot, scene, world, change }: Props) {
  const [issue, fail] = useState("")
  const take = scene.cameras![camera].shots![shot]
  const prefix = "/cameras/" + camera + "/shots/" + shot
  const options = movements.filter(([kind]) =>
    ["panLeft", "panRight", "zoomIn"].includes(kind) ? !take.keys?.length : !take.path)
  const created = ["path", "keys"].map(kind => prefix + "/" + kind).filter(path => world.motion?.[path])
  if (!options.length && !created.length) {
    return null
  }
  return (
    <div className="flex flex-col gap-2">
      <h4 className="text-sm font-medium">运镜预设</h4>
      <div className="flex flex-wrap gap-2">
        {options.map(([kind, label]) => (
          <Button key={kind} variant="secondary" onClick={() => {
            try {
              change(addMovement(scene, world, camera, shot, kind))
              fail("")
            } catch (cause) {
              fail((cause as Error).message)
            }
          }}>{label}</Button>
        ))}
        {created.map(name => (
          <Button key={name} variant="outline" onClick={() => {
            change(changeMotion(scene, world, { [name]: undefined }))
            fail("")
          }}>{name.endsWith("/keys") ? "移除新增关键帧" : "移除新增轨迹"}</Button>
        ))}
      </div>
      {issue && <p role="alert" className="text-sm text-destructive">{issue}</p>}
    </div>
  )
}

export function SceneMotion(props: Props & { blocking: boolean }) {
  const { scene, camera, shot, source, world, editable, direction, change, blocking } = props
  const [selected, pick] = useState(0)
  const performers = blocking ? (scene.life?.tracks ?? []).flatMap((track, i) => {
    const object = scene.objects.findIndex(item => item.id.trim() === track.objectId.trim())
    if (!direction.plans.some(plan => plan.object === object)) {
      return []
    }
    return [{ label: scene.objects[object].name, track, index: i }]
  }) : []
  const actor = performers[selected]
  const channels = actor ? performerChannels(actor.track, actor.index) :
    camera >= 0 ? cameraChannels(scene, camera, shot) : lighting(scene)
  if (!channels.length && !performers.length) {
    return null
  }
  const key = JSON.stringify([selected, channels.map(row => row.label)])
  function apply(next: World) {
    const updated = directedScene(source, next.motion)
    if (camera >= 0) {
      validateCamera(updated, camera, shot, next.motion)
    }
    if (actor) {
      validateWalk(source, updated, actor.index)
      rehearsal(updated)
    }
    change(next)
  }
  return (
    <div className="flex min-w-0 flex-col gap-3 border-t border-border/20 pt-4">
      {actor && <ScenePicker label="演绎对象" value={selected} select={pick}
        items={performers.map(({ label }, value) => ({ value, label }))} />}
      {editable && shot >= 0 && <Presets {...props} />}
      {channels.length ? <Channels key={key} channels={channels} world={world}
        source={source} editable={editable} apply={apply} /> :
        <p className="text-sm text-muted-foreground">此对象没有可调整的动作关键帧</p>}
    </div>
  )
}
