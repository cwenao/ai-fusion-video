import { useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { readArtArchive } from "./archive"
import type { ArtProps } from "./editor"

type Archive = Awaited<ReturnType<typeof readArtArchive>>

export function ArchiveImport({ session, saved, restore }: Pick<ArtProps, "session" | "saved" | "restore">) {
  const [chosen, show] = useState<Archive>()
  const [error, fail] = useState("")
  const [busy, wait] = useState(false)
  const request = useRef(0)
  async function inspect(file?: File) {
    const index = ++request.current
    fail("")
    show(undefined)
    wait(!!file)
    if (!file) {
      return
    }
    try {
      const archive = await readArtArchive(file, session.snapshot)
      if (request.current === index) {
        show(archive)
      }
    } catch (cause) {
      if (request.current === index) {
        fail((cause as Error).message)
      }
    } finally {
      if (request.current === index) {
        wait(false)
      }
    }
  }

  return (
    <details>
      <summary className="cursor-pointer font-medium">导入分层包</summary>
      <div className="flex min-w-0 flex-col gap-3 p-1 pt-3 text-sm">
        <label className="flex min-w-0 flex-col gap-2">美术分层包
          <Input type="file" accept=".zip,application/zip" disabled={!saved} aria-invalid={!!error}
            onChange={event => inspect(event.target.files?.[0])} />
        </label>
        {busy && <p role="status">正在核对原图与工程…</p>}
        {error && <p role="alert" className="text-destructive">{error}</p>}
        {chosen && <p>将包内第 {chosen.revision} 版的裁区、图层、取景和选区保存为个人分支的新修订。</p>}
        <div>
          <Button variant="outline" disabled={!chosen || !saved}
            onClick={() => restore(chosen!.body, chosen!.images)}>导入为新修订</Button>
        </div>
      </div>
    </details>
  )
}
