# Wave 7.1a 协议与资金护栏交付说明

## 协议

- `McpProjectTool` 保留 201 项，增加 9 项。`McpProjectEndpoint` 按请求筛选 SDK 发现结果，`McpProjectTools` 对实际调用与嵌套目标执行同一分面检查。工作台活动会话按凭证主体查询，切换工序前须提交或中止会话。项目凭证不能调用管理员签收或简报拍板。
- `McpProjectToolSchemas` 统一补齐写工具 holderId，资产批建与批删携带原租约。四个编排入口复用租约、工作台、提交、订阅和游标，目录提供角色、工序和关键词过滤。`McpEnvelope` 先识别业务失败与等待状态，再按请求裁剪重型响应，正文不重复序列化。
- `fusion_narrative_gate_evaluate` 与 `FormalAdmissionService` 保持只读。`fusion_narrative_gate_commit` 校验集次、版本、项目和并发租约，复算后写入真实结论。
- `fusion_table_read_request`、`fusion_animatic_request` 在 `afv_decision_inbox` 建立 MILESTONE_LOCK，类别分别为 TABLE_READ 和 ANIMATIC_PRE_VIZ。站内管理员使用 `POST /api/supervision/projects/{projectId}/decisions/{decisionId}/decide`，传 expectedVersion（决策版本）、targetVersion、dependencyDigest 与 action。Orca 使用原绑定身份和 decisionVersion。审批同一事务写回业务状态并发布携带项目、批次、决策与目标版本的 DECISION_RESOLVED。
- `fusion_self_heal` 只委托 `BoundedSelfHealService`。有效镜头租约在处理前与采纳前复验，保留代次、预算、交期、两轮、禁升 S 及连续三镜共因限制，成功候选仍待人审。

## 资金与核销

- 唯一新增迁移为 `V1.1.4.4.24__wave71a_mcp_protocol_and_intent_ledger.sql`。新表为 `afv_business_intent_ledger`、`afv_charge_reconciliation`。预占表增加上界证明、整场逐镜目标、入口预扣转用与超限标记，决策表增加关联运行，所有新增列均可空。
- `BusinessIntentLedger` 在原请求幂等层外按项目和业务意图号防重，规范化逐项目标摘要。执行期间不保持意图事务。入口请求可按原工具重放。
- `ChargeLedgerService` 与 `PaidDispatchService` 使用现有全局派发槽，锁项目池后校验运行，再条件更新预扣与预占。未知实扣仅在证明有效且额度仍覆盖时隔离目标。无法证明则冻结池。跨镜计划覆盖的所有镜头都参与互斥。
- `ProviderBilling`、`RemoteGenerationWorker` 与音频执行链只查原单，无证明不重发。管理员在 `/api/projects/{projectId}/supervision/phase2b/charges` 下用 GET 按 status、targetKey、beforeId 过滤，GET 子路径 `/{submissionKey}` 查详情，POST `/{submissionKey}/reconcile` 提交 bill、evidence、note。已结算可补签一次，超额实扣照录并停新单。

## 验收范围

默认测试 1,743 项与集成测试 833 项全部通过，无失败、错误或跳过。Flyway validate、注册表同步与静态扫描均通过。引导包 6,162 字符，按 3.5 与 4 折算分别为 1,761 和 1,541 Token，单工序最高 10,179 Token。

仅隔离容器及回环 HTTP 沙盒。未向外部生成服务提交订单，未接入生产数据库，未推送、创建 PR 或部署。分面体积与验收范围见进度文档，7.1b 接口与运维边界见技术债文档。
