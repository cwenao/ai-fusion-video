"use client";

import { Advanced } from "@/components/dashboard/project-legacy";
import { useCallback, useEffect, useState } from "react";
import {
  Bell,
  Lock,
  Play,
  RefreshCw,
  RotateCcw,
  Send,
  Workflow,
} from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  supervisionPhase2bApi,
  type EventDeliveryLogView,
  type EventSubscriptionView,
  type OutboxEventView,
  type ProductionRunView,
} from "@/lib/api/supervision-phase2b";
import { newCredential, storedCredentialHint } from "@/lib/settings/form-validation";
import { toastApiError } from "@/lib/api/toast-api-error";
import { STAGE_STATUS_META } from "@/lib/supervision-phase2b-helpers";
import { formatDateTime } from "./supervision-badges";

interface Props {
  projectId: number;
}

export function AgentRuntimeEventBusPanel({ projectId }: Props) {
  const [loading, setLoading] = useState(true);
  const [runs, setRuns] = useState<ProductionRunView[]>([]);
  const [subscriptions, setSubscriptions] = useState<EventSubscriptionView[]>([]);
  const [events, setEvents] = useState<OutboxEventView[]>([]);
  const [deliveries, setDeliveries] = useState<EventDeliveryLogView[]>([]);

  const [newRunCode, setNewRunCode] = useState("");
  const [newEpisodeRange, setNewEpisodeRange] = useState("E01");
  const [newReviewerSession, setNewReviewerSession] = useState("");
  const [creatingRun, setCreatingRun] = useState(false);

  const [subName, setSubName] = useState("");
  const [subUrl, setSubUrl] = useState("");
  const [subSecret, setSubSecret] = useState("");
  const [savingSub, setSavingSub] = useState(false);
  const [dispatching, setDispatching] = useState(false);

  const loadData = useCallback(async () => {
    try {
      setLoading(true);
      const [runList, subList, outboxResult, deliveryList] = await Promise.all([
        supervisionPhase2bApi.listRuns(projectId),
        supervisionPhase2bApi.listEventSubscriptions(projectId),
        supervisionPhase2bApi.pullOutboxEvents(projectId, { limit: 40 }),
        supervisionPhase2bApi.listDeliveryLogs(projectId, 30),
      ]);
      setRuns(runList);
      setSubscriptions(subList);
      setEvents([...outboxResult.events].reverse());
      setDeliveries(deliveryList);
    } catch (error) {
      toastApiError(error, "加载 AI 剧组运行时与事件总线数据失败");
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const handleCreateRun = async () => {
    if (!newRunCode.trim()) {
      toast.error("请输入生产批次编码 runCode");
      return;
    }
    try {
      setCreatingRun(true);
      await supervisionPhase2bApi.createOrGetRun(projectId, {
        runCode: newRunCode.trim(),
        episodeRange: newEpisodeRange.trim() || "E01",
        reviewerSessionId: newReviewerSession.trim() || undefined,
      });
      toast.success("Production Run 已初始化（11 道标准工序就绪）");
      setNewRunCode("");
      await loadData();
    } catch (error) {
      toastApiError(error, "创建 Production Run 失败");
    } finally {
      setCreatingRun(false);
    }
  };

  const handleAdvanceStage = async (
    runId: number,
    stageCode: string,
    action: "SUBMIT_REVIEW" | "APPROVE" | "REQUEST_REVISION" | "FORCE_RELEASE",
  ) => {
    try {
      await supervisionPhase2bApi.advanceRunStage(projectId, runId, {
        stageCode,
        action,
      });
      toast.success(`工序 ${stageCode} 已执行 ${action}`);
      await loadData();
    } catch (error) {
      toastApiError(error, "推进工序状态失败");
    }
  };

  const subscription = subscriptions.find(sub => sub.subscriberName.toLowerCase() === subName.trim().toLowerCase());

  const handleUpsertSubscription = async () => {
    if (!subName.trim() || !subUrl.trim()) {
      toast.error("请填写订阅方名称与 Webhook URL");
      return;
    }
    const secretKey = newCredential(subSecret);
    if (!secretKey && !subscription?.hasSecretKey) {
      toast.error("请填写 Webhook 签名密钥");
      return;
    }
    try {
      setSavingSub(true);
      await supervisionPhase2bApi.upsertEventSubscription(projectId, {
        subscriberName: subName.trim(),
        targetUrl: subUrl.trim(),
        secretKey,
        active: subscription?.active ?? true,
        eventTypes: subscription?.eventTypes,
        timeoutMs: subscription?.timeoutMs,
        maxRetries: subscription?.maxRetries,
      });
      toast.success("Webhook 事件订阅已保存");
      setSubName("");
      setSubUrl("");
      setSubSecret("");
      await loadData();
    } catch (error) {
      toastApiError(error, "保存 Webhook 订阅失败");
    } finally {
      setSavingSub(false);
    }
  };

  const handleDispatchNow = async () => {
    try {
      setDispatching(true);
      const summary = await supervisionPhase2bApi.dispatchOutboxEvents(projectId, 20);
      toast.success(
        `已分发 ${summary.claimedCount} 条事件：成功 ${summary.deliveredCount}，重试 ${summary.retriedCount}，死信 ${summary.deadLetterCount}`,
      );
      await loadData();
    } catch (error) {
      toastApiError(error, "触发 Outbox 投递失败");
    } finally {
      setDispatching(false);
    }
  };

  const handleReplay = async (eventId: number) => {
    try {
      await supervisionPhase2bApi.replayOutboxEvent(projectId, eventId);
      toast.success(`事件 #${eventId} 已重新入队待投递`);
      await loadData();
    } catch (error) {
      toastApiError(error, "重放事件失败");
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="space-y-1">
          <h2 className="text-lg font-semibold">AI 剧组运行时与反应式事件总线</h2>
          <p className="text-xs text-muted-foreground">
            管理 11 道标准工序状态矩阵、唯一评审会话锁与修订轮次上限，监控事务级 Event Outbox 与 Webhook 投递。
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Button variant="outline" onClick={handleDispatchNow} disabled={dispatching}>
            <Send className="size-4" />
            立即分发 Outbox
          </Button>
          <Button variant="outline" onClick={loadData} disabled={loading}>
            <RefreshCw className={loading ? "size-4 animate-spin" : "size-4"} />
            刷新
          </Button>
        </div>
      </div>

      {/* 新建 Production Run */}
      <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3">
        <div className="flex items-center gap-2">
          <Workflow className="size-4 text-primary" />
          <h3 className="text-base font-medium">创建 / 绑定 Production Run</h3>
        </div>
        <div className="grid gap-3 md:grid-cols-4">
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="run-code-input">运行批次编码</Label>
            <Input
              id="run-code-input"
              placeholder="例如 RUN-E01-20261222"
              value={newRunCode}
              onChange={(e) => setNewRunCode(e.target.value)}
            />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="run-ep-input">集数范围</Label>
            <Input
              id="run-ep-input"
              placeholder="E01-E03"
              value={newEpisodeRange}
              onChange={(e) => setNewEpisodeRange(e.target.value)}
            />
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            <Label htmlFor="run-reviewer-input">唯一评审会话锁 ID</Label>
            <Input
              id="run-reviewer-input"
              placeholder="例如 reviewer-gemini-01"
              value={newReviewerSession}
              onChange={(e) => setNewReviewerSession(e.target.value)}
            />
          </div>
          <div className="flex items-end">
            <Button className="w-full" onClick={handleCreateRun} disabled={creatingRun}>
              <Play className="size-4" />
              启动 Production Run
            </Button>
          </div>
        </div>
      </div>

      {/* Production Run 11 道工序矩阵 */}
      <div className="space-y-4">
        {runs.length === 0 ? (
          <div className="rounded-xl border border-border/30 bg-card/50 p-4 text-sm text-muted-foreground">
            当前项目尚未创建原生 Production Run 台账。
          </div>
        ) : (
          runs.map((run) => (
            <div
              key={run.id}
              className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-semibold">{run.runCode}</span>
                  <Badge variant="outline">集数 {run.episodeRange ?? "—"}</Badge>
                  <Badge variant={run.status === "PAUSED_ESCALATED" ? "destructive" : "default"}>
                    {run.status}
                  </Badge>
                  <Badge variant="secondary" className="gap-1">
                    <Lock className="size-3" />
                    评审锁：{run.reviewerSessionId ?? "未绑定"}
                  </Badge>
                </div>
                <span className="text-xs text-muted-foreground">
                  当前工序：{run.currentStageCode} · 更新于 {formatDateTime(run.updateTime)}
                </span>
              </div>

              <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
                {run.stages.map((stage) => {
                  const meta = STAGE_STATUS_META[stage.status] ?? {
                    label: stage.status,
                    variant: "outline" as const,
                  };
                  const isCurrent = run.currentStageCode === stage.stageCode;
                  return (
                    <div
                      key={stage.id}
                      className={
                        isCurrent
                          ? "rounded-lg border border-primary bg-background/80 p-3 space-y-2"
                          : "rounded-lg border border-border/20 bg-background/70 p-3 space-y-2"
                      }
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-xs font-medium">
                          {stage.stageOrder}. {stage.stageName}
                        </span>
                        <Badge variant={meta.variant}>{meta.label}</Badge>
                      </div>
                      <div className="text-xs text-muted-foreground">
                        修订轮次：{stage.revisionRound} / {stage.maxRevisionRounds}
                      </div>
                      {stage.status === "IN_PROGRESS" && run.status === "RUNNING" && (
                        <Button
                          size="xs"
                          variant="outline"
                          onClick={() => handleAdvanceStage(run.id, stage.stageCode, "SUBMIT_REVIEW")}
                        >
                          提交送审
                        </Button>
                      )}
                      {stage.status === "IN_REVIEW" && run.status === "RUNNING" && (
                        <div className="flex flex-wrap gap-1.5">
                          <Button
                            size="xs"
                            variant="default"
                            onClick={() => handleAdvanceStage(run.id, stage.stageCode, "APPROVE")}
                          >
                            通过
                          </Button>
                          <Button
                            size="xs"
                            variant="outline"
                            onClick={() =>
                              handleAdvanceStage(run.id, stage.stageCode, "REQUEST_REVISION")
                            }
                          >
                            打回修订
                          </Button>
                        </div>
                      )}
                      {stage.status === "ESCALATED" && (
                        <Button
                          size="xs"
                          variant="destructive"
                          onClick={() => handleAdvanceStage(run.id, stage.stageCode, "FORCE_RELEASE")}
                        >
                          人类强制放行
                        </Button>
                      )}
                    </div>
                  );
                })}
              </div>
            </div>
          ))
        )}
      </div>

      {/* Webhook 订阅与 Event Outbox 事件流 */}
      <div className="grid gap-4 lg:grid-cols-12">
        <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-4 lg:col-span-5">
          <div className="flex items-center gap-2">
            <Bell className="size-4 text-primary" />
            <h3 className="text-base font-medium">Webhook 订阅配置（{subscriptions.length}）</h3>
          </div>
          <Advanced label="高级 / 兼容旧版 · Webhook">
            <div className="space-y-3">
              <div className="flex min-w-0 flex-col gap-2">
                <Label htmlFor="sub-name">订阅方名称</Label>
                <Input
                  id="sub-name"
                  placeholder="例如 orca-director-wakeup"
                  value={subName}
                  onChange={(e) => setSubName(e.target.value)}
                />
              </div>
              <div className="flex min-w-0 flex-col gap-2">
                <Label htmlFor="sub-url">接收地址（HTTPS / 受信域名）</Label>
                <Input
                  id="sub-url"
                  placeholder="https://hooks.example.com/fusion"
                  value={subUrl}
                  onChange={(e) => setSubUrl(e.target.value)}
                />
              </div>
              <div className="flex min-w-0 flex-col gap-2">
                <Label htmlFor="sub-secret">HMAC-SHA256 签名密钥</Label>
                <Input
                  id="sub-secret"
                  type="password"
                  autoComplete="new-password"
                  disabled={savingSub}
                  placeholder={subscription?.hasSecretKey ? "留空保留" : "请输入签名密钥"}
                  value={subSecret}
                  onChange={(e) => setSubSecret(e.target.value)}
                />
                {subscription?.hasSecretKey && (
                  <span className="text-xs text-muted-foreground">{storedCredentialHint(true, false)}</span>
                )}
              </div>
              <Button onClick={handleUpsertSubscription} disabled={savingSub}>
                保存 Webhook 订阅
              </Button>
            </div>
            <div className="space-y-2 pt-2">
              {subscriptions.map((sub) => (
                <div
                  key={sub.id}
                  className="rounded-lg border border-border/20 bg-background/70 p-2.5 text-xs space-y-1"
                >
                  <div className="flex items-center justify-between">
                    <Button
                      variant="link"
                      disabled={savingSub}
                      onClick={() => {
                        setSubName(sub.subscriberName);
                        setSubUrl(sub.targetUrl);
                        setSubSecret("");
                      }}
                    >
                      {sub.subscriberName}
                    </Button>
                    <Badge variant={sub.active ? "default" : "outline"}>
                      {sub.active ? "已启用" : "已停用"}
                    </Badge>
                  </div>
                  <div className="truncate text-muted-foreground">{sub.targetUrl}</div>
                  <div className="text-muted-foreground">{sub.hasSecretKey ? "签名密钥已配置" : "未配置签名密钥"}</div>
                </div>
              ))}
            </div>
          </Advanced>
        </div>

        <div className="rounded-xl border border-border/30 bg-card/50 p-4 backdrop-blur-sm space-y-3 lg:col-span-7">
          <h3 className="text-base font-medium">
            Event Outbox 实时流（{events.length}）· 投递审计（{deliveries.length}）
          </h3>
          {events.length === 0 ? (
            <div className="rounded-lg border border-border/20 bg-background/70 p-4 text-sm text-muted-foreground">
              暂无 Outbox 事件。推进工序、赛马拍板或签发微创返修处方将自动产生事务级事件。
            </div>
          ) : (
            <div className="space-y-2">
              {events.slice(0, 12).map((ev) => (
                <div
                  key={ev.id}
                  className="rounded-lg border border-border/20 bg-background/70 p-3 text-xs space-y-1"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <Badge variant="secondary">{ev.eventType}</Badge>
                      <span className="font-mono text-muted-foreground">#{ev.id}</span>
                      <span>
                        {ev.aggregateKind}#{ev.aggregateId ?? "—"}
                      </span>
                    </div>
                    <div className="flex items-center gap-2">
                      <Badge
                        variant={
                          ev.status === "DELIVERED"
                            ? "default"
                            : ev.status === "DEAD_LETTER"
                              ? "destructive"
                              : "outline"
                        }
                      >
                        {ev.status} ({ev.attemptCount}/{ev.maxAttempts})
                      </Badge>
                      {ev.status === "DEAD_LETTER" && (
                        <Button size="xs" variant="outline" onClick={() => handleReplay(ev.id)}>
                          <RotateCcw className="size-3" />
                          重放
                        </Button>
                      )}
                    </div>
                  </div>
                  <div className="text-muted-foreground">{formatDateTime(ev.createTime)}</div>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
