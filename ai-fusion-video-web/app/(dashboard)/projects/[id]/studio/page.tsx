"use client"

import Link from "next/link"
import { useParams, useSearchParams } from "next/navigation"
import { Button } from "@/components/ui/button"
import { useEditorHost } from "@/components/editor-host/editor-host"
import { ProjectSwitch } from "./_components/project-switch"
import { Offline } from "./_components/offline"
import { ProductionRuns } from "./_components/production-runs"
import { WorkInbox } from "./_components/work-inbox"
import { WorkStages } from "./_components/work-stages"
import { Works } from "./_components/works"

export default function StudioPage() {
  const host = useEditorHost()
  const task = useSearchParams().get("task")
  const { id } = useParams<{ id: string }>()
  if (!host) {
    return null
  }
  const { policy, failure, refresh } = host
  return (
    <div className="flex min-w-0 flex-col gap-6">
      <header className="flex flex-wrap items-center gap-2">
        <h1 className="mr-auto text-2xl font-semibold">制剧工作台</h1>
        <Button variant="outline" nativeButton={false} render={<Link href={`/projects/${id}/storyboards`} />}>前往分镜</Button>
        {policy?.canManage && <ProjectSwitch host={host} policy={policy} />}
      </header>
      {failure ? (
        <div className="flex items-center gap-2" role="alert">
          {failure}<Button variant="outline" onClick={refresh}>重试</Button>
        </div>
      ) : !policy ? <p>正在获取项目权限</p> : policy.mode === "LEGACY" ? (
        <p className="text-sm text-muted-foreground">此项目尚未启用编辑器</p>
      ) : (
        <>
          {!policy.canEdit && (
            <p className="text-sm text-muted-foreground">
              {policy.mode === "SHADOW_READ" ? "只读比对中，原有编辑方式不变" :
                policy.mode === "FROZEN" ? "项目制作已暂停，仍可查看工程和回片" : "当前仅可查看工程和审核记录"}
            </p>
          )}
          <WorkInbox key={"tasks-" + id} api={host.api} policy={policy} />
          <ProductionRuns key={"runs-" + id} api={host.api} />
          <WorkStages key={id} focus={task} api={host.api} policy={policy} />
          <Works host={host} policy={policy} />
          <Offline api={host.api} />
        </>
      )}
    </div>
  )
}
