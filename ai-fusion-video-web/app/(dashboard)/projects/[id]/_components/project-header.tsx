"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { ChevronRight, Monitor, Palette, Type } from "lucide-react";
import { artStyleApi, type ArtStylePreset } from "@/lib/api/art-style";
import { toastApiError } from "@/lib/api/toast-api-error";
import { cn } from "@/lib/utils";
import { useProject } from "../project-context";

export function ProjectHeader({ projectId }: { projectId: number }) {
  const router = useRouter();
  const { project } = useProject();
  const properties = project?.properties as Record<string, string> | null;
  const artStyle = project?.artStyle;
  const [presets, setPresets] = useState<ArtStylePreset[]>([]);

  useEffect(() => {
    if (!artStyle || artStyle === "custom") {
      return;
    }
    let active = true;
    artStyleApi.getPresets().then((items) => {
      if (active) {
        setPresets(items);
      }
    }).catch((error) => {
      if (active) {
        toastApiError(error, "加载画风预设失败");
      }
    });
    return () => {
      active = false;
    };
  }, [artStyle]);

  const artStyleName = artStyle === "custom"
    ? "自定义"
    : artStyle ? presets.find((preset) => preset.key === artStyle)?.name ?? artStyle : "未设置";

  return (
    <button
      type="button"
      onClick={() => router.push(`/projects/${projectId}/settings`)}
      className={cn(
        "rounded-xl border border-border/30 bg-card/50 backdrop-blur-sm",
        "w-full px-5 py-4 flex items-center gap-6 cursor-pointer group text-left",
        "hover:border-primary/30 hover:bg-primary/2 transition-colors duration-200",
        "focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/50",
      )}
    >
      {/* 项目名称 */}
      <div className="flex items-center gap-2 shrink-0">
        <h2 className="text-lg font-semibold">
          {project?.name || "未命名项目"}
        </h2>
      </div>

      <div className="h-5 w-px bg-border/40" />

      {/* 项目类型 */}
      <div className="flex items-center gap-1.5 text-sm">
        <Type className="h-3.5 w-3.5 text-primary/70" />
        <span className="text-muted-foreground text-xs">类型</span>
        <span
          className={cn(
            "px-2 py-0.5 rounded-md text-xs font-medium",
            properties?.type
              ? "bg-primary/10 text-primary"
              : "bg-muted/50 text-muted-foreground",
          )}
        >
          {properties?.type || "未设置"}
        </span>
      </div>

      {/* 画风 */}
      <div className="flex items-center gap-1.5 text-sm">
        <Palette className="h-3.5 w-3.5 text-primary/70" />
        <span className="text-muted-foreground text-xs">画风</span>
        <span
          className={cn(
            "px-2 py-0.5 rounded-md text-xs font-medium",
            project?.artStyle
              ? "bg-primary/10 text-primary"
              : "bg-muted/50 text-muted-foreground",
          )}
        >
          {artStyleName}
        </span>
      </div>

      {/* 画面比例 */}
      <div className="flex items-center gap-1.5 text-sm">
        <Monitor className="h-3.5 w-3.5 text-primary/70" />
        <span className="text-muted-foreground text-xs">比例</span>
        <span
          className={cn(
            "px-2 py-0.5 rounded-md text-xs font-medium",
            properties?.aspectRatio
              ? "bg-primary/10 text-primary"
              : "bg-muted/50 text-muted-foreground",
          )}
        >
          {properties?.aspectRatio || "未设置"}
        </span>
      </div>

      {/* 跳转提示 */}
      <div className="ml-auto flex items-center gap-1 text-xs text-muted-foreground group-hover:text-primary transition-colors">
        修改设置
        <ChevronRight className="h-3.5 w-3.5" />
      </div>
    </button>
  );
}
