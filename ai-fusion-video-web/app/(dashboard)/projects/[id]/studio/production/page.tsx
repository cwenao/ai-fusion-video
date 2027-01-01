"use client"

import Link from "next/link"
import { Button } from "@/components/ui/button"
import { useParams, useSearchParams } from "next/navigation"
import { useEditorHost } from "@/components/editor-host/editor-host"
import { Workspace } from "./_components/production-workspace"

export default function ProductionPage() {
  const host = useEditorHost()
  const { id } = useParams<{ id: string }>()
  const query = useSearchParams()
  const scene = query.get("scene")
  const version = query.get("version")
  if (!scene || !version || !/^[1-9]\d*$/.test(scene) || !/^\d+$/.test(version)) {
    return (
      <div className="flex flex-col items-start gap-2">
        <p>请从分镜场次进入整场制作</p>
        <Button variant="outline" render={<Link href={`/projects/${id}/storyboards`} />}>选择场次</Button>
      </div>
    )
  }
  if (!host?.policy) {
    return <p>{host?.failure || "正在读取项目权限"}</p>
  }
  if (host.policy.mode === "LEGACY") {
    return <p>当前项目尚未启用制剧工作台</p>
  }
  const plan = query.get("plan")
  if (plan && !/^[1-9][0-9]{0,4}$/.test(plan)) {
    return <p role="alert">计划版本无效，请从造型重新进入</p>
  }
  const task = query.get("task")
  return <Workspace key={[id, scene, version, task, plan].join("/")} host={host}
    focusPlan={Number(plan)} project={id} scene={scene} version={version} task={task} />
}
