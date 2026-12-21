import { Badge } from "@/components/ui/badge";
import type { GovernanceState } from "@/lib/api/supervision";

export const GOVERNANCE_STATE_META: Record<
  GovernanceState,
  { label: string; variant: "default" | "secondary" | "destructive" | "outline" }
> = {
  DRAFT: { label: "草稿", variant: "outline" },
  IN_REVIEW: { label: "待人工审片", variant: "secondary" },
  PRECHECK_FAILED: { label: "预检拦截", variant: "destructive" },
  APPROVED: { label: "已通过", variant: "default" },
  LOCKED: { label: "已锁稿", variant: "default" },
  REJECTED: { label: "已打回", variant: "destructive" },
  DIRTY: { label: "血缘标脏", variant: "destructive" },
};

export const TARGET_KIND_LABELS: Record<string, string> = {
  script: "总剧本",
  scriptEpisode: "剧本分集",
  scriptScene: "剧本场次",
  asset: "主资产",
  assetItem: "子资产",
  storyboard: "总分镜",
  storyboardEpisode: "分镜分集",
  storyboardScene: "分镜场次",
  shot: "分镜镜头",
};

export const DECISION_STATUS_META: Record<
  string,
  { label: string; variant: "default" | "secondary" | "destructive" | "outline" }
> = {
  PENDING: { label: "待裁决", variant: "secondary" },
  APPROVED_LOCKED: { label: "已批准锁稿", variant: "default" },
  REJECTED: { label: "已打回整改", variant: "destructive" },
  OVERRIDE_GRANTED: { label: "已签发覆写授权", variant: "default" },
  BUDGET_APPROVED: { label: "已批准提额", variant: "default" },
  CANCELLED: { label: "已取消", variant: "outline" },
};

export const DECISION_CATEGORY_LABELS: Record<string, string> = {
  SYNOPSIS: "故事梗概锁稿",
  EPISODE_SCRIPT: "单集剧本锁稿",
  ASSET_LOOKDEV: "角色/场景定妆基准图",
  EPISODE_CUT: "整集粗剪/成片定稿",
  REWORK_LIMIT: "连续返修超限升级",
  LOCKED_OVERRIDE: "打破上游锁稿覆写申请",
  BUDGET_EXCEEDED: "算力预算超限审批",
};

export function GovernanceStateBadge({ state }: { state: GovernanceState }) {
  const meta = GOVERNANCE_STATE_META[state] ?? { label: state, variant: "outline" as const };
  return <Badge variant={meta.variant}>{meta.label}</Badge>;
}

export function DecisionStatusBadge({ status }: { status: string }) {
  const meta = DECISION_STATUS_META[status] ?? { label: status, variant: "outline" as const };
  return <Badge variant={meta.variant}>{meta.label}</Badge>;
}

export function formatTargetLabel(targetKind: string | null, targetId: number | null) {
  if (!targetKind || targetId == null) {
    return "项目级";
  }
  const kindLabel = TARGET_KIND_LABELS[targetKind] ?? targetKind;
  return `${kindLabel} #${targetId}`;
}

export function formatDateTime(value: string | null | undefined) {
  if (!value) {
    return "—";
  }
  const parsed = new Date(value);
  if (Number.isNaN(parsed.getTime())) {
    return value;
  }
  return parsed.toLocaleString("zh-CN", {
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  });
}
