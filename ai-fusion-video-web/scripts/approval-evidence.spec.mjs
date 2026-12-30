import { describe, expect, it } from "vitest";
import { approvalDifference, decisionBody, inboxProof } from "../lib/approval-evidence";

describe("审批证据", () => {
  it("保留零版本和完整摘要，额外字段不能覆盖审批依据", () => {
    const proof = inboxProof({ targetVersion: 0, dependencyDigest: "verified", role: "manager" });
    expect(decisionBody("freezeDelivery", 3, proof, { expectedVersion: 9, dependencyDigest: "stale" }))
      .toEqual({ action: "freezeDelivery", expectedVersion: 3, targetVersion: 0, dependencyDigest: "verified" });
  });

  it("逐项带回各自的决策版本与证据", () => {
    const rows = [1, 2].map(id => decisionBody("APPROVE_AND_LOCK", id, {
      targetVersion: id + 3, dependencyDigest: "proof-" + id,
    }));
    expect(rows[0].dependencyDigest).toBe("proof-1");
    expect(rows[1].targetVersion).toBe(5);
    expect(rows[1].expectedVersion).toBe(2);
  });

  it("显示过期差异，权限错误不提示重试", () => {
    const conflict = { errorCode: "APPROVAL_EVIDENCE_STALE", details: {
      expectedVersion: 2, currentVersion: 3, expectedDigest: "old", currentDigest: "new",
    } };
    const error = new Error("过期", { cause: { response: { data: { data: conflict } } } });
    expect(approvalDifference(error)).toContain("v2 old → v3 new");
    expect(approvalDifference(new Error("无权限"))).toBeNull();
  });
});
