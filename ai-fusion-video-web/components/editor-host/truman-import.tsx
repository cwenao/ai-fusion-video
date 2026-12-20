"use client"

import { useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { requiredModels } from "@/lib/editor/truman"

const limit = 8 * 1024 * 1024
export function TrumanImport({ busy, submit }: {
  busy: boolean
  submit: (scene: File, models: Map<string, File>, poses?: File) => Promise<void>
}) {
  const [source, choose] = useState<File>()
  const [poses, attachLibrary] = useState<File>()
  const [models, set] = useState<string[]>([])
  const [files, attach] = useState(new Map<string, File>())
  const [failure, fail] = useState("")
  const generation = useRef(0)
  async function load(file?: File) {
    const attempt = ++generation.current
    choose(undefined)
    attachLibrary(undefined)
    attach(new Map())
    set([])
    fail("")
    if (!file) {
      return
    }
    if (file.size === 0 || file.size > limit) {
      fail("请选择 8 MiB 以内的场景文件")
      return
    }
    try {
      const paths = requiredModels(await file.text())
      if (generation.current === attempt) {
        choose(file)
        set(paths)
      }
    } catch (error) {
      if (generation.current === attempt) {
        fail(error instanceof DOMException ? "无法读取场景，请重新选择" : (error as Error).message)
      }
    }
  }
  const total = (source?.size ?? 0) + (poses?.size ?? 0) + [...files.values()].reduce((sum, file) => sum + file.size, 0)
  const invalid = (file: File) => file.size < 1 || file.size > limit || !/\.glb$/i.test(file.name)
  const error = failure || ([...files.values()].some(invalid) ? "请选择 8 MiB 以内的 GLB 模型" :
    poses && poses.size !== 1182483 ? "请核对人物动作库文件与版本" :
    total > 4 * limit ? "场景、模型和动作库合计不能超过 32 MiB" : "")
  return (
    <details className="min-w-0 text-sm">
      <summary className="cursor-pointer rounded-lg py-1 font-medium focus-visible:ring-2 focus-visible:ring-ring">
        导入 Toonflow 场景
      </summary>
      <div className="flex min-w-0 flex-col gap-3 p-2">
        <p>导入后将保存为此分支的新版本。更换原件时，请从导入前的版本另存分支。</p>
        <label className="flex min-w-0 flex-col gap-2">
          场景文件 · scene.json
          <Input type="file" accept=".json" disabled={busy} aria-invalid={!!failure}
            onChange={e => void load(e.target.files?.[0])} />
        </label>
        {source && (
          <label className="flex min-w-0 flex-col gap-2">
            人物动作库 · characterAnimationData.json（可选）
            <Input type="file" accept=".json" disabled={busy} aria-invalid={!!poses && poses.size !== 1182483}
              onChange={event => attachLibrary(event.target.files?.[0])} />
            <span className="text-xs text-muted-foreground">Toonflow 第 3 版 · Quaternius UAL 1、2 · CC0</span>
          </label>
        )}
        {models.map(path => (
          <label className="flex min-w-0 flex-col gap-2 wrap-anywhere" key={path}>
            {path}
            <Input type="file" accept=".glb" disabled={busy} aria-invalid={files.has(path) && invalid(files.get(path)!)}
              onChange={event => {
                const selected = new Map(files)
                const file = event.target.files?.[0]
                if (file) {
                  selected.set(path, file)
                } else {
                  selected.delete(path)
                }
                attach(selected)
              }} />
          </label>
        ))}
        {error && <p role="alert" className="text-destructive">{error}</p>}
        <Button className="self-start" variant="outline" disabled={busy || !!error || !source || models.length !== files.size}
          onClick={() => source && submit(source, files, poses)}>导入并保存</Button>
      </div>
    </details>
  )
}
