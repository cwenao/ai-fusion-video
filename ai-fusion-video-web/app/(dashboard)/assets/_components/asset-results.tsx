import Link from "next/link";
import { ExternalLink, Package } from "lucide-react";
import { getOverviewAssetType } from "@/components/assets/asset-overview-types";
import { SafeImage } from "@/components/media/managed-image";
import type { Asset } from "@/lib/api/asset";
import { cn } from "@/lib/utils";
import { formatAssetDate } from "./format-asset-date";

export type AssetViewMode = "grid" | "list";

interface AssetResultsProps {
  assets: Asset[];
  projectMap: Record<number, string>;
  viewMode: AssetViewMode;
}

export function AssetResults({ assets, projectMap, viewMode }: AssetResultsProps) {
  const grid = viewMode === "grid";

  // 切换布局时保留同一封面节点和媒体订阅，避免撤销仍在使用的对象存储授权。
  return (
    <div className={grid ? "grid grid-cols-2 gap-4 md:grid-cols-3 lg:grid-cols-4" : "flex flex-col gap-2"}>
      {assets.map((asset) => {
        const type = getOverviewAssetType(asset.type);
        const TypeIcon = type?.icon ?? Package;
        const project = asset.projectId === null ? "独立素材" : projectMap[asset.projectId] || `项目 ${asset.projectId}`;
        const updated = formatAssetDate(asset.updateTime);

        return (
          <Link
            key={asset.id}
            href={`/projects/${asset.projectId}/assets?highlight=${asset.id}`}
            prefetch={false}
            className={cn(
              "group min-w-0 rounded-xl border border-border/30 bg-card/50 hover:border-border/50",
              "outline-none focus-visible:ring-[3px] focus-visible:ring-ring/50 motion-reduce:transition-none",
              grid
                ? "overflow-hidden backdrop-blur-sm transition-[border-color,box-shadow,translate] duration-200 hover:shadow-md motion-safe:hover:-translate-y-1"
                : "flex items-center gap-4 px-4 py-3 transition-colors hover:bg-card/80",
            )}
          >
            <div className={cn(
              "overflow-hidden",
              grid ? "relative aspect-[4/3] bg-muted/5" : "size-12 shrink-0 rounded-lg bg-muted/10",
            )}>
              <SafeImage
                asset
                src={asset.coverUrl}
                fallbackType={type?.imageType ?? "image"}
                alt={asset.name}
                className={cn(
                  "size-full object-cover",
                  grid && "motion-safe:transition-transform motion-safe:duration-200 motion-safe:group-hover:scale-105",
                )}
              />
              {grid && (
                <>
                  <div className="absolute top-2 left-2 flex items-center gap-1 rounded-lg bg-black/40 px-2 py-0.5 text-[10px] font-medium text-white/90">
                    <TypeIcon className="size-3" />
                    {type?.label ?? asset.type}
                  </div>
                  <div className="absolute inset-0 flex items-center justify-center bg-black/20 opacity-0 transition-opacity group-hover:opacity-100 motion-reduce:transition-none">
                    <span className="flex items-center gap-1 rounded-lg bg-white/20 px-3 py-1.5 text-xs font-medium text-white">
                      <ExternalLink className="size-3" />
                      查看详情
                    </span>
                  </div>
                </>
              )}
            </div>
            <div className={grid ? "p-3.5" : "min-w-0 flex-1"}>
              <p className="truncate text-sm font-medium">{asset.name}</p>
              <div className={cn("flex items-center gap-2", grid ? "mt-1 justify-between" : "mt-0.5")}>
                {!grid && (
                  <span className={cn(
                    "shrink-0 rounded-md px-1.5 py-0.5 text-[10px] font-medium",
                    type ? [type.bg, type.color] : "bg-muted/10 text-muted-foreground",
                  )}>
                    {type?.label ?? asset.type}
                  </span>
                )}
                <span className={cn("truncate text-muted-foreground", grid ? "text-[10px]" : "text-xs")}>
                  {project}
                </span>
                {grid && <span className="text-[10px] whitespace-nowrap text-muted-foreground/60">{updated}</span>}
              </div>
            </div>
            {!grid && (
              <>
                <span className="shrink-0 text-xs whitespace-nowrap text-muted-foreground">{updated}</span>
                <ExternalLink className="size-3.5 shrink-0 text-muted-foreground/30 transition-colors group-hover:text-muted-foreground/70 motion-reduce:transition-none" />
              </>
            )}
          </Link>
        );
      })}
    </div>
  );
}
