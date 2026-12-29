import { useState } from "react";
import { Button } from "@/components/ui/button";
import { http } from "@/lib/api/client";
import type { DecisionLink } from "@/lib/api/supervision-director";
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
