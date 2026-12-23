"use client";

import { useMemo, useState, type ReactNode } from "react";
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
  const featured = lanes[lane].filter(({ tab, groupKey }) =>
    primaryTabs[lane].includes(tab.key) || tab.key.startsWith("phase5a-") || groupKey.startsWith("phase5a-"),
  );
  const current = lanes[lane].find(({ tab }) => tab.key === activeTab);
  const selectLane = (next: TriModeLaneKey) => {
    const target = lanes[next].find(({ tab }) => tab.key === primaryTabs[next][0]);
    if (target) {
      onSelectTab(target.tab.key);
    }
  };

  return (
    <div className="flex min-w-0 flex-col gap-4">
      <nav className="flex min-w-0 flex-wrap items-center gap-2 rounded-xl border border-border/30 bg-card/50 p-3 backdrop-blur-sm">
        <div aria-label="总导演三态主航道" className="flex min-w-0 gap-2 overflow-x-auto p-1">
          {TRI_MODE_LANES.map((item) => {
            const Icon = icons[item.key];
            return (
              <Button
                key={item.key}
                variant={lane === item.key ? "secondary" : "ghost"}
                aria-pressed={lane === item.key}
                title={item.description}
                onClick={(event) => {
                  event.currentTarget.scrollIntoView({ block: "nearest", inline: "center" });
                  selectLane(item.key);
                }}
              >
                <Icon />
                {item.label}
                {counts[item.key] > 0 && <Badge variant="outline">{counts[item.key]}</Badge>}
              </Button>
            );
          })}
        </div>
        <Button variant="outline" className="ml-auto" onClick={() => setOpen(true)} aria-expanded={open}>
          <SlidersHorizontal />工程检查器
        </Button>
      </nav>
      <div aria-label="当前工作区" className="flex min-w-0 items-center gap-2 overflow-x-auto p-1">
        {featured.map(({ tab }) => (
          <Button
            key={tab.key}
            aria-pressed={tab.key === activeTab}
            variant={tab.key === activeTab ? "secondary" : "ghost"}
            onClick={(event) => {
              event.currentTarget.scrollIntoView({ block: "nearest", inline: "center" });
              onSelectTab(tab.key);
            }}
          >
            {tab.label}
          </Button>
        ))}
        {current && !featured.includes(current) && <Badge variant="outline">{current.tab.label}</Badge>}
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
