"use client";

import { useRouter } from "next/navigation";
import { ChevronRight, Images, Loader2 } from "lucide-react";
import { assetOverviewTypes, getOverviewAssetType } from "@/components/assets/asset-overview-types";
import { SafeImage } from "@/components/media/managed-image";
import { Button } from "@/components/ui/button";
import type { AssetPageResp } from "@/lib/api/asset";
import { cn } from "@/lib/utils";

interface Props {
  projectId: number;
  assets: AssetPageResp | null;
  loading: boolean;
  refresh: () => Promise<void>;
}

export function ProjectAssetsOverview({ projectId, assets, loading, refresh }: Props) {
  const router = useRouter();

  return (
    <>
      <div className="flex items-center justify-between mb-5">
        <h2 className="text-xl font-semibold flex items-center gap-2">
          <Images className="h-5 w-5 text-amber-400" />
          资产库
        </h2>
        <Button variant="link" onClick={() => router.push(`/projects/${projectId}/assets`)}>
          查看全部
          <ChevronRight />
        </Button>
      </div>

      {loading ? (
        <div className="flex items-center justify-center py-10">
          <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
        </div>
      ) : !assets ? (
        <div role="status" className="flex items-center justify-center gap-2 py-10">
          资产加载失败
          <Button variant="outline" onClick={refresh}>重试</Button>
        </div>
      ) : assets.total > 0 ? (
        <div className="space-y-5">
          {/* 类型统计卡片 */}
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
            {assetOverviewTypes.map((t) => (
              <div
                key={t.key}
                onClick={() => router.push(`/projects/${projectId}/assets`)}
                className={cn(
                  "rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm p-4",
                  "flex items-center gap-3 cursor-pointer",
                  "hover:border-primary/30 hover:bg-primary/2 transition-colors motion-reduce:transition-none",
                )}
              >
                <div
                  className={cn(
                    "h-10 w-10 rounded-lg flex items-center justify-center",
                    t.bg,
                  )}
                >
                  <t.icon className={cn("h-5 w-5", t.color)} />
                </div>
                <div>
                  <p className="text-2xl font-bold">
                    {assets.typeCounts[t.key] ?? 0}
                  </p>
                  <p className="text-xs text-muted-foreground">{t.label}</p>
                </div>
              </div>
            ))}
            <div
              onClick={() => router.push(`/projects/${projectId}/assets`)}
              className={cn(
                "rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm p-4",
                "flex items-center gap-3 cursor-pointer",
                "hover:border-primary/30 hover:bg-primary/2 transition-colors motion-reduce:transition-none",
              )}
            >
              <div className="h-10 w-10 rounded-lg flex items-center justify-center bg-muted/50">
                <Images className="h-5 w-5 text-muted-foreground" />
              </div>
              <div>
                <p className="text-2xl font-bold">{assets.total}</p>
                <p className="text-xs text-muted-foreground">全部</p>
              </div>
            </div>
          </div>

          {/* 最近资产列表 */}
          <div className="rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm overflow-hidden">
            <div className="divide-y divide-border/20">
              {assets.records.map((asset) => {
                const type = getOverviewAssetType(asset.type);
                return (
                  <div
                    key={asset.id}
                    onClick={() =>
                      router.push(`/projects/${projectId}/assets`)
                    }
                    className="flex items-center gap-3 px-4 py-3 hover:bg-muted/30 transition-colors cursor-pointer"
                  >
                    <div className="h-10 w-10 rounded-lg overflow-hidden shrink-0">
                      <SafeImage
                        asset
                        src={asset.coverUrl || ""}
                        alt={asset.name}
                        fallbackType={type?.imageType ?? "image"}
                        className="w-full h-full object-cover"
                      />
                    </div>
                    <div className="min-w-0 flex-1">
                      <p className="text-sm font-medium truncate">
                        {asset.name}
                      </p>
                      {asset.description && (
                        <p className="text-xs text-muted-foreground truncate">
                          {asset.description}
                        </p>
                      )}
                    </div>
                    <span
                      className={cn(
                        "px-2 py-0.5 rounded text-[10px] font-medium shrink-0",
                        type ? [type.color, type.bg] : "text-muted-foreground bg-muted/50",
                      )}
                    >
                      {type?.label ?? asset.type}
                    </span>
                  </div>
                );
              })}
            </div>
            {assets.total > assets.records.length && (
              <div
                onClick={() => router.push(`/projects/${projectId}/assets`)}
                className="px-4 py-2.5 text-center text-xs text-muted-foreground hover:text-primary transition-colors cursor-pointer border-t border-border/20"
              >
                查看全部 {assets.total} 个资产 →
              </div>
            )}
          </div>
        </div>
      ) : (
        /* 没有资产：引导 */
        <div
          onClick={() => router.push(`/projects/${projectId}/assets`)}
          className={cn(
            "rounded-xl border border-dashed border-border/40 p-10",
            "flex flex-col items-center justify-center text-center",
            "bg-card/20 hover:border-amber-500/40 hover:bg-amber-500/5 transition-colors motion-reduce:transition-none cursor-pointer",
          )}
        >
          <div className="h-14 w-14 rounded-xl bg-amber-500/10 flex items-center justify-center mb-4">
            <Images className="h-7 w-7 text-amber-400" />
          </div>
          <p className="text-lg font-medium mb-1">管理资产</p>
          <p className="text-muted-foreground text-sm">
            进入资产库，创建角色、场景、道具等素材资产
          </p>
        </div>
      )}
    </>
  );
}
