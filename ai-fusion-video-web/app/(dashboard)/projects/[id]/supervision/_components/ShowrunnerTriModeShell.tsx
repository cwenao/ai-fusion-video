"use client";

import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { Clapperboard, Compass, Radar, SlidersHorizontal } from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "@/components/ui/sheet";
import {
  SUPERVISION_GROUPS,
  type SupervisionGroupKey,
  type SupervisionTabKey,
} from "@/lib/supervision-navigation";
import {
  buildTriModeLaneMap,
  classifyTabToTriModeLane,
  primaryTabs,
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

const icons = {
  "inbox-directives": Compass,
  "screening-craft": Clapperboard,
  "season-radar": Radar,
};

export function ShowrunnerTriModeShell({
  activeTab, activeGroup, pendingDecisions, rerunCount, onSelectTab, onSelectGroup, children,
}: ShowrunnerTriModeShellProps) {
  const [open, setOpen] = useState(false);
  const lanes = useMemo(() => buildTriModeLaneMap(SUPERVISION_GROUPS), []);
  const lane = classifyTabToTriModeLane(activeTab, activeGroup);
  const counts = { "inbox-directives": pendingDecisions, "screening-craft": rerunCount, "season-radar": 0 };
  const featured = lanes[lane].filter(({ tab }) => primaryTabs[lane].includes(tab.key));
  const current = lanes[lane].find(({ tab }) => tab.key === activeTab);
  const laneBar = useRef<HTMLDivElement>(null);
  const workspaceBar = useRef<HTMLDivElement>(null);

  useEffect(() => {
    // 从检查器或另一条航道切换时也要显示当前项，只移动各自的水平滚动区。
    for (const bar of [laneBar.current, workspaceBar.current]) {
      const selected = bar?.querySelector('[aria-pressed="true"], [aria-current="page"]');
      if (bar && selected) {
        const bounds = bar.getBoundingClientRect();
        const item = selected.getBoundingClientRect();
        bar.scrollBy({ left: item.left + item.width / 2 - bounds.left - bounds.width / 2 });
      }
    }
  }, [activeTab, lane]);

  const selectLane = (next: TriModeLaneKey) => {
    const target = lanes[next].find(({ tab }) => tab.key === primaryTabs[next][0]);
    if (target) {
      onSelectTab(target.tab.key);
    }
  };

  return (
    <div className="flex min-w-0 flex-col gap-4">
      <nav className="flex min-w-0 flex-wrap items-center justify-center gap-2 rounded-xl border border-border/30 bg-card/50 p-3 backdrop-blur-sm lg:justify-start">
        <div
          ref={laneBar}
          aria-label="总导演三态主航道"
          className="flex min-w-0 scroll-px-1 gap-2 overflow-x-auto p-1 max-lg:basis-full"
        >
          {TRI_MODE_LANES.map((item) => {
            const Icon = icons[item.key];
            return (
              <Button
                key={item.key}
                className="shrink-0"
                variant={lane === item.key ? "secondary" : "ghost"}
                aria-pressed={lane === item.key}
                title={item.description}
                onClick={() => selectLane(item.key)}
              >
                <Icon />
                {item.label}
                {counts[item.key] > 0 && <Badge variant="outline">{counts[item.key]}</Badge>}
              </Button>
            );
          })}
        </div>
        <Button variant="outline" className="lg:ml-auto" onClick={() => setOpen(true)} aria-expanded={open}>
          <SlidersHorizontal />工程检查器
        </Button>
      </nav>
      <div
        ref={workspaceBar}
        aria-label="当前工作区"
        className="flex min-w-0 scroll-px-1 items-center gap-2 overflow-x-auto p-1"
      >
        {featured.map(({ tab }) => (
          <Button
            key={tab.key}
            className="shrink-0"
            aria-pressed={tab.key === activeTab}
            variant={tab.key === activeTab ? "secondary" : "ghost"}
            onClick={() => onSelectTab(tab.key)}
          >
            {tab.label}
          </Button>
        ))}
        {current && !featured.includes(current) && <Badge variant="outline" aria-current="page">{current.tab.label}</Badge>}
      </div>
      <Sheet open={open} onOpenChange={setOpen}>
        <SheetContent className="overflow-y-auto">
          <SheetHeader>
            <SheetTitle>Agent 运行态深潜检查器</SheetTitle>
            <SheetDescription>按工序查看配置、诊断和执行记录</SheetDescription>
          </SheetHeader>
          <div className="flex min-w-0 flex-col gap-4 p-4">
            {SUPERVISION_GROUPS.map((group) => (
              <section key={group.key} className="flex min-w-0 flex-col gap-2">
                <h3 className="text-sm font-semibold">{group.label}</h3>
                {group.tabs.map((tab) => (
                  <Button
                    key={tab.key}
                    className="w-full justify-start"
                    variant={tab.key === activeTab ? "secondary" : "ghost"}
                    aria-pressed={tab.key === activeTab}
                    onClick={() => {
                      onSelectGroup(group.key);
                      onSelectTab(tab.key);
                      setOpen(false);
                    }}
                  >
                    {tab.label}
                  </Button>
                ))}
              </section>
            ))}
          </div>
        </SheetContent>
      </Sheet>
      {children}
    </div>
  );
}
