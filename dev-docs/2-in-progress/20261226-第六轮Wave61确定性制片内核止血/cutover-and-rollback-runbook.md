# Wave 6.1b 混版切流与应急退场

本手册用于已授权的隔离演练或变更窗口。数据库扩展只前进，保留 `V1.1.4.4.19` 及更早的校验和。不得删除新列、清空账本、重置租约或回退到只能读取明文的应用。生产变更需由当班发布负责人另行授权。

## 1. 建立切流边界

1. 记录所有 API、MCP、Agent、画布、音频、生成工作者、定时任务及独立队列进程的版本、实例号、消费组、活跃租约和可自动拉起它们的编排配置。保存当前部署清单、数据库备份、密钥版本标识和可恢复的密文读写版本，先在副本验证恢复。记录最近一次稳定流量、各队列数量和活动任务主键集。
2. 先在入口层停新生成、补拍、重试、工作流试跑及审批写入，保留状态查询和供应商回执。对旧进程关闭新任务领取及自动扩容，留出在途轮询、回执、文件写入和事件投递通道。旧版不识别新开关，不能仅靠新开关控制混版。
3. 核对目标库 Flyway 历史和发布标签，在副本从 .17 经 .18、.19 升至 .20，验证与空库迁移结果一致。只让一个迁移者执行 .20，留意 MySQL 元数据锁。若中途失败，保留入口封锁，检查每张表的实际结构，按备份和迁移状态恢复，禁止直接改历史校验和。
4. 新实例以 `AFV_GENERATION_DISPATCH_GUARD=true` 启动。管理员通过 `GET /api/system/config/generation_dispatch_guard` 核对已有系统值，再用 `PUT /api/system/config` 写入 `{"generation_dispatch_guard":"true"}`。系统行优先于启动参数，缺行时读取 `afv.generation.dispatch-guard`，默认关闭。若存在旧的 false 行，先隔离新实例入口和消费者，再写 true，逐实例探测 503 / DISPATCH_GUARD_ACTIVE。只读探针无配置修改权限。
5. 在新实例验证已有 `enc:v1:` 凭据可读、受控轮换后仍为密文、密钥不可用时明确报错。日志和交接单仅记录密钥标识与验证结果。旧端不能读密文时必须先退出，再允许密文写入。

### 模型许可启用与核对

项目管理员使用登录身份访问 `/api/supervision/projects/{projectId}/model-policies`。GET 仅返回该项目的层级、作用键、模态、模型和通道编号。PUT 按层级、作用键及模态写入一条策略。普通成员、其他项目管理员及普通 MCP 写凭证不能替项目管理者授权。

|字段|填写规则|
|---|---|
|layer|PERMIT 登记项目许可，ROLE、PROJECT、USER、SYSTEM 依次从高到低解析默认值|
|subject|PERMIT 使用模型十进制编号，USER 使用用户十进制编号，PROJECT 和 SYSTEM 使用星号，ROLE 使用工序用途，例如 FORMAL_PRINCIPAL_SHOOT|
|modality|IMAGE 或 VIDEO，白名单按模态独立生效|
|modelId|当前启用的模型编号，通道必须可用。许可同时绑定通道，换通道后须重新确认|

1. 先 GET 留存现有策略。没有对应模态的 PERMIT 行时，既有项目沿用启用模型及有效通道，可直接配置四层默认值。模型编码在多个通道间有歧义时必须明确许可，不能猜测。没有模型配置时可保留能力画像用于规划，空报价或未绑定可用模型的计划不能派发。
2. 首条 PERMIT 写入后，该项目该模态立即只允许清单内的模型和绑定渠道。应在暂停派发窗口内一次登记全部需要的主选和候补，再检查每层默认值并重编路由。示例请求体为 `{"layer":"PERMIT","subject":"42","modality":"VIDEO","modelId":42}`。随后用 `{"layer":"PROJECT","subject":"*","modality":"VIDEO","modelId":42}` 设为项目默认。示例编号须替换为目标环境真实编号。
3. 分别验证管理员、普通成员、外项目用户读写结果。显式选择的合规生图模型优先，禁止用默认值替换。已签工作流、片段和正式镜头计划仍须精确匹配。检验不在清单、停用及换通道均拒绝后才能恢复流量。

## 2. 双写与补账

新版本在同一受理事务写旧任务、提交、远端子单和新用途、计划快照。媒体在暂存登记时写用途，业务绑定复制用途。MCP 首次绑定在预算之前独立落库，回执在根运行受理后封账。禁止旧、新实例各向供应商发送一遍来比较结果。

以下 SQL 先在副本用只读账号执行。分项目和时间窗抽取，参数由操作者设为已批准的核查范围。记录主键、摘要、差异数量，不导出提示词、凭据、持有人令牌或原始媒体。

```sql
SET @project = 123;
SET @cut = '2026-12-26 00:00:00';
SELECT version, success, checksum FROM flyway_schema_history
WHERE version IN ('1.1.4.4.18','1.1.4.4.19','1.1.4.4.20') ORDER BY installed_rank;

SELECT l.id, l.operation_code, l.status, l.run_id,
       l.first_binding_json->>'$.runId' AS bound_run,
       l.receipt_json->>'$.runId' AS receipt_run
FROM afv_idempotency_ledger l
WHERE l.project_id = @project AND l.operation_code IN
 ('fusion_storyboard_video_generate','fusion_storyboard_video_batch_generate',
  'fusion_asset_image_generate','fusion_asset_image_batch_generate')
 AND (l.first_binding_json IS NULL OR l.status <> 'ACCEPTED'
      OR NOT (l.run_id <=> l.first_binding_json->>'$.runId')
      OR NOT (l.run_id <=> l.receipt_json->>'$.runId'));

SELECT s.id, s.task_id, s.purpose, j.id AS job_id, j.state, j.model_id,
       s.routing_snapshot_json->>'$.modelId' AS planned_model
FROM afv_generation_submission s LEFT JOIN afv_remote_generation_job j ON j.submission_id = s.id
WHERE s.project_id = @project AND s.created_at >= @cut
 AND (j.id IS NULL OR s.purpose IS NULL OR s.routing_snapshot_json IS NULL
      OR NOT (j.model_id <=> s.routing_snapshot_json->>'$.modelId')
      OR NOT (j.input_json->>'$.modelId' <=> s.routing_snapshot_json->>'$.modelId')
      OR NOT (j.input_json->>'$.dialect' <=> s.routing_snapshot_json->>'$.dialect') AND s.kind = 'VIDEO');

SELECT b.resource_type, b.resource_id, b.field_name, b.media_id, b.purpose, m.purpose
FROM afv_media_binding b JOIN afv_media_resource m ON m.id = b.media_id
WHERE m.project_id = @project AND (NOT (b.purpose <=> m.purpose)
 OR (b.field_name IN ('videoUrl','generatedVideoUrl','composedVideoUrl','bgmAudioUrl','bgmSfxAudioUrl')
     AND (m.purpose IS NULL OR m.purpose NOT IN ('ORIGINAL_SOURCE','FORMAL_PRINCIPAL_SHOOT'))));
```

- 仅在不可变原请求、主体、项目、作业、目标版本、价格和回执都可唯一对应时补账。历史主体为 legacy 的记录不可转给当前凭证。已接单但账本未完成时按原 runId、远端任务号及供应商流水对账，核对额度仅记一次。不可确认是否接单时继续保闸并转人工核查，禁止重发。
- 补账用独立审核的离线批次，逐笔保留原值、证据来源、复核人和批次号。下面示例只把已核实的源用途复制到同一条空绑定。先预览并在副本回滚，实际提交须核对受影响行数等于已审批清单长度。严禁从现有镜头或当前默认模型倒填旧修订和旧计划。

```sql
START TRANSACTION;
UPDATE afv_media_binding b JOIN afv_media_resource m ON m.id = b.media_id
SET b.purpose = m.purpose
WHERE m.project_id = @project AND m.id = @verified_media
 AND b.resource_type = @verified_type AND b.resource_id = @verified_target
 AND b.field_name = @verified_field AND b.resource_version = @verified_revision
 AND b.purpose IS NULL AND m.purpose = @verified_purpose;
SELECT ROW_COUNT() AS verified_rows;
ROLLBACK;
```

## 3. 无凭证的旧审批强制重审

```sql
SELECT id, category, target_kind, target_id FROM afv_decision_inbox
WHERE project_id = @project AND status = 'APPROVED_LOCKED'
 AND (target_version IS NULL OR approval_scope IS NULL
      OR dependency_digest IS NULL OR evidence_snapshot_json IS NULL);
SELECT id, episode_id FROM afv_table_read_session
WHERE project_id = @project AND human_approved = 1
 AND (target_version IS NULL OR NOT (approval_scope <=> 'AUDIO_TABLE_READ')
      OR dependency_digest IS NULL OR evidence_snapshot_json IS NULL);
SELECT shot_id FROM afv_shot_tier_routing_plan WHERE project_id = @project
 AND (purpose IS NULL OR target_version IS NULL OR plan_version IS NULL
      OR frozen_quote_json IS NULL OR routing_digest IS NULL);
```

新导入原件在暂存登记时标为 ORIGINAL_SOURCE，正式加工输出为 FORMAL_PRINCIPAL_SHOOT。二者允许用于正式加工。预演、样声、引导帧、独立视频与未知用途不得直接晋级。旧库用途为空的就绪图片允许编辑封面、图片和首尾帧、解除绑定和完成在途回填，绑定用途保留空值。复制、正式加工及晋级仍须有可靠来源，缺证时须隔离并重新取得原件或重新制作。禁止将空用途整批改为原件。跨项目复制保留用途，复制后仍须按原用途验收。检查旧补拍候选、已完成试剪的母版、存量音效和配乐、金库快照与合成队列，逐笔确认后才可应用。

上述查询只找明显缺失。所有候选都要用服务端当前依赖复验，记录缺失门禁。原片、参考矩阵、角色声线或脚本依赖不可证明时隔离旧媒体，重建参考包与八槽规范，重新渲染预演和听审，由有权人员在决策台确认，再编制路由。旧状态位、MCP 写权限、自报 gateCodes 均不能作为补签依据。仅价格变化时复查预算和路由，保留未漂移的听审。混版旧提交快照为空且尚未发送时不得补猜并启动。

## 4. 排空、退场和开流

1. 用受允许网段和运维只读 Bearer 凭据访问 `GET /api/ops/queue-summary`。逐次保存 checked_at、数据库与 Redis 健康状态、媒体任务状态、远端 permit_held_count、过期租约、超时数、提交状态及异步发件箱数量。监督事件单独核查下表，不能只看汇总接口。
2. 对冻结时记录的旧实例作业逐笔核销。未发送任务确认取消或被保闸拒绝，已发送任务按供应商编号继续轮询和接收。UNKNOWN_SUBMISSION、NEEDS_REVIEW、死信和无主租约逐笔登记并阻止开流。不得通过手工清零计数、删除任务或跳游标消除告警。

```sql
SELECT j.state, j.phase, COUNT(*) AS jobs, SUM(j.permit_held) AS permits
FROM afv_remote_generation_job j WHERE j.project_id = @project
GROUP BY j.state, j.phase;
SELECT status, COUNT(*) AS events, MIN(id) AS first_id, MAX(id) AS last_id,
       MIN(next_attempt_at) AS next_attempt, MIN(locked_at) AS oldest_lock
FROM afv_event_outbox WHERE project_id = @project AND status <> 'DELIVERED'
GROUP BY status;
SELECT locked_by, COUNT(*) FROM afv_event_outbox
WHERE status = 'PROCESSING' GROUP BY locked_by;
```

3. 核对每个消费者 ACK 与业务落库，按 eventId 去重补拉晚提交空洞。撤掉旧版本路由、消费者、启动项和定时拉起配置。确认旧版本副本数及新心跳为零。跨过最长租约、最大退避和至少两个轮询周期再检查一次，旧写入增量、未解释差异和占用许可均应为零。
4. 入口仍隔离时，将一组新实例作为唯一生成消费者。管理员写入 `{"generation_dispatch_guard":"false"}`，限定一个试点项目，核对订单双写、原请求重放、模型、方言、参数、报价、事件和实际额度，再逐批开放。系统覆盖全实例生效，灰度隔离由入口与消费者控制。禁止向旧写端分流。

## 5. 应急回退演练

- [ ] 立即撤掉新生成流量并写入系统保闸 true。核对所有副本返回 DISPATCH_GUARD_ACTIVE，未新增远端意图或扣费。已经交给供应商的请求继续按旧号查收。
- [ ] 以同一主体和 requestId 复播原作业，核对旧修订和原回执。改变目标或关键输入须冲突，缺目标不得推断。验证准入只读复查、状态查询、密文读和事件 ACK 正常。
- [ ] 回退仅选择已验证的密文双读、密文写且具备保闸能力的制品。无合格制品时保持新版本停发和只读对账，禁止切回明文写端。数据库保留扩展列及新表。
- [ ] 两次排空复查通过，复核负责人签字后恢复试点和正式流量。归档变更窗口、镜像摘要、差异处置、开关变更与复验结果。此清单描述待执行的环境操作，不表示生产已经切流。
