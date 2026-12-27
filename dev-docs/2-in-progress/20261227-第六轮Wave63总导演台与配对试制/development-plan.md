# 第六轮 Wave 6.3 总导演台与配对试制开发计划

## 范围和顺序

- 6.3a 在 6.2 合并态提交 `4c0780ed1ccbe62dd9e782029dcc9fe4afd369cc` 上完成 Java、MyBatis、Flyway、容器回归和本契约。复用现有监督控制器、阶段服务、租约、调度、账本、审批证据与事件游标。
- 6.3b 在盲审通过后接入三任务页面、游标 SSE、同步联播、历史回放、红线覆写及十组配对试制。此处不改前端，不增加 MCP 工具、资源和提示词，不开放自动发布。
- 数据库采用 `V1.1.4.4.23__wave63a_grouped_signoff_rules_orca_bridge.sql`。审批授权表扩展四个可空列，新增操作审计、规则、回放、项目策略、重拍冻结范围、代表镜试制、通道、身份映射、通知去重和回签记录表。既有迁移保持原样。

## 6.3a 站内 REST 契约

除显式写全路径的接口，以下路径均相对 `/api/supervision/projects/{projectId}`。站内请求使用登录 Bearer JWT。读取限项目可见成员，创作写入限编辑者，裁决和策略配置限具备项目管理权的人类账号。普通 MCP 凭据不能代替 JWT。

成功响应遵循 `CommonResult`，`code=0`，下文描述 `data`。监督错误使用相应 HTTP 状态码，`data.errorCode` 为机器码，`data.details` 为补充字段。400 参数不合法，403 权限不足，404 对象不存在，409 版本或状态冲突，503 暂停派发。ID 为十进制长整型，跨 JS 边界按十进制字符串无损处理，禁止转浮点运算。版本号和计数是整数，费用单位沿用项目算力单位，时间沿用服务端本地 ISO 日期时间。MCP requestId、租约及 X-Fusion 请求头不变。

### 看进度、做决定、验成片

| 方法及路径 | 请求与返回 |
| --- | --- |
| GET `/director/progress` | 可选 `runId`，缺省取项目最新一条。返回 `runId,runEpoch,status,budget,projectedCompletionAt,latestStartAt,deadlineBreach,latestEventCursor`。budget 为项目级 `spentActualUnits,reservedUnits,frozenCount`，未知扣费包含在未冲销预占中。游标为十进制字符串。无批次时批次字段为空。 |
| GET `/director/decisions` | 返回卡片数组 `{causeGroupKey,items[]}`。按类别和运行号、故障码、上游摘要或审批依赖合并，规则按批注来源、试制按范围摘要合并。每项含 `decisionId,decisionVersion,title,targetKind,targetId,targetVersion,dependencyDigest,recommendedTab,sessionId`。规则及待确认放量的代表镜无需收件箱编号。选优和点镜进入 review，其余进入 decisions。 |
| GET `/director/review?episodeId=...` | 返回该集 `groups`、可空 `triage{green,amber,red,greenSigned}`，以及项目代表镜 `sessionIds` 和最近 100 条单次授权 `overrides[{targetKind,targetId,targetVersion,allowedAction,expiresAt,status}]`，状态为 AVAILABLE、CONSUMED、EXPIRED，写入时重新校验。历史授权缺少审批主体、动作、目标、版本、次数或有效期时不得使用。未消费但绑定不全的旧记录展示 EXPIRED。历史决策缺失证据时单独展示，缺失的三色或交期信息展示为未知。 |

### 共依赖签收

1. GET `/signoff/groups?episodeId=...` 返回 `[{groupKey,shots:[{targetId,shotNumber,targetVersion,dependencyDigest,lockState,lockVersion}]}]`。仅含有可验证片源且未处于 APPROVED 或 LOCKED 的镜头。同集、场景、角色、剧本、世界状态、锚点、声线和声场决定分组。键包含成员编号，成员摘要另含两份视频引用和内容指纹。
2. POST `/signoff/groups` 传 `{groups,lockApproved}`。原样提交选中的完整组，不重复成员。管理员确认后按组独立事务执行。HTTP 200 返回按请求顺序排列的 `[{groupKey,status,shots,conflicts}]`。SIGNED 已提交，REOPENED 需重新拉取该组。冲突项 `{expected,current,reason}` 表示原成员、当前成员和原因，整组锁或对象冲突可能只有原因。已签成功组无需重发。单组为空、镜头编号无效、重复成员、镜头已删除或租约冲突只会重开该组。错误项 reason 包含 INVALID_GROUP、INVALID_MEMBER、DUPLICATE_MEMBER、RESOURCE_NOT_FOUND 或对应业务错误码。
3. 既有 POST `/api/projects/{projectId}/supervision/phase3b/screening/actions` 的 `BATCH_SIGN_OFF_RANGE` 支持新增 `range:[{targetKind:"shot",targetId,note,targetVersion,dependencyDigest}]`，一个范围一次事务。保留原时间码、fallbackShotId、directorComment、targetVersion 和 dependencyDigest。多组隔离请用分组接口。

### 影响面、代表镜和重拍放量

- PUT `/lineage/reshoot-policy` 接收 `{maxDirectBulkReshootShots}`，项目管理员设置 1 至 100，未配置为 3。
- 编辑者预览超限改向、上游血缘标脏或手令预演达到超限范围时，按项目和变更来源持久登记受影响镜头。只读成员查看影响面不会新增冻结。任何命中冻结范围的请求均需批准，包括单镜、小批、跨批次重试及从队列实际发出的请求。多个冻结范围相交时逐一复核。批准须与当前运行、代次、依赖及范围一致，暂停或交付预计超期时不能继续。
- 整场 H3 制作在预检的 `plan` 对象中成对提交 `productionRunId`（正整数的十进制字符串）和 `runEpoch`（正整数）。两者随镜头版本及路由一起冻结，在授权消费和片段重试时透传。原来没有批次的非冻结场景仍可省略这两个字段，消费时不能更换批次。
- POST `/lineage/impact` 接收 `source={sourceKind,sourceId,runId,runEpoch}`。全局使用 global 和项目 ID，手令使用 directive 和 Phase 4b 预览记录 ID，voice 和 anchor 使用声线绑定和锚点记录 ID。现有 shot、asset、assetItem、storyboardScene、storyboardEpisode 等治理类型可直接使用。资产使用血缘与在场角色、道具及场景引用的并集。
- 返回 `source,affectedShots,scopeDigest,spentActualUnits,estimatedIncrementalMinUnits,estimatedIncrementalMaxUnits,projectedCompletionAt,latestStartAt,deadlineBreach,maxDirectBulkReshootShots,representativeRequired`。每镜含 `shotId,shotNumber,targetVersion,dependencyDigest,lockState,lockVersion,minUnits,maxUnits,routingDigest`。单路估价和多路总估价按路由分支数及项目视频单价取区间，缺少路由时仅显示项目单价。实际付费仍须过冻结报价、预算池和派发围栏。ETA 使用当前 Run 的联合采样计划，latestStartAt 是分支键到时间的映射。无计划时预计完成与超期值为空，映射为空。配对基准应先登记含各分支、排队和缓冲的交付计划。
- POST `/tournaments/representative` 传 `{requestId,source,representativeShotId,targetVersion,dependencyDigest,variants}`，取影响面中的一镜。requestId 为 1 至 96 位字母、数字、点、下划线、冒号或连字符。variants 选 2 至 4 个互异预设，缺省 WARM、COOL。LOW 和 HIGH 需要音轨。单次试制基于 90 秒内托管视频，FFmpeg 本地调色或音高变换，源片不改写，最多四路同时执行。每分支按原片时长向上取整，每秒 1 个本地算力单位，成功实扣，失败未派发部分释放。相同请求可读回原试制，参数变化需新编号。
- GET `/tournaments/{sessionId}/compare` 和创建返回同一结构 `{sessionId,decisionId,representativeShotId,targetVersion,dependencyDigest,scopeDigest,status,winnerCandidateId,candidates}`。状态为 RENDERING、READY、SELECTED、APPROVED 或 FAILED。候选含 `candidateId,branchLabel,videoUrl,audioUrl,durationMs,actualUnits,quoteUpperBound,model,dialect,evidenceGrade,width,height,hasAudio,promptDiff`。试制中的 RENDERING 和失败的 FAILED 均不展示未完成候选，也没有待选优决策。失败后会话为 CANCELLED，已写入候选归档，用原 requestId 查询失败终态，重新试制使用新编号。URL 是站内媒体路径，无音轨时 audioUrl 为空。LOCAL_PROBE 只表示本地媒体探测。
- POST `/decisions/{decisionId}/decide` 传 `{action:"SELECT_WINNER",winnerCandidateId,expectedVersion}`。再 POST `/lineage/approve-representative` 传 `{representativeApproved:true,sessionId,targetVersion,dependencyDigest,scopeDigest}`，返回复核后的影响面。第二步必须站内确认。确认不自动触发付费任务。
- 沿用原批量重拍入口，提交同一 productionRunId、runEpoch 和获批范围内的 shotIds。全局手令先用 `/api/projects/{projectId}/supervision/phase4b/directives/dry-run`，按 directive 试制、选优、确认后调用原 `/execute`。超限未确认返回 409 REPRESENTATIVE_REQUIRED。锁态、片源、依赖、手令或路由变更后需重新确认。审批不替代租约与锁态校验。

### 锁稿覆写和批注规则

1. POST `/decisions` 提交 `{decisionType:"EXCEPTION_ESCALATION",category:"LOCKED_OVERRIDE",title,targetKind,targetId}`。项目管理员 POST `/decisions/{decisionId}/decide` 提交 `{action:"GRANT_OVERRIDE",grantMode:"SINGLE_USE",allowedAction,expectedVersion,overrideTtlMinutes}`。有效期 1 至 15 分钟，默认 15。allowedAction 选 CANVAS_REDLINE、ATTENTION_TRIAGE、GOVERNANCE_TRANSITION、DECISION_REVIEW（复审打回已锁目标），原通用写入授权为 TARGET_WRITE。
2. 仅本次裁决响应返回 overrideToken 和 overrideTokensByTarget。审批本人在目标写入携带 `X-Fusion-Override-Token`，勿放入 URL、日志、浏览器持久化、回签或事件。画框及审片仍走 `/api/projects/{projectId}/supervision/phase5b/canvas-redline/to-prescription` 和 `/attention-triage/decide`，治理使用 `/governance/transition`。项目、动作、目标、本人、业务与治理修订、有效期及剩余次数均校验。一次性令牌仅豁免对应锁，父级锁独立校验。失败事务不核销，成功核销与审计同事务完成。
3. POST `/critique-rules` 接收 `{sourceKind,sourceId,constraintText,positiveExamples,negativeExamples,characterIds,sceneIds,effectiveFromEpisode,effectiveToEpisode}`。来源 CANVAS_REDLINE 使用 linkedAnnotationId，SCREENING_NOTE 使用批注 ID。正反例各至少包含一项，每项及约束内容均须为非空白文本。角色或场景列表格式错误返回 HTTP 400 INVALID_ARGUMENT。正反例为字符串数组，角色和场景为 ID 数组，空数组不限，集数闭区间从 1 开始。角色取任一交集，场景和集数同时匹配。
4. 返回 `{rule,replayDigest,potentialFalseImpactShots:[{shotId,shotNumber,lockState,targetVersion,reason}]}`，rule 保存四个数组对应的 Json 字段，初始 DRAFT_REPLAYED、version=0。回放给出历史范围命中，供人判断误伤。GET `/critique-rules` 列表，GET `/critique-rules/{ruleId}` 取回放。
5. 管理员 POST `/critique-rules/{ruleId}/activate` 传 `{version,replayDigest}`，重新核对回放后变为 ACTIVE。POST `/critique-rules/{ruleId}/revoke` 传 `{version}` 撤销为 REVOKED。两者均加版并审计。只对后续编译、质检和生成路由生效，已有签收不会被改写。过期路由须重新编译。

### Orca L3 对接

- 管理员 PUT `/external-approvals/channel` 传 `{targetUrl,secretKey,enabled}`，每项目一个通道。地址不得有用户信息、参数、片段，经过 WebhookUrlValidator 和 OutboundPolicy。密钥至少 32 字符，须启用配置加密，以 enc:v1: 保存，更新时可保留原密钥。PUT `/external-approvals/bindings` 传 `{externalId,userId,enabled}`。仅绑定有项目管理权的有效账号，回签时再次验证。
- 独立定时任务默认每 15 秒扫描 32 条。预算或交期、里程碑、代表镜选优、关联真实自愈停修记录的裁决分别对应 BUDGET_OR_SCHEDULE_EXPANSION、MILESTONE_GATE、TOURNAMENT_SELECTION、SELF_HEAL_ESCALATION。每个项目、决策、版本、通道至多认领一次。SENDING、DELIVERED、FAILED 均不自动重发，失败保留站内决策。
- 通知 POST JSON，头为 X-Fusion-Event、X-Fusion-Delivery-Id、X-Fusion-Signature。签名为 `sha256=` 加密钥对 UTF-8 原始请求体做 HMAC-SHA256 的小写十六进制值。卡片字段为 `format="::orca-visual",level="L3",kind,title,risk,projectId,decisionId,decisionVersion,targetVersion,dependencyDigest,budgetUnits,comparison,options,deepLink`。标题与风险来自服务端词表，不携带原文、媒体或令牌。
- 外部 POST `/external-approvals/callback`，无需登录 JWT。正文 `{callbackId,timestamp,externalId,decisionId,decisionVersion,targetVersion,dependencyDigest,action,winnerCandidateId?}`。timestamp 为 Unix 秒，允许前后 300 秒。callbackId 和 externalId 为 1 至 128 位字母、数字或 `_:@.-`。头 X-Fusion-Signature 使用相同算法，待签内容为十进制 projectId、一个英文句点、原始 JSON 正文顺序拼接。签名后不可重排 JSON。
- 只接受已投递版本的 options。APPROVE_BUDGET_TOPUP 限原申请金额，未报价项 RETURN_TO_SITE 需回站。APPROVE_SCHEDULE 仅确认延期，修改计划和恢复仍在站内。SELECT_WINNER 必须指定候选。APPROVE_AND_LOCK 和 REJECT_WITH_INSTRUCTIONS 沿用站内目标证据校验。外部不接受覆写、解锁和自定金额。
- 成功 `{outcome,decisionId,status,version,deepLink}`。APPLIED 表示本次生效，ALREADY_DECIDED 表示已由其他端处理，REPLAY 表示相同回签重放且无新副作用。复用 callbackId 改写内容、身份无效或验签失败返回 403 RETURN_TO_SITE，回站地址位于 data.details.deepLink。证据漂移返回 409。站内抢签落后者返回 409 ALREADY_DECIDED。仅 APPLIED 同事务追加 ORCA_DECIDED 审计，操作人取有效映射对应的站内账号。已停用或在扫描后删除的通道跳过投递。

### 观测和回归

GET `/api/ops/queue-summary` 保留独立只读令牌、CIDR、限流、无缓存策略。新增 `queues.afv_event_outbox`，pending_count 统计 PENDING 和 PROCESSING，dead_letter_count 统计 DEAD_LETTER，oldest_undelivered_age_seconds 统计仍可投递的最早创建时间距当前秒数，无积压为零。不读正文、凭据或 URL。

MCP resources/read 非法 URI、数值溢出返回 JSON-RPC error.code=400 和 INVALID_ARGUMENT。视觉配置按原有优先级遍历，跳过缺接口地址或密钥的启用项。
