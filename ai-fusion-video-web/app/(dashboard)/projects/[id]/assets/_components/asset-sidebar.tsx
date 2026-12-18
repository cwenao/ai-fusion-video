"use client";

import { ChevronRight, Images, RefreshCw, Search } from "lucide-react";
import { useMemo, useState } from "react";
import type { AssetWithItems } from "@/lib/api/asset";
import { cn } from "@/lib/utils";
import { DirectoryHeader } from "@/components/shared/directory-header";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { VirtualDirectory } from "@/components/shared/virtual-directory";
import { SafeImage } from "@/components/media/managed-image";
import { ASSET_TYPES, getAssetType } from "./asset-types";

// 44px 缩略图、上下各 12px 内边距及 1px 边框，行间留 8px。
const estimateAssetHeight = () => 78;

export interface AssetSidebarProps {
  assets: AssetWithItems[];
  selectedAssetId: number | null;
  disabled: boolean;
  onSelect: (asset: AssetWithItems) => void;
  onBatchGenerate: () => void;
  onRefresh: () => void;
}

export function AssetSidebar({
  assets,
  selectedAssetId,
  disabled,
  onSelect,
  onBatchGenerate,
  onRefresh,
}: AssetSidebarProps) {
  const [search, setSearch] = useState("");
  const [typeFilter, setTypeFilter] = useState("all");
  const query = search.trim().toLowerCase();
  const filteredAssets = useMemo(() => {
    if (!query && typeFilter === "all") {
      return assets;
    }
    return assets.filter((asset) =>
      (typeFilter === "all" || asset.type === typeFilter) &&
      (!query || asset.name.toLowerCase().includes(query)),
    );
  }, [assets, query, typeFilter]);

  return (
    <aside
      data-sidebar-navigation="assets"
      className="flex h-full min-h-0 min-w-0 w-full flex-col overflow-hidden rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm"
    >
      <div className="shrink-0 border-b border-border/20 p-4">
        <DirectoryHeader title="资产目录" description={`${filteredAssets.length} 个资产`}>
          <Button
            variant="image"
            size="default"
            onClick={onBatchGenerate}
            disabled={disabled || !assets.some((asset) => asset.items.length > 0)}
            title="批量生成资产目录中的全部子资产图片"
          >
            <Images />
            批量生图
          </Button>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            disabled={disabled}
            onClick={onRefresh}
            title="刷新"
            aria-label="刷新资产"
          >
            <RefreshCw />
          </Button>
        </DirectoryHeader>
        <div className="relative mt-3">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-muted-foreground/50" />
          <Input
            disabled={disabled}
            value={search}
            onChange={(event) => setSearch(event.target.value)}
            placeholder="搜索资产"
            aria-label="搜索资产"
            className="h-9 rounded-xl bg-background/70 pl-9 text-xs"
          />
        </div>
        <div className="mt-3 flex gap-2 overflow-x-auto p-1 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
          {[{ value: "all", label: "全部" }, ...ASSET_TYPES].map((item) => (
            <button
              key={item.value}
              type="button"
              disabled={disabled}
              onClick={() => setTypeFilter(item.value)}
              aria-pressed={typeFilter === item.value}
              className={cn(
                "h-6 shrink-0 rounded-lg border px-2 text-xs font-medium transition-colors duration-150 focus-visible:outline-none focus-visible:ring-[3px] focus-visible:ring-ring/50 disabled:pointer-events-none disabled:opacity-50 motion-reduce:transition-none",
                typeFilter === item.value
                  ? "border-primary/30 bg-primary/10 text-foreground"
                  : "border-input text-muted-foreground hover:bg-muted/50",
              )}
            >
              {item.label}
            </button>
          ))}
        </div>
      </div>

      {filteredAssets.length === 0 ? (
        <div className="flex min-h-0 flex-1 flex-col items-center justify-center text-center text-xs text-muted-foreground">
          <Images className="mb-2 h-7 w-7 opacity-25" />
          {assets.length === 0 ? "暂无资产" : "没有匹配的资产"}
        </div>
      ) : (
        <VirtualDirectory
          key={query ? "search" : typeFilter}
          items={filteredAssets}
          activeId={selectedAssetId}
          estimateSize={estimateAssetHeight}
          label="资产列表"
        >
          {(asset) => {
            const type = getAssetType(asset.type);
            const TypeIcon = type.icon;
            const selected = selectedAssetId === asset.id;
            return (
              <div className="p-1">
                <button
                  data-directory-select={asset.id}
                  type="button"
                  disabled={disabled}
                  onClick={() => onSelect(asset)}
                  aria-current={selected ? "true" : undefined}
                  className={cn(
                    "group relative flex w-full items-center gap-3 rounded-lg border p-3 text-left transition-colors duration-150 focus-visible:outline-none focus-visible:ring-[3px] focus-visible:ring-ring/50 disabled:pointer-events-none disabled:opacity-50 motion-reduce:transition-none",
                    selected
                      ? "border-primary/30 bg-primary/10"
                      : "border-transparent hover:border-border/30 hover:bg-muted/50",
                  )}
                >
                  <div
                    className={cn(
                      "grid h-11 w-11 shrink-0 place-items-center overflow-hidden rounded-xl",
                      type.bg,
                    )}
                  >
                    {asset.coverUrl ? (
                      <SafeImage
                        asset
                        src={asset.coverUrl}
                        alt={asset.name}
                        className="h-full w-full object-cover"
                        fallbackType="image"
                      />
                    ) : (
                      <TypeIcon className={cn("h-5 w-5", type.color)} />
                    )}
                  </div>
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-semibold lg:text-xs">
                      {asset.name}
                    </p>
                    <div className="mt-1 flex items-center gap-1.5">
                      <span
                        className={cn(
                          "rounded-md px-1.5 py-0.5 text-[9px] font-medium",
                          type.bg,
                          type.color,
                        )}
                      >
                        {type.label}
                      </span>
                      <span className="text-[10px] text-muted-foreground">
                        {asset.items.length} 个子资产
                      </span>
                    </div>
                  </div>
                  <ChevronRight className="size-4 shrink-0 text-muted-foreground lg:hidden" />
                </button>
              </div>
            );
          }}
        </VirtualDirectory>
      )}
    </aside>
  );
}
