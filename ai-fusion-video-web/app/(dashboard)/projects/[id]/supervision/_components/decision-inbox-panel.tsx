"use client";

import { useState } from "react";
import {
  CheckCircle2,
  KeyRound,
  Plus,
  RefreshCw,
  ShieldAlert,
  Wallet,
  XCircle,
} from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import {
  supervisionApi,
  type DecisionView,
} from "@/lib/api/supervision";
import { toastApiError } from "@/lib/api/toast-api-error";
import {
  DECISION_CATEGORY_LABELS,
  DecisionStatusBadge,
  formatDateTime,
  formatTargetLabel,
} from "./supervision-badges";

interface Props {
  projectId: number;
  decisions: DecisionView[];
  loading: boolean;
  onRefresh: () => Promise<void>;
}

const STATUS_OPTIONS = [
  { value: "ALL", label: "全部状态" },
  { value: "PENDING", label: "待裁决" },
  { value: "APPROVED_LOCKED", label: "已批准锁稿" },
  { value: "REJECTED", label: "已打回" },
  { value: "OVERRIDE_GRANTED", label: "已签发覆写授权" },
  { value: "BUDGET_APPROVED", label: "已批准提额" },
];

const TYPE_OPTIONS = [
  { value: "ALL", label: "全部类型" },
  { value: "MILESTONE_LOCK", label: "里程碑锁稿" },
  { value: "EXCEPTION_ESCALATION", label: "异常升级裁决" },
];

const CATEGORY_CREATE_OPTIONS = [
  { value: "SYNOPSIS", label: "故事梗概锁稿" },
  { value: "EPISODE_SCRIPT", label: "单集剧本锁稿" },
  { value: "ASSET_LOOKDEV", label: "角色/场景定妆基准图" },
  { value: "EPISODE_CUT", label: "整集粗剪/成片定稿" },
  { value: "LOCKED_OVERRIDE", label: "打破上游锁稿覆写申请" },
  { value: "REWORK_LIMIT", label: "连续返修超限升级" },
  { value: "BUDGET_EXCEEDED", label: "算力预算超限审批" },
];

const TARGET_KIND_OPTIONS = [
  { value: "NONE", label: "不绑定具体目标" },
  { value: "script", label: "总剧本" },
  { value: "scriptEpisode", label: "剧本分集" },
  { value: "scriptScene", label: "剧本场次" },
  { value: "asset", label: "主资产" },
  { value: "assetItem", label: "子资产" },
  { value: "storyboardEpisode", label: "分镜分集" },
  { value: "shot", label: "分镜镜头" },
];

export function DecisionInboxPanel({ projectId, decisions, loading, onRefresh }: Props) {
  const [statusFilter, setStatusFilter] = useState("ALL");
  const [typeFilter, setTypeFilter] = useState("ALL");
  const [notesById, setNotesById] = useState<Record<number, string>>({});
  const [budgetUnitsById, setBudgetUnitsById] = useState<Record<number, string>>({});
  const [actingId, setActingId] = useState<number | null>(null);

  const [showCreate, setShowCreate] = useState(false);
  const [newCategory, setNewCategory] = useState("SYNOPSIS");
  const [newTitle, setNewTitle] = useState("");
  const [newSummary, setNewSummary] = useState("");
  const [newTargetKind, setNewTargetKind] = useState("NONE");
  const [newTargetId, setNewTargetId] = useState("");
  const [creating, setCreating] = useState(false);

  const filtered = decisions.filter((item) => {
    if (statusFilter !== "ALL" && item.status !== statusFilter) {
      return false;
    }
    if (typeFilter !== "ALL" && item.decisionType !== typeFilter) {
      return false;
    }
    return true;
  });

  const handleCreate = async () => {
    if (!newTitle.trim()) {
      toast.error("请填写决策事项标题");
      return;
    }
    const isException =
      newCategory === "REWORK_LIMIT" ||
      newCategory === "LOCKED_OVERRIDE" ||
      newCategory === "BUDGET_EXCEEDED";
    const parsedTargetId = newTargetId.trim() ? Number(newTargetId.trim()) : undefined;
    if (newTargetKind !== "NONE" && (!parsedTargetId || Number.isNaN(parsedTargetId))) {
      toast.error("请输入有效的目标数字 ID");
      return;
    }
    try {
      setCreating(true);
      await supervisionApi.submitDecision(projectId, {
        decisionType: isException ? "EXCEPTION_ESCALATION" : "MILESTONE_LOCK",
        category: newCategory,
        title: newTitle.trim(),
        summary: newSummary.trim() || undefined,
        targetKind: newTargetKind === "NONE" ? undefined : newTargetKind,
        targetId: newTargetKind === "NONE" ? undefined : parsedTargetId,
      });
      toast.success("已提交至人类监督决策台");
      setNewTitle("");
      setNewSummary("");
      setNewTargetId("");
      setShowCreate(false);
      await onRefresh();
    } catch (error) {
      toastApiError(error, "提交决策事项失败");
    } finally {
      setCreating(false);
    }
  };

  const executeAction = async (
    item: DecisionView,
    action:
      | "APPROVE_AND_LOCK"
      | "REJECT_WITH_INSTRUCTIONS"
      | "GRANT_OVERRIDE"
      | "UNLOCK"
      | "APPROVE_BUDGET_TOPUP",
  ) => {
    const note = notesById[item.id]?.trim() || undefined;
    const rawUnits = budgetUnitsById[item.id]?.trim();
    const approvedBudgetUnits = rawUnits ? Number(rawUnits) : item.requestedBudgetUnits ?? 500;
    try {
      setActingId(item.id);
      const updated = await supervisionApi.decide(projectId, item.id, {
        action,
        note,
        grantMode: action === "UNLOCK" ? "UNLOCK" : "SINGLE_USE",
        approvedBudgetUnits: action === "APPROVE_BUDGET_TOPUP" ? approvedBudgetUnits : undefined,
        expectedVersion: item.version,
      });
      if (updated.overrideToken) {
        toast.success(`裁决已生效，已签发覆写令牌：${updated.overrideToken}`);
      } else {
        toast.success("裁决动作已执行并联动更新状态");
      }
      await onRefresh();
    } catch (error) {
      toastApiError(error, "执行决策裁决失败");
    } finally {
      setActingId(null);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-2 rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm">
        <Select
          value={statusFilter}
          items={STATUS_OPTIONS}
          onValueChange={(value) => {
            if (value) {
              setStatusFilter(value);
            }
          }}
        >
          <SelectTrigger className="w-40">
            <SelectValue placeholder="按状态筛选" />
          </SelectTrigger>
          <SelectContent>
            <SelectGroup>
              {STATUS_OPTIONS.map((option) => (
                <SelectItem key={option.value} value={option.value}>
                  {option.label}
                </SelectItem>
              ))}
            </SelectGroup>
          </SelectContent>
        </Select>

        <Select
          value={typeFilter}
          items={TYPE_OPTIONS}
          onValueChange={(value) => {
            if (value) {
              setTypeFilter(value);
            }
          }}
        >
          <SelectTrigger className="w-40">
            <SelectValue placeholder="按类型筛选" />
          </SelectTrigger>
          <SelectContent>
            <SelectGroup>
              {TYPE_OPTIONS.map((option) => (
                <SelectItem key={option.value} value={option.value}>
                  {option.label}
                </SelectItem>
              ))}
            </SelectGroup>
          </SelectContent>
        </Select>

        <div className="ml-auto flex items-center gap-2">
          <Button variant="outline" onClick={onRefresh} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新
          </Button>
          <Button onClick={() => setShowCreate((prev) => !prev)}>
            <Plus className="size-4" />
            发起里程碑/例外单
          </Button>
        </div>
      </div>

      {showCreate && (
        <div className="rounded-xl border border-border/30 bg-card p-5 space-y-4">
          <h3 className="text-base font-semibold">发起新的监督决策事项</h3>
          <div className="grid gap-4 md:grid-cols-3 p-1">
            <div className="flex flex-col gap-2 min-w-0">
              <Label>决策细类</Label>
              <Select
                value={newCategory}
                items={CATEGORY_CREATE_OPTIONS}
                onValueChange={(value) => {
                  if (value) {
                    setNewCategory(value);
                  }
                }}
              >
                <SelectTrigger className="w-full">
                  <SelectValue placeholder="选择决策细类" />
                </SelectTrigger>
                <SelectContent>
                  <SelectGroup>
                    {CATEGORY_CREATE_OPTIONS.map((option) => (
                      <SelectItem key={option.value} value={option.value}>
                        {option.label}
                      </SelectItem>
                    ))}
                  </SelectGroup>
                </SelectContent>
              </Select>
            </div>
            <div className="flex flex-col gap-2 min-w-0">
              <Label>关联对象类型</Label>
              <Select
                value={newTargetKind}
                items={TARGET_KIND_OPTIONS}
                onValueChange={(value) => {
                  if (value) {
                    setNewTargetKind(value);
                  }
                }}
              >
                <SelectTrigger className="w-full">
                  <SelectValue placeholder="选择对象类型" />
                </SelectTrigger>
                <SelectContent>
                  <SelectGroup>
                    {TARGET_KIND_OPTIONS.map((option) => (
                      <SelectItem key={option.value} value={option.value}>
                        {option.label}
                      </SelectItem>
                    ))}
                  </SelectGroup>
                </SelectContent>
              </Select>
            </div>
            <div className="flex flex-col gap-2 min-w-0">
              <Label htmlFor="decision-target-id">关联目标 ID</Label>
              <Input
                id="decision-target-id"
                value={newTargetId}
                disabled={newTargetKind === "NONE"}
                onChange={(event) => setNewTargetId(event.target.value)}
                placeholder="例如：101"
              />
            </div>
          </div>
          <div className="grid gap-4 p-1">
            <div className="flex flex-col gap-2 min-w-0">
              <Label htmlFor="decision-title">事项标题</Label>
              <Input
                id="decision-title"
                value={newTitle}
                onChange={(event) => setNewTitle(event.target.value)}
                placeholder="例如：第 1 集剧本定稿锁稿 / 主角定妆基准图拍板"
              />
            </div>
            <div className="flex flex-col gap-2 min-w-0">
              <Label htmlFor="decision-summary">背景摘要与说明</Label>
              <Textarea
                id="decision-summary"
                rows={3}
                value={newSummary}
                onChange={(event) => setNewSummary(event.target.value)}
                placeholder="补充需要人类监督决策的核心依据"
              />
            </div>
          </div>
          <div className="flex items-center justify-end gap-2">
            <Button variant="outline" onClick={() => setShowCreate(false)}>
              取消
            </Button>
            <Button onClick={handleCreate} disabled={creating}>
              {creating ? "提交中..." : "提交决策单"}
            </Button>
          </div>
        </div>
      )}

      {filtered.length === 0 ? (
        <div className="rounded-xl border border-border/30 bg-card/50 p-10 text-center space-y-2">
          <ShieldAlert className="mx-auto size-8 text-muted-foreground" />
          <p className="font-medium">当前筛选条件下暂无决策事项</p>
          <p className="text-sm text-muted-foreground">
            里程碑锁稿、连续返修超限、覆写申请与预算超限审批均会自动汇集到此工作台。
          </p>
        </div>
      ) : (
        <div className="space-y-3">
          {filtered.map((item) => {
            const isPending = item.status === "PENDING";
            const busy = actingId === item.id;
            const evidenceEntries = Object.entries(item.evidence ?? {});
            return (
              <div
                key={item.id}
                className="rounded-xl border border-border/30 bg-card/50 p-5 space-y-4 backdrop-blur-sm"
              >
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div className="space-y-1 min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <Badge variant={item.decisionType === "EXCEPTION_ESCALATION" ? "destructive" : "outline"}>
                        {item.decisionType === "EXCEPTION_ESCALATION" ? "异常升级" : "里程碑锁稿"}
                      </Badge>
                      <Badge variant="outline">
                        {DECISION_CATEGORY_LABELS[item.category] ?? item.category}
                      </Badge>
                      <DecisionStatusBadge status={item.status} />
                      <span className="text-xs text-muted-foreground">
                        {formatTargetLabel(item.targetKind, item.targetId)}
                      </span>
                    </div>
                    <h4 className="text-base font-semibold">{item.title}</h4>
                    {item.summary && (
                      <p className="text-sm text-muted-foreground">{item.summary}</p>
                    )}
                  </div>
                  <div className="text-xs text-muted-foreground text-right shrink-0">
                    <div>单号 #{item.id}</div>
                    <div>提交：{formatDateTime(item.createTime)}</div>
                  </div>
                </div>

                {evidenceEntries.length > 0 && (
                  <div className="rounded-lg border border-border/20 bg-background/70 p-3 space-y-1.5">
                    <div className="text-xs font-medium text-muted-foreground">关联证据与预检摘要</div>
                    <div className="grid gap-1.5 sm:grid-cols-2 lg:grid-cols-3 text-xs">
                      {evidenceEntries.slice(0, 6).map(([key, value]) => (
                        <div key={key} className="truncate">
                          <span className="text-muted-foreground">{key}：</span>
                          <span className="font-mono">
                            {typeof value === "object" ? JSON.stringify(value) : String(value)}
                          </span>
                        </div>
                      ))}
                    </div>
                  </div>
                )}

                {item.overrideToken && (
                  <div className="rounded-lg border border-border/30 bg-background/70 px-3 py-2 text-xs flex flex-wrap items-center gap-2">
                    <KeyRound className="size-3.5 text-primary" />
                    <span className="text-muted-foreground">受控覆写令牌：</span>
                    <code className="font-mono font-medium">{item.overrideToken}</code>
                  </div>
                )}

                {!isPending && item.decisionNote && (
                  <div className="rounded-lg border border-border/20 bg-background/70 px-3 py-2 text-xs text-muted-foreground">
                    裁决意见（{item.decisionAction ?? "—"}）：{item.decisionNote}
                  </div>
                )}

                {isPending && (
                  <div className="space-y-3 border-t border-border/20 pt-3 p-1">
                    <div className="grid gap-3 md:grid-cols-3">
                      <div className="flex flex-col gap-2 md:col-span-2 min-w-0">
                        <Label htmlFor={`decision-note-${item.id}`}>人类裁决意见 / 整改指令</Label>
                        <Input
                          id={`decision-note-${item.id}`}
                          value={notesById[item.id] ?? ""}
                          onChange={(event) =>
                            setNotesById((prev) => ({ ...prev, [item.id]: event.target.value }))
                          }
                          placeholder="输入锁稿备注、整改指令或授权说明"
                        />
                      </div>
                      {item.category === "BUDGET_EXCEEDED" && (
                        <div className="flex flex-col gap-2 min-w-0">
                          <Label htmlFor={`decision-budget-${item.id}`}>批准追加算力单元</Label>
                          <Input
                            id={`decision-budget-${item.id}`}
                            type="number"
                            value={budgetUnitsById[item.id] ?? String(item.requestedBudgetUnits ?? 500)}
                            onChange={(event) =>
                              setBudgetUnitsById((prev) => ({
                                ...prev,
                                [item.id]: event.target.value,
                              }))
                            }
                          />
                        </div>
                      )}
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                      {item.category === "BUDGET_EXCEEDED" ? (
                        <Button
                          disabled={busy}
                          onClick={() => executeAction(item, "APPROVE_BUDGET_TOPUP")}
                        >
                          <Wallet className="size-4" />
                          批准追加算力额度
                        </Button>
                      ) : (
                        <Button
                          disabled={busy}
                          onClick={() => executeAction(item, "APPROVE_AND_LOCK")}
                        >
                          <CheckCircle2 className="size-4" />
                          批准并锁稿
                        </Button>
                      )}
                      {item.targetKind && (
                        <>
                          <Button
                            variant="outline"
                            disabled={busy}
                            onClick={() => executeAction(item, "GRANT_OVERRIDE")}
                          >
                            <KeyRound className="size-4" />
                            签发单次覆写授权
                          </Button>
                          <Button
                            variant="secondary"
                            disabled={busy}
                            onClick={() => executeAction(item, "UNLOCK")}
                          >
                            显式解锁目标
                          </Button>
                        </>
                      )}
                      <Button
                        variant="destructive-ghost"
                        disabled={busy}
                        onClick={() => executeAction(item, "REJECT_WITH_INSTRUCTIONS")}
                      >
                        <XCircle className="size-4" />
                        打回并附整改指令
                      </Button>
                    </div>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
