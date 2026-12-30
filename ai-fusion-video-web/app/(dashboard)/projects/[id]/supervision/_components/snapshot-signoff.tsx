import { useState } from "react";
import { Button } from "@/components/ui/button";
import { http } from "@/lib/api/client";
import { approvalDifference } from "@/lib/approval-evidence";
import { directorApi, type DecisionLink } from "@/lib/api/supervision-director";
import { toastApiError } from "@/lib/api/toast-api-error";

interface Signature {
  snapshotDigest: string;
  complianceRulePackSha: string;
  artifactDigest: string;
  roleCode: string | null;
  domainCode: string;
  status: string;
}

export function SnapshotSignoff({ project, row, compliance, reload, manage }: {
  project: number;
  row: DecisionLink;
  compliance: boolean;
  reload: () => Promise<void>;
  manage: boolean;
}) {
  const [view, setView] = useState<Signature>();
  const [busy, setBusy] = useState(false);
  const root = `/api/supervision/projects/${project}`;
  const url = root + "/delivery-snapshots/" + row.targetId;
  async function act(decision?: string) {
    setBusy(true);
    try {
      if (!decision) {
        const result = await http.get<never, { data: Signature }>(url);
        setView(result.data);
        return;
      }
      if (compliance && view) {
        const { snapshotDigest, complianceRulePackSha, artifactDigest, roleCode, domainCode } = view;
        await http.post(url + "/compliance-signoff", { snapshotDigest, complianceRulePackSha, artifactDigest,
          roleCode, domainCode, decision });
      } else if (manage && decision === "SIGN") {
        await http.post(root + "/delivery/" + row.evidence?.episodeId + "/sign",
          { deliverySnapshotId: row.targetId, snapshotDigest: row.dependencyDigest });
      }
      await reload();
    } catch (error) {
      toastApiError(error, "请核对签署权限及快照版本");
    } finally {
      setBusy(false);
    }
  }
  return <div className="flex min-w-0 flex-col gap-2 break-all">
    <Button disabled={busy} variant="outline" onClick={() => act()}>核对快照</Button>
    {view && <>
      <p>{view.status} · 快照 {view.snapshotDigest}</p>
      <p>交付素材 {view.artifactDigest}</p>
      {view.snapshotDigest !== row.dependencyDigest ? <p>版本已变化，请刷新。</p> : compliance ?
        <div className="flex flex-wrap items-center gap-2">
          <span>{view.roleCode} · {view.domainCode}</span>
          <Button variant="outline" disabled={busy} onClick={() => act("APPROVE")}>合规签署</Button>
          <Button variant="destructive" disabled={busy} onClick={() => {
            if (window.confirm("否决后本次快照失效，确认否决？")) {
              void act("VETO");
            }
          }}>否决</Button>
        </div> : manage && <Button disabled={busy} onClick={() => act("SIGN")}>签署交付快照</Button>}
    </>}
  </div>;
}

export function FreezeDelivery({ project, episode, pending, reload }: {
  project: number;
  episode: number;
  pending?: DecisionLink;
  reload: () => Promise<void>;
}) {
  const [busy, setBusy] = useState(false);
  const [snapshot, setSnapshot] = useState<{ episode: number; digest: string }>();
  const [error, setError] = useState<string | null>(null);
  async function submit() {
    setBusy(true);
    setError(null);
    try {
      const api = directorApi(project);
      if (pending?.decisionId != null && pending.decisionVersion != null && !error) {
        const result = await api.decide(pending.decisionId, pending.decisionVersion, "freezeDelivery", pending);
        if (result.evidence.snapshotDigest) {
          setSnapshot({ episode, digest: result.evidence.snapshotDigest });
        }
      } else {
        await api.requestFreeze(episode);
      }
      await reload();
    } catch (failure) {
      const diff = approvalDifference(failure);
      if (diff) {
        setError(diff);
      } else {
        toastApiError(failure, "冻结失败，请核对分集与交付条件");
      }
    } finally {
      setBusy(false);
    }
  }
  return <section className="flex min-w-0 flex-col gap-2 rounded-xl border border-border/30 bg-card p-4">
    <h2 className="font-semibold">分集 #{episode} · 交付版本</h2>
    {pending && <p className="break-all text-sm">待冻结 v{pending.targetVersion} · {pending.dependencyDigest}</p>}
    {snapshot?.episode === episode && <p role="status" className="break-all text-sm">
      已冻结 · {snapshot.digest}。请在签署交付快照中核对并签收。
    </p>}
    {error && <p role="alert">{error}</p>}
    <Button className="self-start" disabled={busy} onClick={submit}>
      {busy ? "处理中…" : error ? "刷新审批依据" : pending ? "确认冻结交付版本" : "冻结交付版本"}
    </Button>
  </section>;
}
