"use client";

import { useState, useEffect, useCallback, useMemo, useRef } from "react";
import { Check, Grid3X3, List, Loader2, Package } from "lucide-react";
import { motion } from "framer-motion";
import { useResourceInvalidation } from "@/hooks/use-resource-invalidation";
import { cn } from "@/lib/utils";
import { assetOverviewTypes } from "@/components/assets/asset-overview-types";
import { SearchInput } from "@/components/shared/search-input";
import { SegmentedControl } from "@/components/shared/segmented-control";
import { assetApi, type Asset } from "@/lib/api/asset";
import { projectApi, type Project } from "@/lib/api/project";
import { toastApiError } from "@/lib/api/toast-api-error";
import { AssetResults, type AssetViewMode } from "./_components/asset-results";
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";

// ============================================================
// 常量
// ============================================================

const PAGE_SIZE = 20;

const containerVariants = {
  hidden: { opacity: 0 },
  visible: {
    opacity: 1,
    transition: { staggerChildren: 0.06, delayChildren: 0.1 },
  },
};

const itemVariants = {
  hidden: { opacity: 0, y: 20 },
  visible: {
    opacity: 1,
    y: 0,
    transition: { duration: 0.5, ease: [0.25, 0.46, 0.45, 0.94] as [number, number, number, number] },
  },
};

// ============================================================
// 页面
// ============================================================

export default function AssetsPage() {
  // 数据
  const [assets, setAssets] = useState<Asset[]>([]);
  const [projects, setProjects] = useState<Project[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [total, setTotal] = useState(0);
  const [currentPage, setCurrentPage] = useState(1);
  const [typeCounts, setTypeCounts] = useState<Record<string, number>>({});

  // 筛选
  const [selectedProjectId, setSelectedProjectId] = useState<string>("all");
  const [selectedType, setSelectedType] = useState<string>("all");
  const [keyword, setKeyword] = useState("");
  const [viewMode, setViewMode] = useState<AssetViewMode>("grid");

  // 搜索防抖
  const [debouncedKeyword, setDebouncedKeyword] = useState("");

  useEffect(() => {
    const timer = setTimeout(() => setDebouncedKeyword(keyword), 300);
    return () => clearTimeout(timer);
  }, [keyword]);

  // 滚动加载 sentinel
  const sentinelRef = useRef<HTMLDivElement>(null);

  // 是否还有更多
  const hasMore = assets.length < total;

  // 项目名称映射
  const projectMap = useMemo(() => {
    const map: Record<number, string> = {};
    projects.forEach((p) => {
      map[p.id] = p.name;
    });
    return map;
  }, [projects]);

  // 总资产数 = typeCounts 之和
  const totalAssetCount = useMemo(() => {
    return Object.values(typeCounts).reduce((sum, c) => sum + c, 0);
  }, [typeCounts]);

  // 加载项目列表
  useEffect(() => {
    projectApi.list().then(setProjects).catch((error) => {
      toastApiError(error, "加载项目列表失败");
      setProjects([]);
    });
  }, []);

  useResourceInvalidation("projects", () => projectApi.list().then(setProjects));

  // 加载第一页（筛选改变时重置）
  const loadFirstPage = useCallback(async (background = false) => {
    if (!background) {
      setLoading(true);
    }
    setCurrentPage(1);
    try {
      const params: { projectId?: number; type?: string; keyword?: string; page: number; size: number } = {
        page: 1,
        size: PAGE_SIZE,
      };
      if (selectedProjectId !== "all") {
        params.projectId = Number(selectedProjectId);
      }
      if (selectedType !== "all") {
        params.type = selectedType;
      }
      if (debouncedKeyword.trim()) {
        params.keyword = debouncedKeyword.trim();
      }
      const resp = await assetApi.listAll(params);
      setAssets(resp.records || []);
      setTotal(resp.total);
      setTypeCounts(resp.typeCounts || {});
      setCurrentPage(1);
    } catch (error) {
      toastApiError(error, "加载资产失败");
      setAssets([]);
      setTotal(0);
      setTypeCounts({});
    } finally {
      setLoading(false);
    }
  }, [selectedProjectId, selectedType, debouncedKeyword]);

  useEffect(() => {
    loadFirstPage();
  }, [loadFirstPage]);
  useResourceInvalidation("assets", () => loadFirstPage(true));

  // 加载更多
  const loadMore = useCallback(async () => {
    if (loadingMore || !hasMore) {
      return;
    }
    setLoadingMore(true);
    try {
      const nextPage = currentPage + 1;
      const params: { projectId?: number; type?: string; keyword?: string; page: number; size: number } = {
        page: nextPage,
        size: PAGE_SIZE,
      };
      if (selectedProjectId !== "all") {
        params.projectId = Number(selectedProjectId);
      }
      if (selectedType !== "all") {
        params.type = selectedType;
      }
      if (debouncedKeyword.trim()) {
        params.keyword = debouncedKeyword.trim();
      }
      const resp = await assetApi.listAll(params);
      setAssets((prev) => [...prev, ...(resp.records || [])]);
      setTotal(resp.total);
      setCurrentPage(nextPage);
    } catch (error) {
      toastApiError(error, "加载更多资产失败");
    } finally {
      setLoadingMore(false);
    }
  }, [loadingMore, hasMore, currentPage, selectedProjectId, selectedType, debouncedKeyword]);

  // IntersectionObserver 滚动加载
  useEffect(() => {
    const el = sentinelRef.current;
    if (!el) {
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries[0].isIntersecting && hasMore && !loading && !loadingMore) {
          loadMore();
        }
      },
      { rootMargin: "200px" }
    );
    observer.observe(el);
    return () => observer.disconnect();
  }, [hasMore, loading, loadingMore, loadMore]);

  // 项目选择器选项
  const projectOptions = useMemo(() => [
    { value: "all", label: "全部项目" },
    ...projects.map((p) => ({ value: String(p.id), label: p.name })),
  ], [projects]);

  return (
    <motion.div
      className="max-w-[1200px]"
      variants={containerVariants}
      initial="hidden"
      animate="visible"
    >
      {/* ========== 页面标题 ========== */}
      <motion.div variants={itemVariants} className="mb-8">
        <h1 className="text-3xl font-bold tracking-tight">素材资产</h1>
        <p className="text-muted-foreground mt-1">
          跨项目查看和管理所有创作素材
        </p>
      </motion.div>

      {/* ========== 统计卡片 ========== */}
      <motion.div variants={itemVariants} className="mb-8">
        <div className="grid grid-cols-2 sm:grid-cols-4 lg:grid-cols-8 gap-3">
          {/* 总计 */}
          <div
            className={cn(
              "col-span-2 sm:col-span-1 rounded-xl border border-input p-4",
              "bg-card/50 backdrop-blur-sm"
            )}
          >
            <div className="flex items-center gap-2.5">
              <div className="h-9 w-9 rounded-lg bg-foreground/5 flex items-center justify-center shrink-0">
                <Package className="h-4.5 w-4.5 text-foreground/60" />
              </div>
              <div>
                <p className="text-xl font-bold">{totalAssetCount}</p>
                <p className="text-[10px] text-muted-foreground">全部资产</p>
              </div>
            </div>
          </div>
          {/* 各类型 */}
          {assetOverviewTypes.map((t) => {
            const Icon = t.icon;
            const count = typeCounts[t.key] || 0;
            return (
              <button
                type="button"
                key={t.key}
                aria-pressed={selectedType === t.key}
                onClick={() => setSelectedType(selectedType === t.key ? "all" : t.key)}
                className={cn(
                  "relative rounded-xl border border-input p-3.5 text-left outline-none backdrop-blur-sm transition-colors focus-visible:border-ring focus-visible:ring-[3px] focus-visible:ring-ring/50 motion-reduce:transition-none",
                  selectedType === t.key
                    ? "bg-primary/10"
                    : "bg-card/50 hover:bg-muted/50"
                )}
              >
                {selectedType === t.key && <Check aria-hidden="true" className="absolute right-2 top-2 size-3.5 text-primary" />}
                <div className="flex items-center gap-2">
                  <div className={cn("h-7 w-7 rounded-lg flex items-center justify-center shrink-0", t.bg)}>
                    <Icon className={cn("h-3.5 w-3.5", t.color)} />
                  </div>
                  <div className="min-w-0">
                    <p className="text-lg font-bold leading-none">{count}</p>
                    <p className="text-[10px] text-muted-foreground truncate">{t.label}</p>
                  </div>
                </div>
              </button>
            );
          })}
        </div>
      </motion.div>

      {/* ========== 筛选工具栏 ========== */}
      <motion.div variants={itemVariants} className="mb-6 grid grid-cols-[minmax(0,1fr)_auto] items-center gap-2 sm:grid-cols-[11rem_minmax(0,1fr)_auto] sm:gap-3">
        {/* 项目选择器 */}
        <div className="col-span-2 min-w-0 sm:col-span-1">
          <Select
            value={selectedProjectId}
            onValueChange={(v) => setSelectedProjectId(v ?? "all")}
            items={projectOptions}
          >
            <SelectTrigger className="w-full" aria-label="按项目筛选资产">
              <SelectValue placeholder="全部项目" />
            </SelectTrigger>
            <SelectContent>
              <SelectGroup>
                {projectOptions.map((opt) => (
                  <SelectItem key={opt.value} value={opt.value}>
                    {opt.label}
                  </SelectItem>
                ))}
              </SelectGroup>
            </SelectContent>
          </Select>
        </div>

        <SearchInput
          aria-label="搜索资产名称"
          placeholder="搜索资产名称..."
          value={keyword}
          onChange={(event) => setKeyword(event.target.value)}
        />
        <SegmentedControl
          label="资产视图"
          value={viewMode}
          onChange={setViewMode}
          compact
          options={[
            { value: "grid", label: "网格视图", icon: Grid3X3 },
            { value: "list", label: "列表视图", icon: List },
          ]}
        />
      </motion.div>

      {/* ========== 内容区 ========== */}
      <motion.div variants={itemVariants}>
        {loading ? (
          /* 加载中 */
          <div className="flex flex-col items-center justify-center py-20 text-muted-foreground">
            <Loader2 className="h-8 w-8 animate-spin mb-3 text-muted-foreground/40" />
            <p className="text-sm">加载资产中...</p>
          </div>
        ) : assets.length === 0 ? (
          /* 空状态 */
          <div className="flex flex-col items-center justify-center py-20 text-center">
            <div className="h-16 w-16 rounded-2xl bg-orange-500/10 flex items-center justify-center mb-4">
              <Package className="h-8 w-8 text-orange-400/60" />
            </div>
            <h3 className="text-lg font-semibold mb-1">暂无资产</h3>
            <p className="text-sm text-muted-foreground max-w-sm">
              {debouncedKeyword || selectedType !== "all" || selectedProjectId !== "all"
                ? "没有找到匹配的资产，试试调整筛选条件"
                : "在项目中创建角色、场景、道具等资产后，这里会集中展示"}
            </p>
          </div>
        ) : (
          <AssetResults assets={assets} projectMap={projectMap} viewMode={viewMode} />
        )}

        {/* 滚动加载 sentinel */}
        {!loading && hasMore && (
          <div ref={sentinelRef} className="flex items-center justify-center py-8">
            {loadingMore && (
              <div className="flex items-center gap-2 text-muted-foreground text-sm">
                <Loader2 className="h-4 w-4 animate-spin" />
                加载更多...
              </div>
            )}
          </div>
        )}

        {/* 已加载全部 */}
        {!loading && !hasMore && assets.length > 0 && (
          <div className="flex items-center justify-center py-6">
            <p className="text-xs text-muted-foreground/40">
              已显示全部 {total} 个资产
            </p>
          </div>
        )}
      </motion.div>
    </motion.div>
  );
}
