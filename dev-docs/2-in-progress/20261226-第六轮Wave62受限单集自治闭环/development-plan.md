# 第六轮 Wave 6.2 受限单集自治闭环

## PR-6.2a 的边界

基线为 `4c8ad9d2962668b15dffe2d19a47ff0b99804e2b`。复用 Phase 2B 的 11 工序、Phase 3B 的批次和现有生成作业，不改 198 个工具名称、项目权限、人工审签、准入、路由、派发总闸或产物来源校验。只交付本地分支，不操作生产环境和远端发布。

## 运行契约

- 项目路径为 `/api/projects/{projectId}/supervision/phase2b`。原创建请求立即开工，传 `draft=true` 可经 `ready`、`start` 两步开工。送审为 `PENDING_REVIEW`，末道工序通过后为 `COMPLETED`。旧修订升级状态 `PAUSED_ESCALATED` 保留负责人强制放行限制。
- 负责人向 `runs/{runId}/{action}` 提交 `runEpoch`。支持 `pause`、`resume`、`fork`、`rollback` 和 `schedule`。派生需指定本批次 `snapshotId`，分叉另填 `branchCode`。熔断后恢复需提交 `reviewNote`，延期或调整剩余任务先更新计划。成员可读取 `runs/{runId}/snapshots` 和 `runs/{runId}/schedule`。
- 暂停在批次行锁内切代，并返回预占中的作业。旧代远端任务在下一次轮询尝试撤单，继续核对原任务。取消信号不能释放资金。迟到媒体通过预占行关联外部流水。分叉与回滚只恢复工序和冻结输入，不能回退资金和正式素材。执行前重新校验当前路由、目标版本与准入。
- 生成使用 `productionRunId` 和 `runEpoch`，批次 DAG 首次认领使用 `linkedRunId` 和 `runEpoch`。完成和失败回填同样携带批次关联，并原样提供认领时的 `attempt`、`leaseToken` 和 `runEpoch`。租期五分钟。认证主体来自 REST 会话或 MCP 凭证，展示名 `workerId` 无授权作用。
- 旧代与旧尝试分别返回 `STALE_EPOCH_SUPERSEDED` 和 `STALE_ATTEMPT_SUPERSEDED`，详情含 `retryable=false` 和 `nextAction=RECHECKOUT`。历史未切代请求允许省略首代号，未关联生产批次的旧季批次保留独立认领。

## 财务与工期

- 资金以项目算力单位计量。锁序为预算池、关联批次、预占。预算已用量含实扣和未核销预占。MCP 根运行已划拨的预扣不能再次抵扣。视频使用已签路由单价与真实时长，图像按张，项目音频按项目管理员配置的 `audioQuoteUpperBound`。缺少正数上限触发 `QUOTE_UNBOUNDED`，超支触发 `BUDGET_EXCEEDED`。
- 生成传输提交键为稳定作业号。已分配任务号的协议按原号查单。启用模型配置 `submissionBilling=true` 的供应商需识别同源请求头 `X-Fusion-Submission-Key`，并在 API 根路径下支持 `GET billing/submissions/{key}`，返回匹配的 `submissionKey`、`terminal=true`、`externalBillingId`、`actualUnits` 和 `terminalState`。查单失败或缺少可验证终态时，受理中断的预占冻结为 `FROZEN_UNKNOWN_CHARGE`。无协议支持时不猜测远端任务号。
- 项目负责人通过 `GET charges` 分页读取预占、实扣和状态，传入 `beforeId` 继续加载较早记录。管理员在 `POST charges/{submissionKey}/reconcile` 提交 `bill`、`evidence`、`note`。账单含外部流水、实际单位与终态。正数对应 `CHARGED`，零对应 `CANCELLED_ZERO`、`FAILED_ZERO` 或 `REFUNDED`。冻结单仅可经人工核账。外部流水唯一，同笔重复确认不重复记账。
- `schedule` 含 `deadline`、`confidence`、`humanReviewBufferMs`、`masteringBufferMs` 和剩余任务 `remaining`。每项提供 `key`、`dependencies`、`durationSamplesMs`、`queueMs`。固定种子 62021、4096 轮联合抽样，公共依赖每轮只采一次。按拓扑最大完工时间取分位，逆序计算每项 `latestStartAt`。推进、认领或派发超期均以 `SCHEDULE_DEADLINE_BREACH` 暂停并交决策台。

## 数据与后续衔接

迁移 `V1.1.4.4.21` 仅建表和追加可空列。

| 表 | 约束与用途 |
| --- | --- |
| afv_run_snapshot | 批次和版本唯一，冻结代次、父快照、种子、工序、路由、提示词、参考和裁决摘要 |
| afv_charge_reservation | 提交键与外部账单分别唯一，保存报价、实扣、状态和人工核账依据 |
| afv_orphan_artifact | 每个作业一份隔离记录，原代次和账目可追溯 |
| afv_dispatch_plan | 作业号唯一，业务摘要与加密载荷分离，记录生产批次与代次。默认最多三次，重试依次退避 1 秒、2 秒，领取令牌保护完成回写 |
| afv_production_run、afv_season_batch_run、afv_season_episode_dag_node | 批次快照指针、共享池、裁决、工期、认领主体与尝试围栏 |
| afv_compute_ledger、afv_project_budget、afv_audio_generation_task | 根运行未分配额度、音频报价和付费归属 |

PR-6.2b 可用 `DISPATCH_PLAN_SETTLED` 对接可靠消费，用快照血缘和裁决记录约束质检自愈。新增 MCP 资源、创作工具、VLM 校准和迁移 `.22` 留待下一阶段。
