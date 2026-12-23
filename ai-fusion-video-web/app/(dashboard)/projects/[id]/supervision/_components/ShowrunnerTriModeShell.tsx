"use client";

import { useMemo, useState, type ReactNode } from "react";
import { Clapperboard, Compass, Layers, Radar, SlidersHorizontal } from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  SUPERVISION_GROUPS,
  findGroupForTab,
  type SupervisionGroupKey,
  type SupervisionTabKey,
} from "@/lib/supervision-navigation";
import {
  buildTriModeLaneMap,
  TRI_MODE_LANES,
  type TriModeLaneKey,
} from "@/lib/supervision-phase4b-helpers";

interface ShowrunnerTriModeShellProps {
  activeTab: SupervisionTabKey;
  activeGroup: SupervisionGroupKey;
  pendingDecisions: number;
  rerunCount: number;
  onSelectTab: (tab: SupervisionTabKey) => void;
  onSelectGroup: (group: SupervisionGroupKey) => void;
  children: ReactNode;
}

function laneIcon(key: TriModeLaneKey) {
  switch (key) {
    case "cockpit":
      return <Compass className="size-4" />;
    case "screening-craft":
      return <Clapperboard className="size-4" />;
    case "season-flywheel":
      return <Radar className="size-4" />;
  }
}

/**
 * 总导演三态极简主航道壳层 + Agent 运行态深潜检查器：
 * 动态读取 SUPERVISION_GROUPS 全部 groups 与 panels，后续 Phase 4A 面板合并后无需改写壳层代码即可自动归位。
 */
export function ShowrunnerTriModeShell({
  activeTab,
  activeGroup,
  pendingDecisions,
  rerunCount,
  onSelectTab,
  onSelectGroup,
  children,
}: ShowrunnerTriModeShellProps) {
  const [inspectorOpen, setInspectorOpen] = useState(false);

  const laneMap = useMemo(() => buildTriModeLaneMap(SUPERVISION_GROUPS), []);
  const activeLane: TriModeLaneKey = useMemo(() => {
    for (const lane of TRI_MODE_LANES) {
      if (laneMap[lane.key].some((entry) => entry.tab.key === activeTab)) {
        return lane.key;
      }
    }
    return "cockpit";
  }, [activeTab, laneMap]);

  const activeLaneMeta = TRI_MODE_LANES.find((item) => item.key === activeLane) ?? TRI_MODE_LANES[0];
  const activeLaneEntries = laneMap[activeLane];

  const handleLaneClick = (laneKey: TriModeLaneKey) => {
    const entries = laneMap[laneKey];
    if (entries.length === 0) {
      return;
    }
    if (laneKey === "cockpit") {
      const preferred =
        entries.find((e) => e.tab.key === "phase4b-executive-directives")
        ?? entries.find((e) => e.tab.key === "decisions")
        ?? entries[0];
      onSelectTab(preferred.tab.key);
      return;
    }
    if (laneKey === "screening-craft") {
      const preferred =
        entries.find((e) => e.tab.key === "screening-autonomy")
        ?? entries[0];
      onSelectTab(preferred.tab.key);
      return;
    }
    const preferred =
      entries.find((e) => e.tab.key === "season-dag")
      ?? entries.find((e) => e.tab.key === "phase4b-workbench-drift")
      ?? entries[0];
    onSelectTab(preferred.tab.key);
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-2 rounded-xl border border-border/30 bg-card/50 p-2 backdrop-blur-sm">
        <div role="tablist" aria-label="总导演三态主航道" className="flex flex-wrap items-center gap-2">
          {TRI_MODE_LANES.map((lane) => {
            const selected = lane.key === activeLane;
            const count = laneMap[lane.key].length;
            const badgeCount =
              lane.key === "cockpit"
                ? pendingDecisions
                : lane.key === "screening-craft"
                  ? rerunCount
                  : 0;
            return (
              <button
                key={lane.key}
                type="button"
                role="tab"
                aria-selected={selected}
                onClick={() => handleLaneClick(lane.key)}
                className={
                  selected
                    ? "inline-flex h-9 items-center gap-2 rounded-lg bg-primary px-3.5 text-sm font-medium text-primary-foreground shadow-sm transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2"
                    : "inline-flex h-9 items-center gap-2 rounded-lg px-3.5 text-sm font-medium text-muted-foreground transition-colors hover:bg-muted/60 hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2"
                }
              >
                {laneIcon(lane.key)}
                <span>{lane.label}</span>
                <span className={selected ? "text-xs text-primary-foreground/80" : "text-xs text-muted-foreground/70"}>
                  {count}
                </span>
                {badgeCount > 0 && (
                  <Badge variant={selected ? "secondary" : "destructive"}>{badgeCount}</Badge>
                )}
              </button>
            );
          })}
        </div>

        <div className="ml-auto flex items-center gap-2">
          <Button
            variant={inspectorOpen ? "secondary" : "outline"}
            onClick={() => setInspectorOpen((prev) => !prev)}
            aria-expanded={inspectorOpen}
          >
            <SlidersHorizontal className="size-4" />
            Agent 运行态深潜检查器
          </Button>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2 rounded-lg border border-border/20 bg-background/70 px-3 py-2">
        <span className="mr-1 text-xs text-muted-foreground">{activeLaneMeta.shortLabel}视图：</span>
        {activeLaneEntries.map((entry) => {
          const isCurrent = entry.tab.key === activeTab;
          return (
            <button
              key={entry.tab.key}
              type="button"
              aria-pressed={isCurrent}
              onClick={() => onSelectTab(entry.tab.key)}
              className={
                isCurrent
                  ? "inline-flex h-8 items-center gap-1.5 rounded-lg border border-primary/40 bg-primary/10 px-3 text-xs font-medium text-primary transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-1"
                  : "inline-flex h-8 items-center gap-1.5 rounded-lg px-3 text-xs text-muted-foreground transition-colors hover:bg-muted/60 hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-1"
              }
            >
              <span>{entry.tab.label}</span>
            </button>
          );
        })}
      </div>

      {inspectorOpen && (
        <aside
          aria-label="Agent 运行态深潜检查器"
          className="rounded-xl border border-border/40 bg-popover/80 p-4 shadow-xl backdrop-blur-xl"
        >
          <div className="flex flex-wrap items-center justify-between gap-2 pb-3">
            <div className="flex items-center gap-2 text-sm font-semibold">
              <Layers className="size-4 text-primary" />
              <span>完整分组矩阵切换器</span>
              <Badge variant="outline">
                {SUPERVISION_GROUPS.length} 组 · {SUPERVISION_GROUPS.reduce((sum, g) => sum + g.tabs.length, 0)} 面板
              </Badge>
            </div>
            <span className="text-xs text-muted-foreground">
              当前分组：{SUPERVISION_GROUPS.find((g) => g.key === activeGroup)?.label ?? activeGroup}
            </span>
          </div>
          <div className="grid gap-3 md:grid-cols-2 lg:grid-cols-3">
            {SUPERVISION_GROUPS.map((group) => {
              const isGroupActive = group.key === findGroupForTab(activeTab);
              return (
                <div
                  key={group.key}
                  className={
                    isGroupActive
                      ? "rounded-lg border border-primary/40 bg-background/70 p-3"
                      : "rounded-lg border border-border/20 bg-background/70 p-3"
                  }
                >
                  <button
                    type="button"
                    onClick={() => onSelectGroup(group.key)}
                    className="flex w-full items-center justify-between text-left text-xs font-semibold hover:text-primary"
                  >
                    <span>{group.label}</span>
                    <Badge variant="secondary">{group.tabs.length}</Badge>
                  </button>
                  <p className="mt-1 text-xs text-muted-foreground">{group.description}</p>
                  <div className="mt-2 flex flex-wrap gap-1.5">
                    {group.tabs.map((tab) => {
                      const isTabActive = tab.key === activeTab;
                      return (
                        <button
                          key={tab.key}
                          type="button"
                          onClick={() => onSelectTab(tab.key)}
                          className={
                            isTabActive
                              ? "rounded-md bg-primary px-2 py-1 text-xs font-medium text-primary-foreground"
                              : "rounded-md border border-border/30 px-2 py-1 text-xs text-muted-foreground hover:bg-muted/60 hover:text-foreground"
                          }
                        >
                          {tab.label}
                        </button>
                      );
                    })}
                  </div>
                </div>
              );
            })}
          </div>
        </aside>
      )}

      {children}
    </div>
  );
}
