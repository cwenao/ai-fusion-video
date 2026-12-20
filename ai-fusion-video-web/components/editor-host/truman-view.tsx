"use client"

import { useEffect, useEffectEvent, useMemo, useRef, useState } from "react"
import { cameraProgram, currentCue, type Timeline } from "@/lib/editor/program"
import { ShotPlayer } from "./truman-player"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { SceneSpace } from "./scene-space"
import { SceneGround } from "./scene-ground"
import { SceneAxis } from "./scene-axis"
import { ScenePicker } from "./scene-picker"
import { SceneMotion } from "./scene-motion"
import { directedScene } from "@/lib/editor/scene-motion"
import { rehearsal } from "@/lib/editor/rehearsal"
import { getApiErrorMessage } from "@/lib/api/api-error"
import type { EditorApi } from "@/lib/api/production/editor"
import { attachFrame } from "@/lib/editor/frame"
import { SceneBinding } from "./scene-binding"
import { FrameExports } from "./frame-exports"
import type { Session, Shot } from "@/lib/editor/types"
import { adjust, direction, type Direction, type Edit, type Projection, type SceneLink, type World } from "@/lib/editor/truman"

interface Props {
  session: Session
  shots: Shot[]
  api: EditorApi
  world: World
  initialLink?: SceneLink
  bundle: string
  editable: boolean
  saved: boolean
  change: (value: World) => void
}
type Loaded = Awaited<ReturnType<EditorApi["worldScene"]>>

const PROGRAM = -2
const BLOCKING = -3

function WorldStage({ frame, onPlay, view, motion, camera, edits, bundle, failed, shot, timeline, editable, place, output }: {
  frame: React.RefObject<ReturnType<typeof attachFrame> | null>
  onPlay: (running: boolean) => void
  output?: Pick<Props, "api" | "session" | "saved"> & { link: SceneLink; durationMs: number; action: string }
  editable: boolean; place: (index: number, x: number, z: number) => void
  shot: number; timeline?: Timeline
  view: Projection; motion: Direction; camera: number; edits: Edit[]; bundle: string; failed: () => void
}) {
  const root = useRef<HTMLDivElement>(null)
  const clock = useRef(timeline?.start)
  const [capturing, setCapturing] = useState(false)
  const [missed, contacts] = useState<number[]>([])
  const [missing, parts] = useState<number[]>([])
  function controls(time?: number, running = false) {
    if (!timeline || time === undefined) {
      return { camera, shot, edits, direction: motion }
    }
    const cue = currentCue(timeline, time)
    return {
      camera: cue.camera, shot: cue.shot, edits, direction: motion,
      playback: { time, running, blackout: camera === PROGRAM && cue.camera < 0 },
    }
  }
  const move = useEffectEvent(place)
  const initial = useEffectEvent(() => ({
    missed: (lost: number[], absent: number[]) => {
      contacts(lost)
      parts(absent)
    },
    place: (index: number, x: number, z: number) => move(index, x, z),
    view, controls: controls(clock.current),
  }))
  const report = useEffectEvent(failed)
  useEffect(() => {
    try {
      const mounted = attachFrame(root.current!, bundle, "scene", { x: 0, z: 0, yaw: 0 }, editable,
        () => report(), () => report(), initial())
      frame.current = mounted
      return () => {
        frame.current = null
        mounted.dispose()
      }
    } catch {
      report()
    }
  }, [bundle, view, editable, frame])
  function seek(value: number, running: boolean) {
    if (camera === PROGRAM) {
      onPlay(running)
    }
    clock.current = value
    frame.current?.updateScene(controls(value, running))
  }
  const refresh = useEffectEvent(() => frame.current?.updateScene(controls(clock.current)))
  useEffect(() => {
    clock.current = timeline?.start
  }, [camera, shot, timeline?.start, timeline?.end])
  useEffect(() => {
    refresh()
  }, [camera, edits, shot, timeline, motion])
  const [w, h] = view.format.split(":").map(Number)
  return (
    <>
      <div className="flex min-w-0 items-start justify-center">
        <div ref={root} style={{ aspectRatio: w / h, maxWidth: w < h ? "min(18rem, 26vh)" : undefined }}
          className="w-full overflow-hidden rounded-xl bg-muted" />
      </div>
      {timeline && <ShotPlayer key={[camera, shot, timeline.end].join("/")} timeline={timeline} seek={seek} capturing={capturing} />}
      {timeline && missing.length > 0 && <p role="alert" className="text-sm text-destructive">
        物体 {missing.map(i => i + 1).join("、")} 的飞散部件与模型不匹配，请核对原场景。
      </p>}
      {timeline && missed.length > 0 && <p role="alert" className="text-sm text-destructive">
        道具 {missed.map(i => i + 1).join("、")} 未能拾取，请将手移到道具 0.35 场景单位内再导出。
      </p>}
      {output && (
        <>
          <FrameExports key={output.link.shotId} api={output.api} session={output.session} shotId={output.link.shotId}
            saved={output.saved && !capturing} action={output.action} motion scene durationMs={output.durationMs}
            capture={async purpose => {
              setCapturing(true)
              try {
                return await frame.current!.capture(purpose, output.link, output.durationMs, output.action)
              } finally {
                setCapturing(false)
              }
            }} />
          {editable && <p className="text-xs text-muted-foreground">
            {output.saved ? "场景视频无声，按 16:9 输出，其他画幅保留黑边。" : "保存后可导出场景附件。"}
          </p>}
        </>
      )}
    </>
  )
}

function Coordinate({ label, initial, value, set, lens }: {
  label: string; initial: number; value: number; set?: (n: number) => void; lens: boolean
}) {
  const [raw, input] = useState(String(value))
  const min = lens ? 12 : -10000
  const max = lens ? 200 : 10000
  const valid = raw !== "" && Number(raw) >= min && Number(raw) <= max
  if (!set) {
    return <p className="text-sm">{label} · {value}</p>
  }
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <label className="flex min-w-0 flex-col gap-2 text-sm">
        {label}
        <span className="flex items-center gap-2">
          <Input type="number" step="any" min={min} max={max} aria-invalid={!valid} value={raw}
            aria-label={label} onChange={event => input(event.target.value)}
            onKeyDown={event => {
              if (event.key === "Enter" && !event.nativeEvent.isComposing && valid && Number(raw) !== value) {
                set(Number(raw))
              }
            }} />
        </span>
      </label>
      <div className="flex flex-wrap items-center gap-2 text-sm">
        <Button variant="outline" aria-label={"应用" + label} disabled={!valid || Number(raw) === value}
          onClick={() => set(Number(raw))}>应用</Button>
        <Button variant="ghost" aria-label={"还原" + label} disabled={value === initial && raw === String(initial)}
          onClick={() => {
            input(String(initial))
            if (value !== initial) {
              set(initial)
            }
          }}>还原</Button>
        {!valid ? <span className="text-destructive" role="alert">范围 {min} 到 {max}</span> :
          <span className="text-muted-foreground">原值 {initial}</span>}
      </div>
    </div>
  )
}

export function TrumanView({ session, api, world, initialLink, bundle, editable, saved, change, shots: storyboard }: Props) {
  const frame = useRef<ReturnType<typeof attachFrame> | null>(null)
  const [playing, play] = useState(false)
  const [original, show] = useState<Loaded>()
  const [issue, fail] = useState("")
  const [attempt, retry] = useState(0)
  const [selected, pick] = useState(0)
  const [camera, switchCamera] = useState(initialLink ? initialLink.camera : -1)
  const [shot, switchShot] = useState(initialLink ? initialLink.shot : -1)
  const [error, report] = useState("")
  const [busy, wait] = useState(false)
  const download = useRef<AbortController | null>(null)
  // 同一分支的原件不能替换。调整位置时只更新视口，不再次下载模型。
  const read = useEffectEvent((signal: AbortSignal) => api.worldScene(session, world, signal))
  useEffect(() => {
    const controller = new AbortController()
    void read(controller.signal).then(result => {
      if (!controller.signal.aborted) {
        show(result)
      }
    }).catch(cause => {
      if (!controller.signal.aborted) {
        fail(getApiErrorMessage(cause))
      }
    })
    return () => {
      controller.abort()
      download.current?.abort()
    }
  }, [attempt])

  async function save(original: boolean) {
    wait(true)
    report("")
    const controller = new AbortController()
    download.current = controller
    try {
      const file = await api.exportWorld(session, original, controller.signal)
      if (controller.signal.aborted) {
        return
      }
      const link = document.createElement("a")
      const url = URL.createObjectURL(file)
      link.href = url
      link.download = original ? "Toonflow-原件.zip" : `Toonflow-第${session.snapshot.revision}版.zip`
      link.click()
      setTimeout(() => URL.revokeObjectURL(url), 1000)
    } catch (cause) {
      if (!controller.signal.aborted) {
        report(getApiErrorMessage(cause))
      }
    } finally {
      wait(false)
    }
  }
  const loaded = useMemo(() => {
    if (!original) {
      return
    }
    const scene = directedScene(original.scene, world.motion)
    const data = rehearsal(scene, original.durations)
    return {
      source: original.scene, scene, view: original.view, motion: direction(scene, data),
      program: cameraProgram(scene, data), duration: data.duration, omitted: data.omitted,
    }
  }, [original, world.motion])
  const timeline = useMemo<Timeline | undefined>(() => {
    if (!loaded) {
      return
    }
    if (camera === PROGRAM) {
      return loaded.program
    }
    if (camera === BLOCKING) {
      return { start: 0, end: loaded.duration,
        cues: [{ start: 0, end: loaded.duration, camera: -1, shot: -1, label: "走位预览" }] }
    }
    const selectedCamera = loaded.scene.cameras?.[camera]
    const take = selectedCamera?.shots?.[shot]
    if (take) {
      const { start, end, note } = take
      return { start, end, cues: [{ camera, shot, start, end, label: selectedCamera.name, note }] }
    }
  }, [loaded, camera, shot])

  function field(axis: Edit["axis"], label: string, index: number, initial: number) {
    const value = world.edits.find(edit => edit.index === index && edit.axis === axis)?.value ?? initial
    return <Coordinate key={[index, axis, value].join("/")} label={label} initial={initial} value={value}
      lens={axis === "focalLength"} set={editable && !timeline ? next => change({
        ...world, edits: adjust(world.edits, { axis, index, value: next }, initial),
      }) : undefined} />
  }

  const item = loaded?.scene.objects[selected]
  const cameras = loaded?.scene.cameras ?? []
  const shots = cameras[camera]?.shots ?? []
  const link = world.links?.find(item => item.camera === camera && item.shot === shot)
  const durationMs = shot >= 0 && loaded ? Math.round((shots[shot].end - shots[shot].start) * 1000) : 0
  return (
    <section className="flex min-w-0 flex-col gap-4">
      <div className="flex flex-wrap items-center gap-2">
        <h3 className="mr-auto font-medium">Toonflow · 已调整 {world.edits.length + Object.keys(world.motion ?? {}).length} 项</h3>
        <Button variant="ghost" disabled={busy} onClick={() => save(true)}>下载原件</Button>
        <Button variant="outline" disabled={!saved || busy} onClick={() => save(false)}>导出场景</Button>
      </div>
      {error && <p className="text-sm text-destructive" role="alert">{error}</p>}
      {issue ? (
        <div className="flex flex-wrap items-center gap-2">
          <p role="alert">{issue}</p>
          <Button variant="outline" onClick={() => {
            play(false)
            show(undefined)
            fail("")
            retry(n => n + 1)
          }}>重载场景</Button>
        </div>
      ) : loaded ? (
        <div className="grid min-w-0 items-start gap-4 lg:grid-cols-[2fr_1fr]">
          <div className="flex min-w-0 flex-col gap-3 lg:sticky lg:top-1">
            <WorldStage view={loaded.view} motion={loaded.motion} camera={camera} edits={world.edits} bundle={bundle}
              shot={shot} timeline={timeline} editable={editable}
              frame={frame} onPlay={play}
              output={link ? {
                api, session, saved, link, durationMs, action: storyboard.find(row => row.shot.id === link.shotId)!.action,
              } : undefined}
              place={(index, x, z) => {
                const origin = loaded.scene.objects[index].position
                const moved = adjust(world.edits, { index, axis: "x", value: x }, origin.x)
                pick(index)
                change({ ...world, edits: adjust(moved, { index, axis: "z", value: z }, origin.z) })
              }}
              failed={() => fail("场景显示失败，请检查模型和浏览器三维加速")} />
            <p className="text-sm text-muted-foreground">
              {loaded.view.format} · {loaded.scene.objects.length} 个物体 · {cameras.length} 台机位 · {world.models.length} 份模型{world.library && " · 人物动作库已载入"}
            </p>
            <p className="text-xs text-muted-foreground">
              {editable && !timeline && "拖动画面中的物体可调整位置。"}
              {timeline && loaded.motion.plans.length > 0 && "暂停后可检查穿插与落地。"}
              {camera === BLOCKING && editable && "选择演绎对象可调整走位和姿态。"}
            </p>
            {loaded.omitted.length > 0 && (
              <p className="text-xs text-muted-foreground">{loaded.omitted.join("、")}仅随原件保留。</p>
            )}
          </div>
          <div className="flex min-w-0 flex-col gap-4 p-1">
            <ScenePicker label="查看机位" value={camera} select={next => {
              play(false)
              switchCamera(next)
              switchShot(-1)
            }} items={[
              { value: -1, label: "原场景视角" },
              ...(loaded.program ? [{ value: PROGRAM, label: "整场连播" }] : []),
              ...(loaded.duration > 0 ? [{ value: BLOCKING, label: "走位预览" }] : []),
              ...cameras.map((row, value) => ({ value, label: row.name })),
            ]} />
            {camera === PROGRAM && timeline && (
              <SceneAxis scene={loaded.scene} source={loaded.source} world={world} change={change}
                cues={timeline.cues} playing={playing} editable={editable}
                sample={(a, b, cues) => frame.current!.sampleAxis(a, b, cues)}
                open={cue => {
                  switchCamera(cue.camera)
                  switchShot(cue.shot)
                }} />
            )}
            {shots.length > 0 && (
              <ScenePicker label="预览镜头段" value={shot} select={switchShot} items={[
                { value: -1, label: "机位默认画面" },
                ...shots.map((row, value) => ({
                  value, label: `片段 ${value + 1} · ${row.start.toFixed(2)}–${row.end.toFixed(2)} 秒`,
                })),
              ]} />
            )}
            {shot >= 0 && <SceneBinding key={camera + "/" + shot} camera={camera} shot={shot}
              world={world} change={change} editable={editable} duration={durationMs} storyboard={storyboard} />}
            {camera >= 0 && shot < 0 && field("focalLength", "机位焦距（mm）", camera, cameras[camera].frame.focalLength)}
            {camera !== PROGRAM && (
              <SceneMotion key={"motion/" + camera + "/" + shot} source={loaded.source} scene={loaded.scene} direction={loaded.motion}
                world={world} camera={camera} shot={shot} blocking={camera === BLOCKING} editable={editable} change={change} />
            )}
            {item && !timeline && (
              <>
                <ScenePicker label="场景物体" value={selected} select={pick}
                  items={loaded.scene.objects.map((obj, value) => ({ value, label: obj.name }))} />
                {field("x", "横向位置 X", selected, item.position.x)}
                {field("y", "高度 Y", selected, item.position.y)}
                {field("z", "纵深位置 Z", selected, item.position.z)}
                <SceneGround key={selected} world={world} source={loaded.source} scene={loaded.scene}
                  direction={loaded.motion} selected={selected} change={editable ? change : undefined}
                  ground={(index, floor, route) => frame.current!.ground(index, floor, route)} />
              </>
            )}
            {item && <>
              {!item.visible && <p className="text-sm text-muted-foreground">该物体在原场景中已隐藏</p>}
              <SceneSpace key={camera + "/" + shot} world={world} scene={loaded.scene} timeline={timeline}
                selected={selected} pick={pick} inspect={(index, end) => frame.current!.inspect(index, end)} />
            </>}
          </div>
        </div>
      ) : <p role="status">正在核对场景和模型…</p>}
    </section>
  )
}
