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

## PR-6.2b 的增量

从 `75b741dfe0c538e4ef556f82cad83d559df31e01` 线性叠加。保留原有 198 个工具、11 道工序和 28 类 Outbox 事件，新增三个创作工具。资源模板、提示模板和重建控制消息分别计数。没有新增外部渠道发布能力。

### MCP 与作业归属

- 全范围读写凭证通过 `fusion_project_create` 传入名称和稳定请求编号。沿用资源创建命令和租户校验，归属由凭证的用户及当前团队决定。回执含十进制项目编号和工作区摘要。
- `fusion_storyboard_frame_generate` 使用镜头首帧或尾帧提示词，`fusion_dialogue_tts_submit` 使用镜头对白。请求绑定当前项目、镜头版本、生产批次、代次、模型、用途和租约。正式件受六项开拍门禁约束。帧使用现有图像作业，台词使用现有音频队列。两者先按作业编号预占，发送前验总闸、凭证和代次，未知单仍走原人工核账。
- `fusion_generation_get` 接受原流水线的 `runId` 或新增作业的 `jobId`。作业归原凭证查询。工具回执补充 `retryable`、`nextAction`。使用 `X-Fusion-Envelope: compact` 时仅保留结构化正文。工作台允许指定 `maxBytes` 和 `maxEstimatedTokens`，按 UTF-8 字节数除以二向上取整估算令牌，连同裁剪标志和剩余摘要一并复验。
- `fusion://projects/{projectId}/` 下的五个只读资源分别为 `runs/snapshots`、`admission/gaps`、`budget-schedule/ledger`、`events/cursors`、`lineage-canon/summary`。按编号游标升序取页，每页最多 100 条。指定单项目凭证可直接读取 `fusion://current/` 下的对应路径。三种提示模板仅提供开工、补拍续跑、自愈复核清单。

### 证据与分层盲标

- 按默认标记、排序和编号选择启用的视觉模型。主表经 `ApiConfigService` 解密，旧属性仅供无活跃视觉通道的部署。两种配置都走统一出站策略和受控代理。模型端点须支持 OpenAI 兼容图像、原声和结构化检查结果。
- 本地色彩、能量、字幕对齐等代理指标均标记 `HEURISTIC_DEGRADED`。分数通过只说明相应评分达标。自动签收要求当前镜头版本、输入摘要和真实来源一致，实测报告齐全，通过原有策略和全部适用校准。单独产生的预检、口型及表演证据有缺项时也要人工审阅。
- 项目管理员使用 Phase 2B 下 `GET blind-labels/pending` 获取不带评分和预测的盲标清单，通过 `POST blind-labels` 提交报告编号、真值和分层，通过 `GET blind-labels` 查询混淆矩阵统计。预测从项目内的实测报告读取。每份报告只标一次，普通 MCP 凭证不可操作。
- 方言、遮挡、多人同框和画风按维度名排序，累计各单项和组合分层，四维最多 15 组。漏放率按真值失败的样本计，误拦率按真值通过的样本计。当前工程门槛为总数至少 20、正反各至少 5、漏放率不超过 5%、误拦率不超过 10%。不足时锁定，越界立即回锁。门槛属于首版策略，未据此宣称商业模型已完成校准。

### 候选修复与可靠事件

- Phase 2B 的 `POST self-heal` 由项目管理员发起。分集锁内确定缺陷时间窗、区域、处方、相邻镜头及依赖版本。同镜跨分支累计最多两轮，原缺陷未消除且改善不足 5 分立即转人。同集连续三镜同码熔断。候补链请求 S 级时直接交人。
- 字幕使用听审锁稿的唯一台词并复验画面识字，口型仅调整指定时间窗内的声音。表演动力学缺证据直接升级。FFmpeg、音画复验与识字在事务外执行。候选媒体隔离，原失败项和两侧连续性通过且校准有效后，在同一事务内晋级媒体用途和镜头版本。失败保留前后对照及裁决编号。
- 同一项目先取得事件序列围栏再分配自增编号。SSE 连接和实时补拉读取同一数据库游标，最多每页 200 条。确认按项目及消费者独立累计。保留水位外返回 `SNAPSHOT_REBUILD_REQUIRED` 与批次、开拍缺口、预算、待审事项和新游标。客户端完成状态替换后再确认。
- `V1.1.4.4.22` 只追加新表和可空列。历史空等级禁止自动通过。不得回滚密文或移除已写入的账单、盲标、候选和事件位点。
