export interface ApprovalEvidence {
  targetVersion: number | null;
  dependencyDigest: string | null;
}

export function decisionBody(action: string, expectedVersion: number, proof: ApprovalEvidence, fields?: object) {
  return { ...fields, action, expectedVersion, targetVersion: proof.targetVersion, dependencyDigest: proof.dependencyDigest };
}

export function inboxProof(evidence: Record<string, unknown>): ApprovalEvidence {
  const { targetVersion, dependencyDigest } = evidence;
  return {
    targetVersion: typeof targetVersion === "number" ? targetVersion : null,
    dependencyDigest: typeof dependencyDigest === "string" ? dependencyDigest : null,
  };
}

export function approvalDifference(error: unknown): string | null {
  const seen = new Set<unknown>();
  let value = error;
  while (value && typeof value === "object" && !seen.has(value)) {
    seen.add(value);
    const data = (value as { response?: { data?: { data?: {
      errorCode?: string;
      details?: { currentVersion?: number; expectedVersion?: number; currentDigest?: string; expectedDigest?: string };
    } } } }).response?.data?.data;
    if (data?.errorCode === "APPROVAL_EVIDENCE_STALE") {
      const d = data.details;
      const before = "v" + (d?.expectedVersion ?? "—") + " " + (d?.expectedDigest?.slice(0, 10) ?? "—");
      const after = "v" + (d?.currentVersion ?? "—") + " " + (d?.currentDigest?.slice(0, 10) ?? "—");
      return "审批依据已变化，" + before + " → " + after + "。请刷新后重新核对。";
    }
    value = value instanceof Error ? value.cause : null;
  }
  return null;
}
