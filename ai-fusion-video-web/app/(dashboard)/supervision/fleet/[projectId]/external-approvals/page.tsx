"use client";

import { Advanced } from "@/components/dashboard/project-legacy";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { MainContentFrame } from "@/components/dashboard/main-content-frame";
import { useAuthStore } from "@/lib/store/auth-store";
import { externalApi, type Configuration } from "@/lib/api/supervision-fleet";
import { ChannelForm, Bindings } from "./_components/forms";

export default function ApprovalSettings() {
  const project = Number(useParams().projectId);
  const admin = useAuthStore(state => state.user?.roles?.includes("admin"));
  const [data, setData] = useState<Configuration>();
  const [error, setError] = useState(false);
  const reload = useCallback(async () => {
    try {
      setData(await externalApi(project).read());
      setError(false);
    } catch {
      setError(true);
    }
  }, [project]);
  useEffect(() => {
    if (admin) {
      void Promise.resolve().then(reload);
    }
  }, [admin, reload]);
  return <MainContentFrame contentClassName="flex flex-col gap-6">
    <Link href="/supervision/fleet" className="text-sm underline">返回组合监督台</Link>
    <h1 className="text-2xl font-semibold">外部审批渠道 · 项目 #{project}</h1>
    {!admin ? <p>仅系统管理员可配置审批渠道。</p> : error ? <p role="alert">配置读取失败，请刷新重试。</p>
      : !data ? <p>正在读取渠道…</p> : <>
        <Advanced label="高级 / 兼容旧版 · Orca 通知">
          <ChannelForm data={data} project={project} reload={reload} key={data.targetUrl} />
        </Advanced>
        <Bindings data={data} project={project} reload={reload} />
      </>}
  </MainContentFrame>;
}
