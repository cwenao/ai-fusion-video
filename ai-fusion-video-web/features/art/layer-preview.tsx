"use client"

import { useLayoutEffect, useRef, useState } from "react"
import { Button } from "@/components/ui/button"
import { openArt, viewport, type Preview } from "./art-view"

function Surface({ props, onError }: { props: Preview; onError: (message: string) => void }) {
  const { bundle, source, edit } = props
  const frame = viewport(props)
  const root = useRef<HTMLDivElement>(null)
  const view = useRef<ReturnType<typeof openArt> | null>(null)
  useLayoutEffect(() => {
    try {
      view.current = openArt(root.current!, bundle, source, edit,
        () => onError("画布已断开，请重新载入"))
    } catch (error) {
      onError((error as Error).message)
    }
    return () => {
      view.current?.dispose()
      view.current = null
    }
  }, [bundle, source, edit, onError])
  useLayoutEffect(() => {
    view.current?.update(props)
  })
  return (
    <div className="flex min-w-0 items-center justify-center overflow-hidden rounded-xl bg-muted p-3">
      <div ref={root} className="overflow-hidden" style={{
        width: "min(100%, " + 52 * frame.w / frame.h + "vh)", aspectRatio: frame.w + " / " + frame.h,
      }} />
    </div>
  )
}

export function LayerPreview(props: Preview) {
  const [error, fail] = useState("")
  if (error) {
    return (
      <div className="flex flex-wrap items-center gap-2 p-1">
        <span role="alert" className="text-sm text-destructive">{error}</span>
        <Button variant="outline" onClick={() => fail("")}>重新载入画布</Button>
      </div>
    )
  }
  return (
    <>
      <Surface props={props} onError={fail} />
      {props.edit && !props.retouch && !props.preview && !props.value.layers[props.index]?.mask && (
        <p className="text-xs text-muted-foreground">拖动虚线框调整位置，拖动右下角调整大小。</p>
      )}
    </>
  )
}
