"use client";

import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { toastApiError } from "@/lib/api/toast-api-error";
import { directorApi, type Group, type Member, type SignResult } from "@/lib/api/supervision-director";
import { currentGroups, mergeResults } from "@/lib/supervision-director";
import type { PanelProps } from "./director-panels";

function Evidence({ shot }: { shot: Member | null }) {
  return shot ? <span title={shot.dependencyDigest}>
    {shot.shotNumber} · v{shot.targetVersion} · {shot.dependencyDigest.slice(0, 12)} · {shot.lockState}
  </span> : <span>片源不可用</span>;
}

export function GroupedSignOff({ projectId, data, reload, query }: PanelProps) {
  const [chosen, setChosen] = useState<Group[]>([]);
  const [results, setResults] = useState<SignResult[]>([]);
  const [busy, setBusy] = useState(false);
  const selected = useRef<HTMLDetailsElement>(null);
  const groups = currentGroups(data.review?.groups ?? [], results);
  const available = chosen.filter(group => groups.some(current => current.groupKey === group.groupKey));
  const focused = groups.find(group => (!query.has("group") || query.get("group") === group.groupKey)
    && (query.has("targetId") ? group.shots.some(s => String(s.targetId) === query.get("targetId")
      && (!query.has("targetKind") || query.get("targetKind") === "shot")
      && (!query.has("targetVersion") || String(s.targetVersion) === query.get("targetVersion"))) : query.has("group")));
  useEffect(() => {
    selected.current?.focus();
  }, [focused?.groupKey]);
  async function sign() {
    setBusy(true);
    try {
      const updates = await directorApi(projectId).sign(available);
      setResults(previous => mergeResults(previous, updates));
      setChosen([]);
      await reload();
    } catch (error) {
      toastApiError(error, "签收未完成，请刷新核对结果");
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="flex flex-col gap-3 rounded-xl border border-border/30 bg-card p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="font-semibold">共依赖签收 · {groups.length} 组待签</h2>
        {data.overview.canManage && <Button disabled={busy || !available.length} onClick={sign}>
          {busy ? "签收中…" : `签收并锁定 ${available.length} 组`}
        </Button>}
      </div>
      {query.has("group") && !query.has("sessionId") && !query.has("decisionId") && !focused && !results.length &&
        <p role="status" className="text-sm">该组已处理或版本已变化，请核对当前片源。</p>}
      <div aria-live="polite" className="flex min-w-0 flex-col gap-2 text-sm">
        {results.map(result => result.status === "SIGNED"
          ? <p key={result.groupKey}>已签收 · {result.shots.map(s => s.shotNumber).join("、")}</p>
          : <details key={result.groupKey} open className="rounded-lg border border-destructive p-3">
            <summary className="cursor-pointer rounded-lg text-destructive focus-visible:ring-2 focus-visible:ring-ring">
              冲突重开 · {result.groupKey.slice(0, 12)} · 请重新核对后勾选
            </summary>
            {result.conflicts.map((diff, i) => <div key={i} className="flex flex-wrap gap-2 py-2">
              <span>签收前 <Evidence shot={diff.expected} /></span>
              <span>当前 <Evidence shot={diff.current} /></span>
            </div>)}
          </details>)}
      </div>
      {groups.map(group => {
        const checked = chosen.some(item => item.groupKey === group.groupKey);
        return <details key={group.groupKey} className="rounded-lg border border-border/20 bg-background/70 p-3 text-sm focus-visible:ring-2 focus-visible:ring-ring"
          open={focused === group || undefined} ref={focused === group ? selected : null} tabIndex={-1}>
          <summary className="cursor-pointer rounded-lg focus-visible:ring-2 focus-visible:ring-ring">
            {focused === group && "当前目标 · "}{checked && "已选 · "}依赖组 {group.groupKey.slice(0, 12)} · {group.shots.length} 镜
          </summary>
          <ul className="flex flex-col gap-2 py-3">
            {group.shots.map(s => <li key={s.targetId}><Evidence shot={s} /></li>)}
          </ul>
          {data.overview.canManage && <label className="flex items-center gap-2">
            <input type="checkbox" checked={checked} disabled={busy}
              className="size-4 accent-primary focus-visible:ring-2 focus-visible:ring-ring"
              onChange={() => setChosen(checked ? chosen.filter(c => c.groupKey !== group.groupKey) : [...chosen, group])} />
            确认本组片源和版本
          </label>}
        </details>;
      })}
    </section>
  );
}
