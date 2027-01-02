"use client";

import { useEffect, useMemo, useState } from "react";
import { RefreshCw } from "lucide-react";
import { MainContentFrame } from "@/components/dashboard/main-content-frame";
import { Button } from "@/components/ui/button";
import { cockpitApi, type Target } from "@/lib/api/season-cockpit";
import { useProject } from "./project-context";
import { PulseBar } from "./_components/cockpit/pulse";
import { CastWall, Exceptions } from "./_components/cockpit/exceptions";
import { AuditPanel, EvidenceExport } from "./_components/cockpit/audit";
import { CompliancePanel, BatchPanel } from "./_components/cockpit/compliance";
import { Repair } from "./_components/cockpit/repair";
import { Promotion } from "./_components/cockpit/promotion";
import { actions, panel, problem } from "./_components/cockpit/shared";

function useRead<T>(load: (signal: AbortSignal) => Promise<T>, revision: number) {
  const [state, setState] = useState<{ data?: T; error?: string; revision: number }>({ revision: -1 });
  useEffect(() => {
    const ctl = new AbortController();
    load(ctl.signal)
      .then((data) => {
        if (!ctl.signal.aborted) {
          setState({ data, revision });
        }
      })
      .catch((error) => {
        if (!ctl.signal.aborted) {
          setState({ error: problem(error), revision });
        }
      });
    return () => ctl.abort();
  }, [load, revision]);
  return { ...state, loading: state.revision !== revision };
}

const tabs = ["跨集异常", "角色对照墙", "合规复核", "批量签署", "盲审与审计", "Orca 取证"] as const;
function Cockpit({ id, name }: { id: number; name: string }) {
  const api = useMemo(() => cockpitApi(id), [id]);
  const [revision, setRevision] = useState(0);
  const [tab, setTab] = useState<(typeof tabs)[number]>("跨集异常");
  const [episode, setEpisode] = useState("all");
  const [target, setTarget] = useState<Target>();
  const [promotion, setPromotion] = useState(false);
  const pulse = useRead(api.pulse, revision);
  const findings = useRead(api.exceptions, revision);
  const wall = useRead(api.wall, revision);
  const audit = useRead(api.audit, revision);
  const compliance = useRead(api.compliance, revision);
  const decisions = useRead(api.pending, revision);
  function refresh() {
    setRevision((n) => n + 1);
  }
  const resources = {
    全季脉冲: pulse,
    跨集异常: findings,
    角色对照墙: wall,
    合规复核: compliance,
    盲审与审计: audit,
    批量签署: decisions,
  };
  const loading = Object.values(resources).some((s) => s.loading);
  const episodes = pulse.data?.episodes;
  return (
    <MainContentFrame contentClassName="flex min-w-0 flex-col gap-4">
      <header className={actions}>
        <div className="min-w-0 flex-1">
          <p className="truncate text-sm text-muted-foreground">{name}</p>
          <h1 className="text-2xl font-semibold tracking-tight">总导演异常指挥舱</h1>
        </div>
        <Button variant="outline" onClick={refresh} disabled={loading}>
          <RefreshCw />
          刷新
        </Button>
      </header>
      {Object.entries(resources).map(
        ([label, state]) =>
          state.error && (
            <p key={label} role="alert" className="text-sm text-destructive">
              {label} · {state.error}
            </p>
          ),
      )}
      {loading && <p role="status">正在同步全季数据…</p>}
      {compliance.data?.csoVetoActive && (
        <strong role="alert" className="text-destructive">
          BioFood-CSO 已否决 · 普通签署无法覆盖，已暂停签署和冻结。
        </strong>
      )}
      {pulse.data && (
        <PulseBar
          pulse={pulse.data}
          findings={findings.data}
          audit={audit.data}
          select={(id) => {
            setEpisode(String(id));
            setTab("跨集异常");
          }}
        />
      )}
      <section className={panel} inert={loading}>
        <nav aria-label="指挥舱视图" className="flex gap-2 overflow-x-auto p-1">
          {tabs.map((t) => (
            <Button
              key={t}
              variant={tab === t ? "secondary" : "ghost"}
              aria-pressed={tab === t}
              onClick={(e) => {
                setTab(t);
                e.currentTarget.scrollIntoView({ block: "nearest", inline: "center" });
              }}
            >
              {t}
            </Button>
          ))}
        </nav>
        {tab === "跨集异常" && findings.data && episodes && (
          <Exceptions
            episodes={episodes}
            findings={findings.data}
            repair={setTarget}
            episode={episode}
            select={setEpisode}
            promote={() => setPromotion(true)}
          />
        )}
        {tab === "角色对照墙" && wall.data && episodes && (
          <CastWall episodes={episodes} cast={wall.data} repair={setTarget} />
        )}
        {tab === "合规复核" && compliance.data && (
          <CompliancePanel api={api} data={compliance.data} refresh={refresh} />
        )}
        {tab === "批量签署" && decisions.data && compliance.data && (
          <BatchPanel api={api} data={compliance.data} rows={decisions.data} refresh={refresh} />
        )}
        {tab === "盲审与审计" && audit.data && episodes && (
          <AuditPanel audit={audit.data} episodes={episodes} api={api} refresh={refresh} />
        )}
        {tab === "Orca 取证" && <EvidenceExport api={api} />}
      </section>
      {target && <Repair api={api} target={target} close={() => setTarget(undefined)} refresh={refresh} />}
      {promotion && episodes && (
        <Promotion api={api} episodes={episodes} close={() => setPromotion(false)} refresh={refresh} />
      )}
    </MainContentFrame>
  );
}

export default function ProjectPage() {
  const { project } = useProject();
  return project && <Cockpit key={project.id} id={project.id} name={project.name} />;
}
