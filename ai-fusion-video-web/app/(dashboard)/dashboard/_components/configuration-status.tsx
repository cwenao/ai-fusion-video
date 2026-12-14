"use client";

import { useRouter } from "next/navigation";
import { Cpu, Globe } from "lucide-react";
import { aiModelApi } from "@/lib/api/ai-model";
import { storageConfigApi } from "@/lib/api/storage";
import { http } from "@/lib/api/client";
import { cn } from "@/lib/utils";
import { DashboardQueryStatus } from "./dashboard-query-status";
import { useDashboardQuery } from "./use-dashboard-query";

export function ModelStatus() {
  const router = useRouter();
  const { data: models, status, retry } = useDashboardQuery(aiModelApi.list);
  if (status !== "ready") {
    return <DashboardQueryStatus label="模型配置" loading={status === "loading"} retry={retry} />;
  }

  const types = new Set(models
    .filter((model) => model.status === 1 || model.status === undefined)
    .map((model) => model.modelType));
  const hasTextModel = types.has(1);
  const hasImageModel = types.has(2);
  const hasVideoModel = types.has(3);
  const configuredModelCount = [hasTextModel, hasImageModel, hasVideoModel].filter(Boolean).length;

  return (
    <div
      onClick={() => router.push("/settings/ai-models")}
      className={cn(
        "rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm p-4",
        "hover:border-border/50 transition-colors cursor-pointer flex flex-col justify-between"
      )}
    >
      <div className="flex items-center justify-between">
        <div className="flex items-center gap-2">
          <div className="h-7 w-7 rounded-lg bg-purple-500/10 flex items-center justify-center">
            <Cpu className="h-3.5 w-3.5 text-purple-400" />
          </div>
          <span className="text-xs text-muted-foreground">模型配置状态</span>
        </div>
        <span
          className={cn(
            "text-[10px] px-1.5 py-0.5 rounded-full font-medium border",
            configuredModelCount === 3
              ? "bg-green-500/10 text-green-400 border-green-500/20"
              : "bg-amber-500/10 text-amber-400 border-amber-500/20"
          )}
        >
          {configuredModelCount}/3 已配置
        </span>
      </div>
      <div className="grid grid-cols-3 gap-1.5 mt-2.5">
        <div className="flex flex-col items-center py-1 px-1 rounded-md bg-background/40 border border-border/15">
          <span className="text-[10px] text-muted-foreground/70 mb-0.5">文本</span>
          <span className={cn("text-[11px] font-medium", hasTextModel ? "text-green-400" : "text-muted-foreground/40")}>
            {hasTextModel ? "已配置" : "未配置"}
          </span>
        </div>
        <div className="flex flex-col items-center py-1 px-1 rounded-md bg-background/40 border border-border/15">
          <span className="text-[10px] text-muted-foreground/70 mb-0.5">图片</span>
          <span className={cn("text-[11px] font-medium", hasImageModel ? "text-green-400" : "text-muted-foreground/40")}>
            {hasImageModel ? "已配置" : "未配置"}
          </span>
        </div>
        <div className="flex flex-col items-center py-1 px-1 rounded-md bg-background/40 border border-border/15">
          <span className="text-[10px] text-muted-foreground/70 mb-0.5">视频</span>
          <span className={cn("text-[11px] font-medium", hasVideoModel ? "text-green-400" : "text-muted-foreground/40")}>
            {hasVideoModel ? "已配置" : "未配置"}
          </span>
        </div>
      </div>
    </div>
  );
}

async function loadExternalAccess() {
  const [resourceBaseUrl, storageConfigs] = await Promise.all([
    http.get<never, string | null>("/api/system/config/resource_base_url"),
    storageConfigApi.list(),
  ]);
  const hasStorage = storageConfigs.filter((config) => config.isDefault && config.status === 1).length === 1;
  return { hasStorage, isExternalReady: hasStorage && Boolean(resourceBaseUrl?.trim()) };
}

export function ExternalAccessStatus() {
  const router = useRouter();
  const { data, status, retry } = useDashboardQuery(loadExternalAccess);
  if (status !== "ready") {
    return <DashboardQueryStatus label="外部访问配置" loading={status === "loading"} retry={retry} />;
  }
  const { hasStorage, isExternalReady } = data;

  return (
    <div
      onClick={() => router.push("/settings/storage")}
      className={cn(
        "rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm p-4",
        "hover:border-border/50 transition-colors cursor-pointer flex flex-col justify-between"
      )}
    >
      <div className="flex items-center justify-between">
        <div className="flex items-center gap-2">
          <div className="h-7 w-7 rounded-lg bg-emerald-500/10 flex items-center justify-center">
            <Globe className="h-3.5 w-3.5 text-emerald-400" />
          </div>
          <span className="text-xs text-muted-foreground">外部访问就绪</span>
        </div>
        <span
          className={cn(
            "text-[10px] px-1.5 py-0.5 rounded-full font-medium border",
            isExternalReady
              ? "bg-green-500/10 text-green-400 border-green-500/20"
              : "bg-amber-500/10 text-amber-400 border-amber-500/20"
          )}
        >
          {isExternalReady ? "已配置" : "待配置"}
        </span>
      </div>
      <div className="mt-2.5">
        <p className={cn("text-base font-bold tracking-tight", isExternalReady ? "text-foreground" : "text-amber-400/90")}>
          {isExternalReady ? "已配置" : "待配置"}
        </p>
        <p className="text-[11px] text-muted-foreground/70 mt-0.5 truncate">
          {isExternalReady ? "已配置默认存储和资源访问地址" : !hasStorage ? "需配置默认媒体存储" : "URL 输入需配置后端资源公网地址"}
        </p>
      </div>
    </div>
  );
}
