---
name: fusion-multi-model-orchestration
description: 编排融光项目从想法、梗概、叙事知情权图谱、整季并行排产、剧集圣经、多视角定妆锚点与机位感知参考包、2.5D 舞台走位双关键帧、S/A/B 多模型方言路由、8 维视频提示词、前置 Table Read 听审与 2D Animatic 预演、审美校准 VLM 预审、L1.5 亚镜头微创与漫剧原生分格动效、多轨声景 -16 LUFS 母带、跨集世界状态防漂移雷达、10 秒拍板简报与全局导演手令、多端安全区发行包到观众留存时间码归因飞轮的 AI-Native 制作流程。用于需要 GPT 导演、独立 worker、唯一复用 agy Gemini 评审会话和 Fusion MCP（139 个监督与 AI-Native 工具，全仓 215 个 MCP 工具）协同的项目。
---

## 角色分工表

| 工序 | 谁来做 | 用什么模型 | 输入 → 产出 |
| --- | --- | --- | --- |
| 想法 | 创意 worker | Codex / GPT | 用户需求 → 创意简报与范围（绑定 `Production Run`） |
| 故事梗概 | 编剧 worker | Codex / GPT | 创意简报 → 全季梗概（`SYNOPSIS` 里程碑锁稿） |
| 单集剧本与叙事知情权 | 编剧 worker | Codex / GPT + Fusion MCP | 锁定梗概、集数 → 全集剧本 + 留存契约/节拍/伏笔/知情权矩阵（`fusion_narrative_contract_upsert`、`fusion_narrative_beat_upsert`、`fusion_foreshadow_ledger_upsert`、`fusion_epistemic_state_upsert`）并通过 `fusion_narrative_gate_evaluate` 复算、`fusion_narrative_gate_commit` 提交与 `EPISODE_SCRIPT` 锁稿 |
| 整季并行排产与沙盒 | 排产 worker | Codex / GPT + Fusion MCP | 已锁圣经与集数 → `fusion_season_batch_dry_run` 零算力试算报告 + `fusion_season_batch_create_and_start` 启动 DAG 批次，多 worker 通过 `fusion_season_dag_claim_next` / `fusion_season_dag_node_complete` 并行扇出，共享资产标脏自动或显式触发 `fusion_season_circuit_trip` / `fusion_season_circuit_recover` |
| 视觉资产、场景提取与剧集圣经 | 提取 worker | Codex / GPT + Fusion MCP | 全部剧本 → 资产/场景清单 + 跨集跨场角色变体（`fusion_bible_variant_upsert`）+ 场次 `SceneRig`（`fusion_bible_scene_rig_upsert`）+ 跨集世界状态基线（`fusion_world_state_delta_apply`） |
| 视觉资产、场景提示词 | 提示词 worker | Codex / GPT + Fusion MCP | 清单、圣经上下文包（`fusion_context_pack_get`）、精简工序工作台（`fusion_workbench_checkout` 自动注入参考包/Table Read/避坑记忆/防流失策略）、审美记忆（`fusion_aesthetic_context_get`）→ 逐项生图提示词 |
| Fusion 资产同步与多视角定妆矩阵 | 同步 worker | Codex / GPT + Fusion MCP | 资产、提示词、目标租约 → 项目资产与子资产 ID、血缘图同步（`fusion_lineage_sync`）+ 多视角定妆矩阵（`fusion_anchor_matrix_upsert` / `fusion_anchor_matrix_completeness_gate`）+ 真实身高比例板（`fusion_scale_lineup_compose`） |
| Fusion 单张或批量生图 | 生图 worker | Codex / GPT + Fusion MCP（项目图像模型） | 已同步资产（关键锚点可走 `fusion_tournament_*` 2–4 路探索赛马）→ 定妆照/场景主视觉媒体 ID 与 `ASSET_LOOKDEV` 锁稿 |
| 分镜草案、舞台走位、参考装配与对白表演谱 | 分镜 worker | Codex / GPT + Fusion MCP | 全集剧本、圣经 `ContextPack`、高胜率配方（`fusion_shot_recipe_recommend`）→ `fusion_shot_plan_validate` 接力链 + `fusion_world_state_continuity_gate` 跨集连续性门禁 + 2.5D 舞台走位与双关键帧（`fusion_stage_blocking_upsert`、`fusion_stage_blocking_validate_scene`、`fusion_stage_keyframe_pair_compose`、`fusion_stage_blocking_get`）+ 机位感知参考包（`fusion_view_aware_ref_pack_compile` / `fusion_view_aware_ref_pack_get`，闭环 I 自动承接 `World-State`）+ 对白表演谱与声学空间（`fusion_performance_dialogue_route`、`fusion_voice_cast_upsert`、`fusion_dialogue_audio_bind`、`fusion_vocal_acting_score_upsert`、`fusion_scene_acoustic_rig_upsert`） |
| 前置 Table Read 听审与 2D Animatic 锁稿 | 预剪 worker | Codex / GPT + Fusion MCP | 已测时长配音 + 表演谱 → `fusion_vocal_prosody_emotion_gate` PCM 情绪能量校验 + `fusion_table_read_render` 整集混音与 `-250ms` 抢白叠音预览 → `fusion_table_read_request` 送签，人类总导演独立锁定节奏 + `fusion_animatic_render` 合成 2D 预演并提交 `ANIMATIC_PRE_VIZ` 锁稿 |
| 8 维视频提示词与 S/A/B 多模型方言路由 | 提示词 worker | Codex / GPT + Fusion MCP | 锁定分镜、圣经、机位感知参考包、死胡同避坑记忆（`fusion_dead_end_memory_record_or_list`）、高胜率 `ShotRecipe` → `fusion_video_prompt_compile` + `fusion_video_prompt_completeness_gate` 门禁 → `fusion_model_profile_list` / `fusion_model_profile_upsert` + `fusion_shot_tier_classify_and_route`（B 级静帧过渡可走 `fusion_shot_b_tier_25d_render`） |
| Fusion 分镜同步 | 同步 worker | Codex / GPT + Fusion MCP | 分镜、8 维提示词与接力契约 → 镜头 ID、版本、血缘边与读回结果 |
| 视频生成、亚镜头微创、漫剧动效与声景母带 | 提交与预审 worker | Codex / GPT + Fusion MCP（多模型路由/H3） | 已锁 Animatic/Table Read 的镜头 → `runId` 回填、故障降级回报（`fusion_shot_route_report_outcome`）、FFmpeg 预检（`fusion_media_precheck_run`）、口型校验（`fusion_performance_lipsync_verify`）、审美校准 VLM 预审（`fusion_vlm_critic_evaluate`）、分级自动驾驶（`fusion_autonomy_policy_upsert`、`fusion_autonomy_gate_evaluate`）、L1.5 亚镜头微创与零算力漫剧原生分格动效（`fusion_subshot_surgery_plan_create`、`fusion_subshot_surgery_splice_execute`、`fusion_manga_fx_spec_upsert`、`fusion_manga_fx_render`、`fusion_manga_fx_spec_get`）、声景母带（`fusion_soundscape_cue_register`、`fusion_soundscape_cue_search`、`fusion_soundscape_mix_plan_upsert`、`fusion_episode_master_render`）与 `fusion_golden_drift_evaluate` 防漂移熔断雷达 |
| 拍板简报、导演手令、商业投放与留存飞轮 | 总导演与发行 worker | Codex / GPT + 人类总导演 + Fusion MCP | 升级单 → 10 秒简报（`fusion_executive_brief_generate_or_get` / `fusion_executive_brief_choose_option`，闭环 J）+ 全局导演手令（`fusion_director_directive_dry_run` / `fusion_director_directive_execute` / `fusion_director_directive_list`，闭环 K）→ 沉浸看片室（`fusion_screening_workspace_get`）→ 安全区预检与发行包（`fusion_release_safe_zone_precheck` / `fusion_release_bundle_package`）→ 留存时间码回填与幂等归因飞轮（`fusion_retention_telemetry_ingest` / `fusion_retention_attribution_analyze` / `fusion_retention_playbook_recommendations`，闭环 L） |

- 导演使用 GPT 系列模型，只做设计决策、里程碑锁稿、派工、赛马裁定、10 秒简报拍板、全局导演手令下发与 Gate 裁定。查资料、产出正文、写代码、同步、生成、预检、微创缝合、动效合成与母带渲染都由独立 worker 执行。
- 一次制作流程使用一个平台原生 `Production Run`（`fusion_run_create_or_get`）和一个 Orca Run，以及唯一一名 agy Gemini 评审 worker（通过 `fusion_run_bind_reviewer` 绑定唯一评审会话锁）。评审会话独立于执行会话，跨工序和修订轮次原样复用，每次只评一轮。导演依据报告裁定。
- 分镜视频的 Gemini 评审只核验提交回执、确定性 Gate/技术预检/VLM 预审结构化报告与目标对应关系；最终成片、Table Read 音轨与粗剪视频直接交人类在监督决策台审看拍板，评审任务书不包含视频、抽帧或播放链接。

## 平台原生 AI-Native 流水线与事件驱动派工

### 1. 工序精简工作台协议、叙事知情权锁死与整季沙盒排产
- **精简工序工作台协议（`WORKBENCH_CHECKOUT` / `COMMIT_STAGE`）**：执行 worker 进入任一工序前，优先调用 `fusion_workbench_checkout`（指定 `stageCode`、`scopeTargetKey`、`holderId`、`tokenBudget`），一次获取该工序精简 MCP 工具白名单、必过门禁核对单、目标并发写入租约令牌，以及按预算聚合注入的**闭环 I 上下文包**（`deadEndAvoidances` 避坑指令、`worldStateEntry` 入境快照、`viewAwareRefPack` 机位感知参考包与首尾防串脸锚定板、`tableReadReadiness` 听审就绪摘要与 `retentionPlaybook` 防流失编导策略）。完工后必须由原凭证和原 `holderId` 携带检出回执中的 `leaseTokens` 与已完成的 `completedGateCodes` 调用 `fusion_workbench_commit_stage` 提交核对单并安全释放租约（发布 `WORKBENCH_STAGE_COMMITTED` 事件）。
- 开工前由导演或初始化 worker 调用 `fusion_run_create_or_get` 创建/幂等获取平台原生 `Production Run`（含 11 道工序状态机），随后在首次启动唯一 Gemini 评审会话时通过 `fusion_run_bind_reviewer` 锁定唯一 `reviewerSessionId`，防止任何环节误开第二条评审会话。
- **剧本前期叙事与知情权硬门禁**：逐集通过 `fusion_narrative_contract_upsert` 锁定开场 3s 钩子/爽点间隔/纯对白上限/集末断章，用 `fusion_narrative_beat_upsert` 登记 `OPENING_3S_HOOK` / `REVERSAL_PAYOFF` / `CLIFFHANGER_CUT` 等结构化节拍，用 `fusion_foreshadow_ledger_upsert` 管理跨集伏笔投放与回收账本，用 `fusion_epistemic_state_upsert` 维护角色 `UNKNOWN` / `SUSPECTS` / `KNOWS_TRUTH` / `MISLED` 知情权矩阵与防泄露关键词；开工前强制运行 `fusion_narrative_gate_evaluate`（支持 `includeSeasonMap` 与 `includeContextSlice`），拦截未达标钩子、站桩对白与知情权穿帮（触发 `NARRATIVE_EPISTEMIC_BLOCKED` 事件）。
- 自主季计划使用 ORCHESTRATOR 分面。向 `fusion_season_submit` 提交 project（或 projectId）、scriptRef（剧本编号）、policyRef（自治模式或策略编号）、cap、deadline（ISO 8601）、idempotencyKey 和 mode=check。清除 blockers 后带原 planHash 以 run 提交。用 `fusion_season_changes` 传 runId、cursor 和 wait（最多 15 秒），沿用 nextCursor。定调和有声预演由真人逐项核准，Agent 不得代签。
- **整季多集并行排产与跨集熔断**：开工前先调用 `fusion_season_batch_dry_run` 执行零算力沙盒试算（输出算力区间、预算缺口与人类停靠点清单）；经总导演确认后通过 `fusion_season_batch_create_and_start` 启动整季 DAG 批次（配置 `maxParallelEpisodes` 与 `episodeSharedAssetIds`），多 worker 并发调用 `fusion_season_dag_claim_next` / `fusion_season_dag_node_complete` 领活与回填。当某个共享资产因 L3 返修标脏时，系统同事务自动触发跨集血缘实时熔断冻结其他并行集数依赖节点（亦可显式调用 `fusion_season_circuit_trip`），待上游恢复清洁后再通过 `fusion_season_circuit_recover` 精准解冻。
- 关联生产批次时，首次认领携带 `linkedRunId` 和 `runEpoch`。用同一认证凭证回填原 `linkedRunId`、`attempt`、`leaseToken` 和 `runEpoch`。遇到 `STALE_EPOCH_SUPERSEDED` 或 `STALE_ATTEMPT_SUPERSEDED` 后停止原请求，读取当前批次并重新领取。遇到 `FROZEN_UNKNOWN_CHARGE` 后交由管理员核账，禁止重发。
- 项目图像和视频生成可携带 `productionRunId` 和 `runEpoch`。收到 `QUEUED` 时保存原 `runId`，通过 `fusion_generation_get` 查询受理和执行状态。
- 每道工序推进与修订计数统一同步到 `fusion_run_stage_advance`（内置 5 轮上限自动升级至人类决策台），确保平台台账与 Orca Run 双侧一致。
- 跨机或并行写入前必须先通过 `fusion_governance_lease_acquire`（或 `fusion_workbench_checkout`）申请目标级带 TTL 写入租约（长任务用 `fusion_governance_lease_renew` 续期，完工用 `fusion_governance_lease_release` 释放，状态用 `fusion_governance_lease_list` 核查），并在写工具携带原 `holderId`、`leaseToken`（多目标用 `leaseTokens`）及可选 `dispatchId`；已锁稿对象（`LOCKED`）未经人类决策台签发 `overrideToken` 严禁覆写。状态读回使用 `fusion_governance_state_get` / `fusion_governance_state_transition`，模型画像可传 supportedSeconds 指定可购买整秒集合。冻结交付时使用 fusion_decision_submit，传 action=freezeDelivery、episodeId、decisionType=MILESTONE_LOCK、category=EPISODE_CUT 和标题，可传 runId。只发起待办，冻结与签收由授权真人逐项确认。决策单管理使用 `fusion_decision_submit` / `fusion_decision_list` / `fusion_decision_get`，算力漏斗使用 `fusion_observability_funnel_get`。

#### 统一入口与审批边界

- SCRIPT 建档并提交叙事门禁，ASSET_ANCHOR 建立资产，SHOT_PLAN 建分镜和首尾帧，VIDEO_PROMPT 负责配音、听审与预演待签，VIDEO_SUBMIT 提交视频，SURGICAL_REPAIR 发起自愈，MASTER_RELEASE 完成母带。
- 无分面时列出凭证可用工具。使用 `?profile=bootstrap` 或 `X-Fusion-Profile: orchestrator` 引导，使用 `?stage=SCRIPT&role=writer` 展开。工序名也可作角色名，审阅角色 `reader`、`reviewer` 只读。已检出工序持续缩权，先提交或中止再切换工序。项目凭证不能执行管理员签收和简报拍板。
- `fusion_tool_catalog` 可按 role、stage、keyword 查询。领取、提交、订阅分别调用 `fusion_work_claim`、`fusion_work_submit`、`fusion_work_subscribe`。顶层传 projectId、requestId、租约、tool（完整工具名）和 arguments（原工具业务字段）。领取支持租约申请与工作台检出，订阅支持注册、拉取、确认。生成和提交可显式共享 businessIntentKey，同项目同键重放原回执，改参须换键。交接 `fusion_work_handover` 传 runId、runEpoch、summary 与 UTF-8 原文 SHA-256 小写十六进制 summaryDigest，省略 action 时沿用摘要校验。
- `fusion_narrative_gate_evaluate` 只读，`fusion_narrative_gate_commit` 按 episodeNumber、episodeId、契约 expectedVersion 持久化。听审和预演分别用 `fusion_table_read_request`、`fusion_animatic_request` 传 runId、episodeId 或 manifestId 以及听审 targetVersion 或清单版号 expectedVersion。释放目标租约后等待真人复核 decisionVersion、targetVersion、dependencyDigest，按 DECISION_RESOLVED 续跑。禁止代签。自愈 `fusion_self_heal` 需有效镜头租约，最多两轮，候选仍需复审。
- `X-Fusion-Envelope: compact` 只回结构化结果，聚合详情裁剪为摘要。按 status、reason、nextAction、retryable、retryAfterMs、evidenceRefs 处理，未知扣费先核账。

#### 分块媒资和异步协作

- 用 `profile=MEDIA` 发现 `fusion_media_transfer`。在工作台中，资产、视频提示词、母带工序可分块上传，各工序均可读取托管媒体。UPLOAD_INIT 提交 fileName、mimeType、totalBytes、sha256，按返回的 chunkSize 对原件分块。UPLOAD_CHUNK 按 transferId、从零起的 chunkIndex、Base64 data 上传。UPLOAD_COMPLETE 按 transferId 核验并登记。每个操作使用独立 requestId，同块重传内容须相同。单文件最多 95 MiB，会话一小时有效。
- 用 `fusion_media_get` 获取 byteSize、chunkCount、sha256。按 chunkIndex 或 `fusion://projects/{projectId}/media/{mediaResourceId}/chunks/{chunkIndex}` 取回全部字节，在上下文外拼装，复算 SHA-256 并用 ffprobe 验收。
- `fusion_work_subscribe` 包装 `fusion_event_outbox_pull` 时可传 afterCursor、waitMs（最多 25000）。DISPATCH_PLAN_SETTLED 只表示派发结果，`MEDIA_GENERATION_TERMINAL` 记录媒体终态和产物，GENERATION_COMPLETED 是质检结论。按 agentRunId 关联派发回执，stage=GENERATION 表示生成结束，stage=WRITEBACK 表示已回填镜头或资产。游标过期后按 snapshot.generations 恢复任务，从 watermarkEventId 续读。
- `fusion_work_claim` 包装 `fusion_season_dag_claim_next` 时可按 roleQueue 筛选。续期传 action=RENEW、nodeId、workerId、attempt、leaseEpoch、runEpoch 和顶层 leaseToken。交接使用 `fusion_work_handover` 的 CREATE、ACCEPT、GET、CANCEL，创建时带 taskRef、toRole、evidenceVersion、摘要字段与批次代次，可选 toPrincipalKey 和 ttlSeconds。其他动作传 handoverCode。接收方须在目标对应的工作台签收，签收后仅可在有效期内查询该任务。

#### 租约、工作台与受理回执

- 平台以登录用户、团队及 MCP 凭证确定授权主体。Web 与 MCP、同一账号的不同凭证相互隔离。同一凭证内各 worker 使用不同且稳定的 `holderId`。凭证被撤销或失去项目编辑权限后不得继续执行或重放写请求。
- 只有申请、续期与工作台检出成功时才会返回租约令牌及编号。使用同一主体、持有者与令牌续期、自释或写入。REST 写入通过 `X-Fusion-Holder-Id` 和 `X-Fusion-Lease-Token` 提交，多枚令牌用逗号分隔。工作台提交或中止时回传检出的令牌列表，查询会话须指定 `holderId`。
- 租约列表和目标治理快照只读回 `leaseId`、`targetKey`、`holderId`、用途、状态、到期时间和归属等公开摘要。工作台列表只返回当前主体及执行者的会话和 `leaseIds`。仅项目管理员可在 Web 按 `leaseId` 强制释放。私密回执仅由执行者保管，禁止写入任务书、提示词、日志或 Git。
- 幂等键由项目、授权主体、操作与 `requestId` 组成。重试保留原编号及业务参数，`projectId`、`requestId`、`holderId`、`dispatchId`、`overrideToken` 不参与业务指纹。租约及工作台回执仍绑定原执行者。相同请求处理中返回 `REQUEST_IN_PROGRESS`，稍后原样重试。已受理时重放回执，明确拒绝后按原请求重试，资金意图结果未知时先查单。参数冲突返回 `IDEMPOTENCY_CONFLICT`，更改业务参数应换新编号。生成任务须使用提交它的凭证查询。
- 七个工作台工序使用服务端白名单，全仓 215 个唯一工具，其中监督工具 139 个，Outbox 共 32 类事件。可选字段传入 JSON 空值按省略处理，整数参数不得传入浮点数或字符串，编号仍遵守工具声明的十进制字符串格式。

### 2. 跨集世界状态防漂移、多视角定妆锚点与上下文聚合
- **跨集 `World-State` 连续性硬门禁与 `Golden Drift` 熔断雷达**：每集开工与收官必须调用 `fusion_world_state_delta_apply` 登记位置/变体/伤势/道具/关系张力变更并确定性结算 `EXIT` 快照与 SHA-256 指纹；跨集切换前强制通过 `fusion_world_state_continuity_gate` 校验 `Ep(N).EXIT` 与 `Ep(N+1).ENTRY`，硬拦截 `PROP_RESURRECTED`、`INJURY_RESET`、`LOCATION_TELEPORT` 与 `VARIANT_MISMATCH`。母带渲染前自动核对身份、色盘、声线、道具和知情权。手动调用 `fusion_golden_drift_evaluate` 可指定 `episodeId` 与角色资产 `characterId`。泄密、异常换声或道具错位始终停驾。仅评分超阈时默认停驾，指定 `haltAutopilotOnTrip=false` 可只告警。两种情况均发布 `GOLDEN_DRIFT_CIRCUIT_TRIPPED`。
- 续季交接使用 `fusion_season_canon_handover`，核对正史清单中的知情权、伏笔、锚点、声线、规则和配方映射。规则角色使用资产条目编号。
- 在 SURGICAL_REPAIR 用 `fusion_critique_rule_draft` 从画框批注或看片批注起草规则，填写正反例、集数、角色、场景和互斥域。用 `fusion_critique_rule_query` 执行 LIST、GET、REPLAY 或 COMPLIANCE_STATS。未验证记录不计入遵循率。冲突时暂停执行，交由项目管理员在站内独立签署或停用规则。
- **死胡同避坑记忆库**：每次 Gate 驳回、预审失败或返修踩坑时调用 `fusion_dead_end_memory_record_or_list` 按作用域与失败签名去重累加踩坑次数，避坑指令将自动注入后续 `fusion_workbench_checkout` 上下文包。
- **多视角定妆完备度门禁与机位感知参考包（闭环 I）**：关键角色变体与道具必须调用 `fusion_anchor_matrix_upsert` 登记正视/3/4 侧视/背视/表情九宫格/道具细节托管媒体 ID 与真实 `heightCm`，通过写工具 `fusion_anchor_matrix_completeness_gate`（受 `requestId`、租约与治理保护，支持可选 `holderId` / `dispatchId` / `overrideToken`）按机位方位角、景别与镜头分级校验并落库门禁结果，并用 `fusion_scale_lineup_compose` 在事务外由 Java2D 合成角色身高比例尺标定板。分镜参考装配统一调用 `fusion_view_aware_ref_pack_compile`（未显式强制覆盖变体/道具时自动读取本集 `World-State` `ENTRY` 或最新已结算 `EXIT` 的 `activeVariantId` 与 `propInventory` 优选定妆槽位，合成防串脸首尾锚定板），读回使用 `fusion_view_aware_ref_pack_get`。
- 提取、分镜、提示词和返修工序禁止手工拼凑零散上下文，统一调用 `fusion_context_pack_get`（可设 `tokenBudgetChars` 自动裁剪），一次拉齐剧本片段、角色变体、场次 `SceneRig`、邻镜尾帧接力契约、项目审美记忆、未解决缺陷、Top-K 高胜率 `ShotRecipe`、`narrativeEpistemicSlice` 与 `stageBlockingSummary`。
- 关键创意锚点在发散探索期使用 `fusion_tournament_create` / `fusion_tournament_candidate_submit` 跑 2–4 路并行赛马（独立计入探索预算池，可用 `fusion_budget_pool_status` 核对双池余量）；人类通过 `fusion_tournament_resolve` 裁定胜出分支并吸收特征后自动沉淀至审美记忆标杆库与 `ShotRecipe` 飞轮。

### 3. 防割裂分镜、2.5D 舞台走位、前置 Table Read 听审门禁与 S/A/B 路由
- 分镜拆场工序必须先调用 `fusion_shot_plan_validate` 校验单节拍遵循时长窗口（推荐 2.0s–5.0s）及显式连续性接力契约（`TAIL_TO_HEAD_FRAME` / `AXIS_EYELINE_MATCH_CUT` / `AUDIO_JL_BRIDGE`）。
- **2.5D 舞台走位与首尾双关键帧锚定**：对白与正反打场次必须调用 `fusion_stage_blocking_upsert` 登记角色平面坐标、朝向、持物手与机位视锥，调用 `fusion_stage_blocking_validate_scene` 拦截 180° 越轴跳轴（`STAGE_AXIS_CROSS_BLOCKED`）；通过 `fusion_stage_keyframe_pair_compose` 合成双联空间引导图，后续用 `fusion_stage_blocking_get` 读回。
- 听审提交返回 `renderJobId` 和 `renderKind=TABLE_READ`。使用 `fusion_event_outbox_pull` 轮询，完成后用 `fusion_table_read_approve_or_get` 的 GET 读取会话版本，再发起听审。
- **视频生成前 1 分钟 `Table Read` 听审门禁**：对白场次先调用 `fusion_performance_dialogue_route` 指定口型模式，通过 `fusion_voice_cast_upsert` / `fusion_dialogue_audio_bind` 绑定配音后，调用 `fusion_vocal_acting_score_upsert` 录入可执行对白表演谱（情绪标签、唤醒度、语速、气口、`-250ms` 抢白叠音模式），调用 `fusion_scene_acoustic_rig_upsert` 配置场次声学空间（混响干湿比、高/低通滤波与距离衰减）。强制通过 `fusion_vocal_prosody_emotion_gate`（事务外解码 PCM 测算 RMS 与动态范围，拦截情绪能量错位台词），随后调用 `fusion_table_read_render` 生成整集声学滤波与抢白叠音混音预览，用 `fusion_table_read_approve_or_get` 的 GET 查询听审版本，经 `fusion_table_read_request` 送签。真人在站内或绑定的 Orca 渠道签收，系统发布 `TABLE_READ_APPROVED` 和 `DECISION_RESOLVED`。
- **8 维提示词编译与 S/A/B 异构多模型路由**：先通过 `fusion_video_prompt_compile` 编译 8 维槽位并强制通过 `fusion_video_prompt_completeness_gate`（≥ 85 分，0 BLOCKER）；随后调用 `fusion_model_profile_list` / `fusion_model_profile_upsert` 与 `fusion_shot_tier_classify_and_route` 执行分级与方言编译（B 级静帧过渡镜走 `fusion_shot_b_tier_25d_render`，故障回报走 `fusion_shot_route_report_outcome` 触发 `MODEL_ROUTE_DEGRADED` 自动降级）。
- **生视频前必经 Animatic 里程碑**：调用 `fusion_timeline_manifest_upsert` 建声明式时间线并调用 `fusion_animatic_render`（`submitMilestoneLock: true`）产出 2D Animatic 预演，待人类在决策台批准 `ANIMATIC_PRE_VIZ` 锁稿后再放行批量视频生成。

### 4. L1.5 亚镜头微创、零视频算力 Manga-FX、10 秒简报舱、全局导演手令与声景母带
- 视频出片回填后，按序执行：`fusion_governance_gate_check` → `fusion_media_precheck_run`（读回 `fusion_media_precheck_get`）→ `fusion_performance_lipsync_verify` → 审美校准 VLM 连续性预审（`fusion_vlm_critic_evaluate` / `fusion_vlm_critic_get`）→ `fusion_autonomy_policy_upsert` / `fusion_autonomy_gate_evaluate`（人类推翻 VLM 结论时必须调用 `fusion_taste_calibration_record` / `fusion_taste_calibration_pack_get` 沉淀校准标尺，发布 `TASTE_CALIBRATION_UPDATED`）。
- **总导演 10 秒简报舱与闭环 J（`OPTION_A_SALVAGE` → L1.5 亚镜头手术 → 时间线热替换）**：异常升级单提交决策台后，总导演调用 `fusion_executive_brief_generate_or_get` 查看量化冲突摘要与 3 张方案卡；`fusion_executive_brief_choose_option` 与涉及破锁的 `fusion_director_directive_execute` 仅限人类项目管理员在 REST 控制台审批裁定（MCP 或非管理员编辑调用将返回 `403 HUMAN_APPROVAL_REQUIRED`）。总导演选定 `OPTION_A_SALVAGE`（零/低算力抢救）时，同事务自动创建/关联 `L1.5` 亚镜头手术计划并返回 `surgeryPlanId`（发布 `EXECUTIVE_BRIEF_RESOLVED` 事件）。执行 worker 随后调用 `fusion_subshot_surgery_plan_create` 提取黄金保留段末帧锚点，再通过 `fusion_subshot_surgery_splice_execute`（`applyToTimeline: true`）完成断点续接/黑白打击闪帧遮罩/变速裁切并原子热替换粗剪时间线（发布 `SUBSHOT_SURGERY_SPLICED` 事件），免去整镜重生成。
- **零视频算力 `Manga-FX` 漫剧原生分格动效层**：通过 `fusion_manga_fx_spec_upsert` 声明斜切双人/三格推进/画中画布局、放射/斜向速度线、冲击黑白闪帧、震屏曲线、拟声花字与情绪调色预设（`MEMORY_DESAT_COOL` / `AWAKEN_CRIMSON_CONTRAST` / `DREAM_SOFT_BLOOM`），调用 `fusion_manga_fx_render`（`applyToTimeline: true`）在事务外渲染成片并同步热替换时间线（发布 `SUBSHOT_SURGERY_SPLICED`），查询使用 `fusion_manga_fx_spec_get`。
- **全局导演手令与闭环 K（Dry-Run → 统一破锁批量联动漫剧 LUT/动效 + 声学预设）**：跨集批量修订必须先调用 `fusion_director_directive_dry_run` 做零副作用预演，核对命中目标数、撞锁数量与预估积分/时长 delta；经确认后由人类项目管理员触发 `fusion_director_directive_execute`（Phase 4B 写工具均支持可选 `holderId` / `dispatchId` / `overrideToken`；服务端事务内实时重算锁稿数，撞锁时须人类审批且显式传 `confirmBreakLocks: true`），按全局锁序（最先锁全可达 `afv_target_governance` 闭包）在统一 `batchOverrideToken` 下同步更新分镜、批量 upsert `afv_manga_fx_layer_spec`（标脏待重渲染）并按场次联动 `afv_scene_acoustic_rig`，单事务仅发布 1 条 `DIRECTOR_DIRECTIVE_EXECUTED` 聚合事件，台账使用 `fusion_director_directive_list` 查询。
- 复检先看最新报告的证据等级、必检缺项、窗口时间码和逐项禁忌。出现降级、缺项、禁忌失败或未知时交人工处理。真实复检通过后仍须满足本项目、本评测版本的盲标和留出集门槛。
- 预演、粗剪和母版异步返回 `renderJobId` 和 `QUEUED`。通过 `fusion_event_outbox_pull` 传入编号和 `renderKind`（`ANIMATIC_2D`、`ROUGH_CUT` 或 `MASTER`）查询，或订阅 `RENDER_TERMINAL` 等待终态。完成后再申请锁稿。母版质检通过后由项目管理者确认交付，缺镜或质检阻断须修正后重新送审。
- 正式渲染前由项目管理者冻结分集交付快照，总导演核对镜头、台词和媒资后签署同一快照编号与摘要。收到 `DELIVERY_SNAPSHOT_STALE` 或 `SIGN_OFF_INVALIDATED` 时停止提交，重新送审。MCP 凭证不能代签。
- **三级微创返修与声景 `-16 LUFS` 母带**：问题镜提交 `fusion_repair_annotate_and_compile`（查询/确认使用 `fusion_repair_prescription_list` / `fusion_repair_prescription_ack`）：L1 零算力裁剪走 `fusion_timeline_hot_swap_shot` / `fusion_timeline_render_rough_cut` / `fusion_timeline_resolve_timecode`；L2 锁 seed 锁锚点微创重修；L3 沿血缘标脏触发跨集熔断并消费 `fusion_lineage_manifest_get`。母带渲染使用 `fusion_soundscape_cue_register`、`fusion_soundscape_cue_search`、`fusion_soundscape_mix_plan_upsert`、`fusion_episode_master_render`（发布 `EPISODE_MASTER_RENDERED`），直通 `fusion_screening_workspace_get` 沉浸看片室。
- 每次产出与返修通过 `fusion_trajectory_record` / `fusion_trajectory_diff_get` 记录演化轨迹；一次过审标杆或赛马胜出镜头调用 `fusion_shot_recipe_distill` 沉淀 8 维配方，复用后通过 `fusion_shot_recipe_feedback` 升降权，并通过 `fusion_flywheel_metrics_get` 追踪跨集一次过审率与单镜成本改善。

### 5. 多端商业投放安全区发行包与观众留存时间码归因飞轮（闭环 L）
- **安全区预检与商业发行包**：面向抖音/红果/快手/ReelShort（9:16）及 B 站（16:9）交付前，先调用写工具 `fusion_release_safe_zone_precheck`（受 `requestId`、分集租约与锁稿治理保护，支持可选 `holderId` / `dispatchId` / `overrideToken`）在事务外完成 FFprobe 画幅核验、字幕死区与主体 ROI 遮挡风险测算、生成 Java2D 热区预览图并落库发行包预检状态；确认达标后调用 `fusion_release_bundle_package` 产出含热区预览图、3 张标题花字封面候选、3 秒 FFmpeg 实裁钩子导流片 MP4 与合规敏感词/模型溯源清单的发行包（发布 `RELEASE_BUNDLE_PACKAGED` 事件）。
- **观众留存时间码归因飞轮（严格净差值幂等）**：平台上线后调用 `fusion_retention_telemetry_ingest` 回填单集真实留存时间码曲线、3 秒钩子留存率、完播率与付费转化率；随后调用 `fusion_retention_attribution_analyze`（`writeBackRecipeWeights: true`）按时间码精确归因回具体镜头、`VIRAL_HOOK_PEAK` / `HIGH_HOLD` / `DRAG_ZONE` / `DROP_OFF_SPIKE` 与关联 `ShotRecipe`。同一 `(telemetryId, shotId)` 重复执行归因严格按净差值更新（先回滚上次已应用的权重增量再写入新增量），绝不重复叠加双倍权重；产出的防流失编导策略可通过 `fusion_retention_playbook_recommendations` 查询并在闭环 I 中自动回流至后续创作 worker 的 `fusion_workbench_checkout` 上下文包。

### 6. 第五轮路线 A 的工序与审批

先按 Stage-Scoped Workbench 领取租约。七个工序沿用各自的门禁清单，每次只用本工序的 白名单工具。切换前提交清单并释放租约。下表列出新增工具的使用时机。

| 工序 | 操作和放行条件 |
| --- | --- |
| SCRIPT | **闭环 M**。用 `fusion_script_ir_compile_and_gate` 核对开场冲突、可见动作、口播、连续静态对白与新增角色、场景、道具上限。参考本项目留存划走反模式和同一归属空间 IP 金库的定妆矩阵、声学舞台复用建议。超预算先修稿，建议不抵扣预算。门禁通过后按版本调用 `fusion_script_ir_lock_and_derive`，仅人类管理员或分集一次性授权可同事务锁稿、派生 NarrativeBeatGraph 和待提取资产草案。 |
| SHOT_PLAN | **闭环 N**。用 `fusion_action_sequence_upsert_and_gate` 检查 3–10 个连续镜头的跨镜动势守恒。超过 120° 的反向须明确碰撞反转或甩镜过渡。矢量只进入 8 维提示词动作槽位，直喂 H3 的首尾帧保持干净像素。门禁通过并有原片后，`fusion_action_hitstop_render` 使用 FFmpeg 零视频算力变速抽帧，Hit-Stop 顿帧对齐漫剧闪帧、震屏时刻或音效峰值。 |
| VIDEO_PROMPT / VIDEO_SUBMIT | **闭环 O**。通过 `fusion_phase5a_overview_get` 只读核对动作与复审记录。在原 ProductionRun 内调用 `fusion_run_delta_review_compile`，首轮存指纹，后续只交变化、阻塞项与下游回执。未变已通过项保留摘要，低变更轮实测降噪目标 ≥75%。唯一评审会话指纹不匹配返回 409，禁止另开会话。只有人类管理员可重置会话。阻塞项未清零时不得提交 `PASSED`。 |
| VIDEO_SUBMIT | H3 默认锁定。用 `fusion_provider_gateway_execute_or_record` 记录通道健康，同模型换端点，跨模型只允许该镜头已授权的分级白名单，越权返回 403。安全词只转写重试副本，用 `originalPromptSha256` 核对原稿零篡改。重试耗尽转人类拍板。通过 `fusion_phase5b_overview_get` 只读核对分集、审片单、金库和交接记录。 |
| SURGICAL_REPAIR | `fusion_attention_triage_build` 生成 90 秒三色审片。绿灯看三帧胶片墙，动势阻断或待重验的链内镜头不得免审。黄灯保留 S 级主戏全长，主戏合计超过 90000ms 返回 409，先调整分级或时长。红灯只做零算力预修，`paidCreditCost` 必须为 0。未定位局部瑕疵时整镜展示，由导演暂停原片、在首帧后画框指定切点。目标镜头、场次或分集受锁稿保护时，先在决策台解锁或提供对应的一次性 `overrideToken`。调用 `fusion_canvas_redline_to_prescription` 编译 L1.5 或漫剧遮蔽处方，`MOMENTUM_REVERSE` 同时清除所有关联动作链旧成片并置回 PENDING，重新校验后才可合成。拍板契约 `fusion_attention_triage_decide` 仅由人类管理员在 REST 控制台确认，MCP 不可冒充。授权与付费执行分开。 |
| MASTER_RELEASE | **闭环 P**。须具备来源项目编辑权限，方可通过 `fusion_studio_ip_vault_promote` 晋升已签收的角色矩阵、声学舞台、动作漫剧预设或已签收或留存验真的 ShotRecipe。动作预设使用已签收镜头的动效层编号，关联动作链须唯一且动势通过，快照包含时间重映射与顿帧参数。 |
| ASSET_ANCHOR | Studio IP Vault 和续季交接要求源项目与目标项目的 `(ownerType, ownerId)` 完全一致，个人空间为 `ownerType=1`，团队空间为 `ownerType=2`。调用方须可查看来源项目并可编辑目标项目。用 `fusion_studio_ip_vault_fork` 独立深拷贝并保留来源，含动作链时按顺序填写目标连续镜头 `targetShotIds`，动效目标须对应原位置。用 `fusion_season_canon_handover` 将上季锁定终集 EXIT 原子交接为续季首集 ENTRY。跨租户一律返回 403。 |

### 7. 零轮询反应式事件唤醒与 Orca 派工纪律
- 平台在全链路关键状态变迁时同事务写入 `Event Outbox`，覆盖以下全部 **32 类标准事件**：
  - 外部投递：`EXTERNAL_DELIVERY_STATUS_CHANGED`、`EXTERNAL_DELIVERY_ESCALATED`。
  - 编排与治理：`RUN_STAGE_UPDATED`、`REVIEW_REQUESTED`、`GENERATION_COMPLETED`、`CRITIC_SELF_HEAL_REQUIRED`、`DECISION_RESOLVED`、`TOURNAMENT_RESOLVED`、`REPAIR_PRESCRIPTION_ISSUED`、`LINEAGE_DIRTY_PROPAGATED`
  - 叙事、舞台与母带：`RENDER_TERMINAL`、`EPISODE_MASTER_RENDERED`、`NARRATIVE_EPISTEMIC_BLOCKED`、`STAGE_AXIS_CROSS_BLOCKED`
  - 路由、自动驾驶与熔断：`MODEL_ROUTE_DEGRADED`、`AUTONOMY_AUTO_APPROVED`、`TASTE_CALIBRATION_UPDATED`、`CROSS_EPISODE_CIRCUIT_TRIPPED`、`CROSS_EPISODE_CIRCUIT_RECOVERED`
  - 第四轮工作台、防漂移、拍板、手令、投放与微创听审：`WORKBENCH_STAGE_COMMITTED`、`GOLDEN_DRIFT_CIRCUIT_TRIPPED`、`EXECUTIVE_BRIEF_RESOLVED`、`DIRECTOR_DIRECTIVE_EXECUTED`、`RELEASE_BUNDLE_PACKAGED`、`SUBSHOT_SURGERY_SPLICED`、`TABLE_READ_APPROVED`
  - 异步受理和延迟重试完成后，使用 `DISPATCH_PLAN_SETTLED` 获取原作业号、受理状态和下游任务号。
  - 第五轮剧本、通道、拍板与续季交接覆盖 `SCRIPT_IR_LOCKED_AND_DERIVED`、`PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED`、`ATTENTION_TRIAGE_DECIDED`、`SEASON_CANON_HANDOVER_COMPLETED`
- 外部编排器与执行 worker **优先通过 Webhook（`fusion_event_subscription_upsert`，HMAC-SHA256 验签）、SSE 推送流或游标增量拉取（`fusion_event_outbox_pull` + `fusion_event_cursor_ack`）实现零轮询唤醒**，避免频繁全表轮询。
- 在本地 MBP 或目标节点指定导演、执行和评审落点。本机显式用 `--environment local`。评审选定后固定机器、Gemini 模型和会话。
- 每道新工序用 `worker-start --spec-file` 新开一个 Codex 执行 worker。任务书独立可读，包含锁定输入、目标机器、允许操作、产出位置、预期值、核验方法和回报格式。Fusion 工序另附项目 ID、Run ID、对象 ID、租约 `holderId`、授权范围和允许写入的字段。
- 同一 Run 只由一个导演派评审。在 `dev-docs/` 对应需求目录记录 Run ID、平台 `Production Run ID`、唯一评审会话标识、最新评审 Dispatch、锁定版本和每轮裁定。发出前固定产出版本并记为「待回执」，取得回执后补记 Task、Dispatch 和可用的请求编号。
- 首次具备送审条件时，用 `worker-start --run <Run ID> --keep-open --agent antigravity --model <Gemini 模型 ID> --spec-file <评审任务书>` 启动唯一评审会话，并立即调用 `fusion_run_bind_reviewer` 写入唯一评审会话锁。后续等上一轮 `worker_done` 并裁定后复用同一评审会话发送下一轮，严禁另起会话。
- 评审 worker 只读核验本轮，按项一次回报工序、轮次、版本、预期值、实测值、证据和阻塞项，通过 `worker_done` 结束本轮。本轮约定范围全部交付或流程已取消后，按 Orca 指南执行 `worker-release`。

### 8. 单集闭环与只读协作

- 仅全范围写凭证可用 `fusion_project_create`，传入 `name`、`requestId`。项目归属取签发身份，保存回执的 `projectId` 和 `workspace`。
- `fusion_storyboard_frame_generate` 传 `imageModelId`、`frameType`（first 或 last），用途 `purpose` 选 `ANIMATIC_GUIDE_FRAME` 或 `FORMAL_PRINCIPAL_SHOOT`。`fusion_dialogue_tts_submit` 传 `audioModelId` 和可选 `voice`，用途选 `TABLE_READ_VOICE_SAMPLE` 或 `FORMAL_PRINCIPAL_SHOOT`。两者都携带 `projectId`、`shotId`、`expectedVersion`、`productionRunId`、`runEpoch`、稳定 `requestId` 和目标租约。只使用已保存的提示词或台词，通过 `fusion_generation_get` 携带 `jobId` 查询产物，前置件不得进入母带。
- 选择 `X-Fusion-Envelope: compact` 后读取 structuredContent 的 `nextAction` 和 `retryable`。以消费者独立保存已处理位点，断连后携带 Last-Event-ID，收到 `SNAPSHOT_REBUILD_REQUIRED` 时先应用快照再确认新游标。
- `resources/read` 使用项目地址 `fusion://projects/{projectId}/` 加 `runs/snapshots`、`admission/gaps`、`budget-schedule/ledger`、`events/cursors` 或 `lineage-canon/summary`。分页使用 cursor、limit，批次使用 runId。单项目凭证也可用 `fusion://current/`。
- `prompts/get` 选择 `fusion_prompt_kickoff`、`fusion_prompt_retake_resume` 或 `fusion_prompt_self_heal_review`。模板只做分析。降级、缺检或校准失效交人工，修复不升 S，最多两轮，同集连续三镜同码停机。

## 工序与关卡

开工前由导演锁定集数、目标清单、上游版本和交付范围。按表顺序推进，导演记录 Gate 通过或人类在决策台明确放行后才派下一道工序。评审通过要求当前版本的执行回报 1 份、同一评审会话的 Gemini 回报 1 份、必审项覆盖率 100% 和未解决阻塞项 0。初稿为第 0 轮，最多修订 5 次。

| 工序 | Gate 通过条件 |
| --- | --- |
| 想法 | 创意简报 1 份；目标受众、类型、核心冲突、目标集数 4 项齐全；已完成 `fusion_run_create_or_get` 绑定。 |
| 故事梗概 | 全季梗概 1 份；前提、主角目标、主要冲突、结局 4 项齐全；覆盖全部计划集并通过 `SYNOPSIS` 里程碑锁稿。 |
| 单集剧本与叙事知情权 | 唯一集号数等于计划集数；通过 `fusion_narrative_gate_evaluate` 复算、`fusion_narrative_gate_commit` 提交与 `EPISODE_SCRIPT` 锁稿。 |
| 视觉资产、圣经与定妆矩阵 | 场次覆盖率 100%，`fusion_governance_gate_check` 悬空引用为 0；角色变体、`SceneRig`、多视角定妆矩阵与 `World-State` 基线已建立。 |
| 视觉资产提示词与生图 | 关键锚点赛马已裁定；`fusion_anchor_matrix_completeness_gate` 通过，成功图片覆盖 100% 并完成 `ASSET_LOOKDEV` 锁稿。 |
| 分镜、舞台走位与参考装配 | 通过 `fusion_shot_plan_validate`、`fusion_stage_blocking_validate_scene`、`fusion_world_state_continuity_gate` 与 `fusion_view_aware_ref_pack_compile`。 |
| Table Read 听审与 2D Animatic 锁稿 | 通过 `fusion_vocal_prosody_emotion_gate`、`fusion_table_read_request` 与 `fusion_animatic_request` 送签，收到真人听审与 `ANIMATIC_PRE_VIZ` 锁稿事件后续跑。 |
| 8 维视频提示词与多模型路由 | `fusion_video_prompt_completeness_gate` 得分 ≥ 85、BLOCKER 为 0；已记录死胡同避坑校验并完成 `S_HERO`/`A_CORE`/`B_TRANSITION` 路由。 |
| 视频生成、微创动效与声景母带 | 待生成目标 100% 对应有效 `runId`；通过技术预检、口型校验、VLM 预审与 `fusion_golden_drift_evaluate`（未熔断）；局部瑕疵优先走 `L1`/`L1.5` 亚镜头挽救与 `Manga-FX`；完成 `-16 LUFS` 母带。 |
| 多端投放与留存归因闭环 | 通过 `fusion_release_safe_zone_precheck` 与 `fusion_release_bundle_package`（合规清洁）；上线后回填留存曲线并完成幂等归因反写与策略回流。 |

## 异常处理表

| 情况 | 处理 |
| --- | --- |
| 交付内容未通过 Gate | 导演一次汇总有证据的缺陷，打回执行 worker。第 5 次修订后仍未通过则自动提交 `REWORK_LIMIT` 升级单，交总导演 10 秒简报舱（`OPTION_A/B/C`）裁定。 |
| 跨集世界状态穿帮或画风漂移超阈 | `PROP_RESURRECTED` / `INJURY_RESET` / `LOCATION_TELEPORT` 硬阻断开工；`GOLDEN_DRIFT_CIRCUIT_TRIPPED` 自动停用自动驾驶，须人工复核修复后恢复。 |
| 局部镜头缺陷 | 优先使用 `L1` 时间线微调或 `L1.5` 亚镜头微创缝合 / `Manga-FX` 遮罩挽救（免整镜重生成）；仅整体光影/动作崩溃时升级 `L2`/`L3`。 |
| 跨集批量修订撞锁 | `fusion_director_directive_dry_run` 显示撞锁数 > 0 时禁止静默覆盖，必须人类显式传 `confirmBreakLocks: true` 签发统一 `batchOverrideToken`。 |
| 评审限流、原会话不可复用或回执丢失 | 暂停并报告，保留原 Run 与评审会话锁，禁止自动另开评审会话。 |
| 预算池超限或工具契约不匹配 | 启动前核实 Fusion MCP **139 个监督与 AI-Native 工具（全仓 215 个 MCP 工具）** 与目标模型可用性；超限走 `BUDGET_EXCEEDED` 决策单等待提额。 |

## 护栏

- 资产图片和分镜视频的单条或批量生成统一通过 Fusion MCP（`fusion_asset_image_generate` / `fusion_asset_image_batch_generate` 与 `fusion_storyboard_video_generate` / `fusion_storyboard_video_batch_generate`），生成前确认预算池余量、`ANIMATIC_PRE_VIZ` 锁稿、`Table Read` 审批及跨集 `World-State` 连续性门禁。
- 严禁向任何媒体/预检/VLM/动效/安全区/发行包接口注入宿主机 `localFilePath` 或绕开项目归属校验；严禁使用 FFmpeg `drawtext` 或 shell 拼接。
- 并行写入前必须通过 `fusion_governance_lease_acquire` 或 `fusion_workbench_checkout` 获取租约并携带稳定 `requestId` 实现幂等重放；`LOCKED` 对象由真人独立解锁后再继续，禁止转交、代用站内审批令牌。
- 任务书仅携带已授权的项目数据与非敏感配置；严禁将明文凭据、Token、Secret 放进提示词、任务书、回报、日志或 Git。
- 导演不能以自己的成品、转述或自评代替执行及评审回执，也不得用高频轮询替代 `Event Outbox`。

## 常见错误

- 跳过 `fusion_workbench_checkout` 直接调用全量工具造成上下文爆炸、遗忘死胡同避坑指令与防流失策略。
- 跳过 `fusion_anchor_matrix_completeness_gate`、听审真人回签或 `fusion_world_state_continuity_gate` 直接批量生视频，导致多视角串脸、台词情绪错位与跨集道具复活穿帮。
- 在局部瑕疵镜头上盲目整镜重生成，忽视 10 秒简报 `OPTION_A_SALVAGE`、`L1.5` 亚镜头续接与零算力 `Manga-FX` 动效挽救。
- 在留存归因分析中未校验幂等性而重复叠加 `ShotRecipe` 权重，或未确认撞锁就强行批量执行导演手令。
- 按工序或修订反复开评审窗口或高频轮询 `Event Outbox`。

<!-- BEGIN MCP REGISTRY -->
## 工具注册表（自动生成）

| 工具名 | 权限 | 用途 |
| --- | --- | --- |
| `fusion_production_scene` | 读 | 读取整场制作镜头、稿面时间、原片候选和选片版本。按场次和版本查询 |
| `fusion_production_capabilities` | 读 | 读取当前项目可用的整场 H3 工作流、槽位和画幅 |
| `fusion_production_plan` | 写 | 预检整场或指定片段的生成参数并保存计划，需本人回主站核对和授权，不发起生成 |
| `fusion_production_execute` | 写 | 仅凭主站对本凭证的单次明确委托提交已授权计划，会发起一次生成。使用计划版本与已确认摘要 |
| `fusion_editor_camera_list` | 读 | 查询当前凭证获邀的在线预演镜头与机位，view 为顺时针 30 度档位 |
| `fusion_editor_camera_suggest` | 写 | 按邀请和修订号建议机位，view 为 0 至 11。仅当邀请含 staging 时可附群演数、动作和灯光，省略的项保持不变。由用户确认后加入草稿 |
| `fusion_production_take` | 读 | 核对项目候选状态和原片实测信息 |
| `fusion_production_propose` | 写 | 将已确认区间保存为逐镜选片草稿，不送审或覆盖已批准版本 |
| `fusion_editor_document_list` | 读 | 按对象分页查询共享工程及最新修订，下一页使用返回的 cursor |
| `fusion_editor_document_get` | 读 | 读取共享工程指定修订的内容摘要、引用数量和版本 |
| `fusion_editor_proposal_get` | 读 | 读取指定工程提案的服务端差异 |
| `fusion_workspace_get` | 读 | 读取项目、剧本和分镜主档 ID 与版本 |
| `fusion_workspace_initialize` | 写 | 补齐项目缺失的剧本或分镜主档 |
| `fusion_script_list` | 读 | 分页读取分集或场次。分集剧情概述为 synopsis，剧本原文为 rawContent，可用 includeRawContent=false 省略原文 |
| `fusion_script_get` | 读 | 读取剧本、分集或场次详情。分集默认返回剧情概述 synopsis 和剧本原文 rawContent；主档可用 includeRawContent=true 读取原文 |
| `fusion_script_batch_get` | 读 | 按 ID 批量读取同类剧本对象的完整详情 |
| `fusion_script_create` | 写 | 在剧本或分集中追加分集或场次 |
| `fusion_script_batch_create` | 写 | 在同一剧本或分集中批量创建分集或场次，整批提交 |
| `fusion_script_update` | 写 | 按版本更新剧本、分集或场次 |
| `fusion_script_batch_update` | 写 | 按目标版本批量更新同类剧本对象，整批提交 |
| `fusion_script_delete` | 写 | 按版本删除剧本场次 |
| `fusion_script_batch_delete` | 写 | 在同一项目中按版本批量删除剧本场次，整批提交 |
| `fusion_script_reorder_scenes` | 写 | 按剧本分集版本调整直属场次顺序，须传完整 ID 列表 |
| `fusion_storyboard_list` | 读 | 分页读取分镜分集、场景或镜头 |
| `fusion_storyboard_get` | 读 | 读取分镜主档、分集、场景或镜头详情，包括提示词、自定义内容和媒体绑定 |
| `fusion_storyboard_batch_get` | 读 | 按 ID 批量读取同类分镜对象的完整详情 |
| `fusion_storyboard_create` | 写 | 在分镜父对象下追加分集、场景或镜头 |
| `fusion_storyboard_batch_create` | 写 | 在同一父对象下批量创建分镜分集、场景或镜头，整批提交 |
| `fusion_storyboard_update` | 写 | 按版本更新分镜内容。原流程可设置视频审核 videoReviewStatus 和锁定 videoLocked。制剧工作台项目须由负责人在主站审核和解锁 |
| `fusion_storyboard_batch_update` | 写 | 按目标版本批量更新同类分镜对象，整批提交 |
| `fusion_storyboard_reorder` | 写 | 按父对象版本调整直属分集、场次或镜头的顺序，须传完整 ID 列表 |
| `fusion_storyboard_delete` | 写 | 按版本删除镜头或删除场次及场次内镜头 |
| `fusion_storyboard_batch_delete` | 写 | 按版本批量删除镜头或分镜场景，删除场景会同时删除其镜头 |
| `fusion_storyboard_append_shots` | 写 | 在同一场景内原子追加一批镜头 |
| `fusion_storyboard_video_generate` | 写 | 为指定分镜场次中的一个镜头提交视频生成。使用系统默认视频模型，完成后自动回填。返回 runId |
| `fusion_storyboard_video_batch_generate` | 写 | 为同一分镜场次中指定的多个镜头提交一次视频生成流水线，完成后自动回填。返回 runId |
| `fusion_storyboard_video_get` | 读 | 读取指定分镜场次中一个镜头的视频链接、版本、审核和锁定状态 |
| `fusion_storyboard_video_history` | 读 | 读取当前镜头的审核、锁定状态及最近 30 条视频变更，按版本倒序，含操作者和时间 |
| `fusion_storyboard_video_batch_get` | 读 | 读取同一分镜场次中指定镜头的视频链接，或分页读取全场镜头的视频链接、版本、审核和锁定状态 |
| `fusion_storyboard_retake_inspect` | 读 | 检查分镜底片、实际帧率、音轨、历史版本、草稿和视频模型，不生成 |
| `fusion_storyboard_retake_open` | 写 | 按确认的原件区间建草稿。帧号从零开始，含入点不含出点，cuts 为实际硬切帧 |
| `fusion_storyboard_retake_status` | 读 | 恢复草稿，查询候选任务、试剪、耗时、提交秒数及采用帧数 |
| `fusion_storyboard_retake_mark` | 写 | 保存实际切点，切点按升序排列，不含工作区间两端 |
| `fusion_storyboard_retake_bind` | 写 | 选择同分镜历史原件或已导入片段，按素材入点等长取帧，不生成 |
| `fusion_storyboard_retake_measure` | 写 | 核对候选原件的实际帧数、画幅、色彩和帧率，锁定素材版本 |
| `fusion_storyboard_retake_options` | 读 | 读取模型时长、工作流、分辨率及按序参考图 |
| `fusion_storyboard_retake_plan` | 读 | 预检局部补拍。单段传 target 等，或用 segments 一次列出多处不重叠的选区及各自动作、引导、种子和图序。references 按顺序填参考图索引，核对拆段与总秒数 |
| `fusion_storyboard_retake_generate` | 写 | 按已确认方案一次提交单段或多段付费补拍，每段一条。需原预检参数及 confirmation，不回填分镜 |
| `fusion_storyboard_retake_preview` | 写 | 按全部启用区间试剪并核验无损母版，使用原声，不调用模型 |
| `fusion_storyboard_retake_undo` | 写 | 撤回指定区间并从底片重剪，核验后需显式应用 |
| `fusion_storyboard_retake_cancel` | 写 | 取消本草稿的候选或试剪任务 |
| `fusion_storyboard_retake_apply` | 写 | 采用已验收的试剪，将无损母版和封面写回原分镜 |
| `fusion_storyboard_retake_restore` | 写 | 按历史分镜版本恢复视频和封面，不调用模型 |
| `fusion_prompt_get` | 读 | 读取指定镜头或资产的提示词槽位和版本 |
| `fusion_prompt_batch_get` | 读 | 批量读取同类镜头或资产的指定提示词槽位和版本 |
| `fusion_prompt_set` | 写 | 按版本首次填写、修改或清空指定提示词槽位 |
| `fusion_prompt_batch_set` | 写 | 按版本批量填写、修改或清空同类对象的指定提示词槽位，整批提交 |
| `fusion_asset_list` | 读 | 分页读取项目资产，或按父资产读取子资产及其时间线和表现状态 |
| `fusion_asset_get` | 读 | 读取主资产设定，或子资产的时间线、表现状态、外观描述和生图提示词 |
| `fusion_asset_batch_get` | 读 | 按 ID 批量读取资产详情。kind 为 asset 时，每条主资产的 items 同时返回全部子资产详情 |
| `fusion_asset_create` | 写 | 一次创建主资产及其多个子资产，或向已有主资产追加一个子资产 |
| `fusion_asset_batch_create` | 写 | 批量创建主资产，或在同一主资产下批量追加子资产，整批提交 |
| `fusion_asset_update` | 写 | 按版本更新资产设定，或更新子资产的时间线、表现状态、外观和生图提示词 |
| `fusion_asset_batch_update` | 写 | 按版本批量更新主资产或子资产，整批提交。更新子资产时，统一填写顶层 expectedParentVersion 或逐项填写 targets[].expectedParentVersion |
| `fusion_asset_batch_delete` | 写 | 按版本批量删除主资产及其子资产，或仅删除同一主资产下指定的子资产 |
| `fusion_project_create` | 写 | 在当前身份所属空间创建项目，仅限全范围写凭证 |
| `fusion_storyboard_frame_generate` | 写 | 按已保存的首尾帧提示词异步生成前置或正式帧 |
| `fusion_dialogue_tts_submit` | 写 | 按镜头对白异步生成听审样声或正式配音 |
| `fusion_asset_image_generate` | 写 | 使用子资产已保存的生图提示词提交单张图片生成，完成后自动回填。返回 runId |
| `fusion_asset_image_batch_generate` | 写 | 为同一项目中指定的多个子资产提交一次生图流水线，完成后自动回填。返回 runId |
| `fusion_generation_get` | 读 | 按 runId 查询资产生图或分镜视频，按 jobId 查询分镜帧或配音作业 |
| `fusion_media_transfer` | 写 | 按会话初始化、分块上传、核验 SHA-256 并登记原件 |
| `fusion_media_get` | 读 | 读取媒体摘要和分块数，指定 chunkIndex 取回 Base64 分块 |
| `fusion_media_batch_get` | 读 | 按媒体 ID 批量读取项目原件的元数据和下载路径 |
| `fusion_media_bind` | 写 | 按版本绑定已上传的原件、替换或清空指定槽位 |
| `fusion_media_batch_bind` | 写 | 按版本批量绑定、替换或清空同类对象的媒体槽位，整批提交 |
| `fusion_governance_state_get` | 读 | 查询目标对象的治理状态机、版本号、锁稿基线、标脏原因及活跃租约 |
| `fusion_governance_state_transition` | 写 | 按乐观锁版本流转目标对象的治理状态（DRAFT/IN_REVIEW/APPROVED/LOCKED/REJECTED/DIRTY） |
| `fusion_governance_lease_acquire` | 写 | 为指定目标集合申请或续占带 TTL 的并发写入租约，防止跨 worker 冲突写入 |
| `fusion_governance_lease_renew` | 写 | 续期已持有的目标写入租约 |
| `fusion_governance_lease_release` | 写 | 主动释放已持有的目标写入租约 |
| `fusion_governance_lease_list` | 读 | 查询项目或指定目标当前的活跃并发写入租约 |
| `fusion_governance_gate_check` | 读 | 运行平台确定性四维结构 Gate（剧本场次覆盖率、悬空引用、镜头唯一性、媒体完备性），输出结构化阻塞报告 |
| `fusion_media_precheck_run` | 写 | 对视频/媒体执行入审前多模态技术预检（流指标、黑屏/静音异常、关键帧与字幕对齐）并自动分流 |
| `fusion_media_precheck_get` | 读 | 读取指定目标最近一次媒体技术预检报告 |
| `fusion_decision_submit` | 写 | 向人类监督决策台提交里程碑锁稿（MILESTONE_LOCK）或异常升级（EXCEPTION_ESCALATION）待决事项 |
| `fusion_decision_list` | 读 | 分页或按状态查询项目监督决策台待决与已决事项 |
| `fusion_decision_get` | 读 | 按 decisionId 查询人类裁决结果和版本依据 |
| `fusion_lineage_sync` | 写 | 同步或登记项目全链路创作血缘图（剧本场次 -> 资产 -> 分镜镜头 -> 视频） |
| `fusion_lineage_manifest_get` | 读 | 获取最小重跑清单（Minimal Re-run Manifest），精准列出 REJECTED/DIRTY/PRECHECK_FAILED 目标及原因 |
| `fusion_aesthetic_context_get` | 读 | 拉取项目级人类审美与连续性约束上下文（正向标杆、高频缺陷规避与导演指令）供生成注入 |
| `fusion_observability_funnel_get` | 读 | 查询项目工序漏斗、Gate 一次通过率、缺陷热点及算力预算消耗状态 |
| `fusion_bible_variant_upsert` | 写 | 新增或更新剧集圣经角色跨集跨场状态变体，并强制校验定妆参考媒体同项目归属 |
| `fusion_bible_scene_rig_upsert` | 写 | 新增或更新场次连续性锚点包 SceneRig（主视觉基准图、主光源色温、180°空间轴线与在场道具） |
| `fusion_context_pack_get` | 读 | 单次聚合获取工序级 Context Pack（剧本片段、生效角色变体、SceneRig、邻镜尾帧接力、审美约束与未解决缺陷，支持 tokenBudgetChars 裁剪） |
| `fusion_shot_plan_validate` | 读 | 校验分镜时长物理遵循窗口、单节拍过载、冲突运镜、台词时长溢出与连续短镜碎切割裂风险，并输出原子拆镜接力提案 |
| `fusion_video_prompt_compile` | 写 | 将 8 维结构化提示词槽位与剧集圣经/上镜尾帧确定性编译为 H3 视频提示词与参考媒体绑定清单 |
| `fusion_video_prompt_completeness_gate` | 读 | 对 8 维结构化提示词或自由文本提示词执行 0-100 完整度与连续性确定性门禁审查并输出补齐处方 |
| `fusion_vlm_critic_evaluate` | 写 | 按模态检查托管成片，核对时码联系表、分窗音画、参考素材与物理禁忌，缺项转人工复核 |
| `fusion_vlm_critic_get` | 读 | 读取指定目标最近一次多模态视觉连续性预审报告、宫格媒体 ID、尾帧锚点与自愈处方 |
| `fusion_voice_cast_upsert` | 写 | 新增或更新角色音色锚点配置（voiceCode、语速倍率、默认情绪与样音） |
| `fusion_dialogue_audio_bind` | 写 | 绑定分镜配音音频或合成占位导轨，通过真实 FFprobe 测量时长并回写驱动分镜时长校验 |
| `fusion_animatic_render` | 写 | 调用真实 FFmpeg 合成 2D Animatic 动态故事板预演视频并可选发起 ANIMATIC_PRE_VIZ 里程碑锁稿 |
| `fusion_timeline_manifest_upsert` | 写 | 新增或更新声明式多轨粗剪时间线清单（视频轨、J/L-Cut 对白轨、BGM 闪避轨与字幕轨） |
| `fusion_timeline_hot_swap_shot` | 写 | 在保留原有音频桥接与时间线拓扑前提下热替换单个分镜成片素材并标记粗剪待重渲染 |
| `fusion_timeline_render_rough_cut` | 写 | 调用真实 FFmpeg 按时间线清单渲染多轨粗剪成片并生成总时间码反查映射表 |
| `fusion_timeline_resolve_timecode` | 读 | 根据粗剪总进度条秒数精确反查所属镜头 shotId、镜号与镜内相对时间戳 |
| `fusion_tournament_create` | 写 | 针对关键决策锚点创建 2..4 路并行多变体探索赛马会话 |
| `fusion_tournament_candidate_submit` | 写 | 向多变体赛马会话提交一路候选分支并从探索预算池原子记账 |
| `fusion_tournament_resolve` | 写 | 人类选定赛马胜出分支并跨候选吸收局部特征，沉淀至项目审美标杆库 |
| `fusion_budget_pool_status` | 读 | 查询项目探索赛马预算池与量产执行预算池的双池消耗与剩余额度 |
| `fusion_repair_annotate_and_compile` | 写 | 提交帧级时间戳与画面局部框选批注，自动编译 L1/L2/L3 三级微创返修处方 |
| `fusion_repair_prescription_list` | 读 | 查询项目或指定目标的三级微创返修处方列表 |
| `fusion_repair_prescription_ack` | 写 | 签收或标记微创返修处方执行完成回执 |
| `fusion_run_create_or_get` | 写 | 创建或幂等获取平台原生 Production Run 编排台账与 11 道工序状态机 |
| `fusion_run_stage_advance` | 写 | 推进 Production Run 工序状态或修订轮次（含唯一评审会话锁与 5 轮自动升级） |
| `fusion_run_bind_reviewer` | 写 | 为 Production Run 绑定唯一复用评审会话锁，防止重复开评审会话 |
| `fusion_event_subscription_upsert` | 写 | 注册或更新项目 Webhook 反应式事件订阅（内置 SSRF 校验与 HMAC-SHA256 签名） |
| `fusion_event_outbox_pull` | 读 | 按增量游标 afterEventId 与事件类型过滤拉取事务级 Event Outbox 事件 |
| `fusion_event_cursor_ack` | 写 | 确认消费者增量事件消费游标位点 |
| `fusion_trajectory_record` | 写 | 记录目标 v0..vN 演化轨迹快照（时长/动作节拍/提示词维度/模型参数/算力消耗/裁定） |
| `fusion_trajectory_diff_get` | 读 | 读取目标 v0..vN 演化轨迹对比与连续返修卡壳诊断 |
| `fusion_shot_recipe_distill` | 写 | 从一次过审或标杆镜头蒸馏沉淀 8 维提示词骨架与黄金时长窗口 ShotRecipe 配方 |
| `fusion_shot_recipe_recommend` | 读 | 按题材画风、场次类型、景别运镜与目标时长召回 Top-K 高胜率 ShotRecipe 配方 |
| `fusion_shot_recipe_feedback` | 写 | 回传 ShotRecipe 复用后的过审/打回结果以动态升降权 |
| `fusion_flywheel_metrics_get` | 读 | 查询跨集一次过审率曲线、单已签收镜头平均成本曲线及 L1/L2/L3 返修分布 |
| `fusion_narrative_contract_upsert` | 写 | 新增或更新单集漫剧留存契约（开场3秒钩子、爽点间隔、纯对白上限与集末断章） |
| `fusion_narrative_beat_upsert` | 写 | 新增或更新结构化叙事节拍（类型、时长、动作密度、张力评分与知情权引用） |
| `fusion_foreshadow_ledger_upsert` | 写 | 新增或更新跨集伏笔投放与回收账本记录 |
| `fusion_epistemic_state_upsert` | 写 | 新增或更新角色跨集知情权状态矩阵与防穿帮泄露关键词 |
| `fusion_narrative_gate_evaluate` | 读 | 评估单集叙事钩子/反站桩/断章/知情权/伏笔门禁，并可选返回全季心电图与知情权上下文切片 |
| `fusion_stage_blocking_upsert` | 写 | 新增或更新镜头2.5D舞台走位坐标、朝向、持物手与摄像机视锥并确定性推导银幕投影 |
| `fusion_stage_blocking_validate_scene` | 读 | 校验同场次跨镜正反打180°轴线跳轴与无声明角色瞬移，给出镜像修正机位 |
| `fusion_stage_keyframe_pair_compose` | 写 | 事务外绘制双联2.5D空间引导图并绑定首尾双关键帧，可选同步回写8维提示词规范 |
| `fusion_stage_blocking_get` | 读 | 读取镜头2.5D舞台走位方案、投影推导结果与首尾双关键帧锚点对 |
| `fusion_performance_dialogue_route` | 写 | 配置镜头对白表演路由（LIPSYNC/OS/VO/BREATH）与自动闭嘴/口型约束子句 |
| `fusion_performance_lipsync_verify` | 写 | 事务外执行真实PCM声压包络与下半脸口部运动对齐分析，拦截腹语静止或OS张嘴穿帮 |
| `fusion_soundscape_cue_register` | 写 | 注册同项目托管BGM/SFX声景素材，或通过FFmpeg合成标准原型声景音频 |
| `fusion_soundscape_cue_search` | 读 | 按类别与情绪关键词检索项目声景库 |
| `fusion_soundscape_mix_plan_upsert` | 写 | 新增或更新单集多轨声景混音编排（BGM段落、卡点SFX、人声闪避与-16 LUFS母带配置） |
| `fusion_episode_master_render` | 写 | 按总导演已签快照渲染母带，含配乐闪避、音效、响度核验与字幕 |
| `fusion_model_profile_upsert` | 写 | 新增或覆盖项目级异构视频模型与生成模式能力画像 |
| `fusion_model_profile_list` | 读 | 查询项目生效的异构视频模型能力画像与拉普拉斯平滑胜率 |
| `fusion_shot_tier_classify_and_route` | 写 | 对分镜执行 S/A/B 算力分级、异构多模型路由并确定性编译目标模型提示词方言 |
| `fusion_shot_route_report_outcome` | 写 | 回填路由执行结果并平滑更新胜率，失败时沿降级链自动切换模型并重编译方言 |
| `fusion_shot_b_tier_25d_render` | 写 | 在数据库事务外调用真实 FFmpeg 将同项目静态图渲染为 B 级 2.5D 微动过渡视频 |
| `fusion_autonomy_policy_upsert` | 写 | 配置项目级分级自动驾驶治理策略与强制人工审批里程碑 |
| `fusion_autonomy_gate_evaluate` | 写 | 执行目标级自动驾驶放行或挂起裁决（含审美校准红牌与必审里程碑保护） |
| `fusion_taste_calibration_record` | 写 | 记录人类推翻 VLM 的正负视觉审美校准样本并同步沉淀至项目审美记忆库 |
| `fusion_taste_calibration_pack_get` | 读 | 获取项目当前生效的正负审美校准标尺、维度偏移与 Few-Shot 判例提示词 |
| `fusion_screening_workspace_get` | 读 | 单次聚合获取总导演沉浸看片室（最新粗剪/预演、候选对照、五轨对齐镜头时间轴与省审统计） |
| `fusion_season_submit` | 写 | 预检季计划或凭预检摘要幂等开工 |
| `fusion_season_changes` | 读 | 按游标获取整季节点变化、异常和待审证据 |
| `fusion_season_batch_dry_run` | 写 | 执行整季多集开工前零算力试算沙盒，输出算力区间、预算缺口与人类停靠点清单 |
| `fusion_season_batch_create_and_start` | 写 | 创建并启动整季多集并行制片 DAG 批次（含跨集衔接依赖与共享资产清单） |
| `fusion_season_dag_claim_next` | 写 | 并发安全领活下一个 READY 的整季 DAG 节点（严格受 max_parallel_episodes 约束） |
| `fusion_season_dag_node_complete` | 写 | 回填整季 DAG 节点完成状态并按拓扑自动解锁下游节点 |
| `fusion_season_circuit_trip` | 写 | 触发跨集血缘实时熔断器，原子冻结其他集数依赖脏资产的节点并记录避免浪费算力 |
| `fusion_season_circuit_recover` | 写 | 校验上游脏资产已脱离 DIRTY 后精准解冻恢复跨集熔断节点 |
| `fusion_anchor_matrix_upsert` | 写 | 新增或更新角色变体/道具多视角定妆锚点矩阵并重算完备度门禁 |
| `fusion_anchor_matrix_completeness_gate` | 写 | 按机位方位角、景别与镜头分级校验多视角定妆锚点完备度并回写门禁状态 |
| `fusion_scale_lineup_compose` | 写 | 事务外调用 Java2D 按真实 height_cm 合成角色身高比例尺 PNG 标定板 |
| `fusion_view_aware_ref_pack_compile` | 写 | 按机位方位角优选定妆参考槽位并合成实拍级首尾防串脸锚定板 |
| `fusion_view_aware_ref_pack_get` | 读 | 读取镜头机位感知参考图装配包与防串脸分区布局 |
| `fusion_subshot_surgery_plan_create` | 写 | 创建 L1.5 亚镜头微创手术计划并用 FFmpeg 提取黄金保留段末帧锚点 |
| `fusion_subshot_surgery_splice_execute` | 写 | 事务外执行 FFmpeg 亚镜头断点续接/黑白打击闪帧遮罩/变速裁切无缝拼接 |
| `fusion_manga_fx_spec_upsert` | 写 | 新增或更新声明式漫剧原生分格、速度线、闪帧震屏、拟声花字与情绪调色层配置 |
| `fusion_manga_fx_render` | 写 | 事务外使用 Java2D 叠层与 FFmpeg 滤镜图渲染漫剧原生分格与动效成片 |
| `fusion_manga_fx_spec_get` | 读 | 读取镜头漫剧原生分格与动效合成层配置 |
| `fusion_vocal_acting_score_upsert` | 写 | 新增或更新可执行对白表演谱（情绪唤醒度、语速、气口、抢白接力模式）并重置门禁 |
| `fusion_scene_acoustic_rig_upsert` | 写 | 新增或更新场次声学空间预设（混响干湿比、高/低通滤波与距离衰减） |
| `fusion_vocal_prosody_emotion_gate` | 写 | 事务外真实解码 PCM 测算 RMS 与动态范围，拦截情绪能量错位台词 |
| `fusion_table_read_render` | 写 | 提交听审混音，按 TABLE_READ 作业轮询终态后读取会话 |
| `fusion_table_read_approve_or_get` | 写 | 读取 Table Read 会话，签收请通过站内真人审批 |
| `fusion_workbench_checkout` | 写 | 检出指定工序精简 MCP 工具白名单工作台、申请目标租约并聚合裁剪上下文包 |
| `fusion_workbench_commit_stage` | 写 | 校验工序门禁核对单后提交或中止工作台会话并安全释放目标租约 |
| `fusion_world_state_delta_apply` | 写 | 应用单集世界状态变更 delta 并确定性计算 EXIT 快照与 SHA-256 指纹 |
| `fusion_world_state_continuity_gate` | 读 | 校验跨集 Ep(N).EXIT 与 Ep(N+1).ENTRY 连续性，硬拦截道具复活、伤势重置与空间瞬移 |
| `fusion_golden_drift_evaluate` | 写 | 按角色核对分集漂移，评分超阈默认停驾，泄密、换声和道具错位强制停驾 |
| `fusion_dead_end_memory_record_or_list` | 写 | 按作用域与失败签名去重累加死胡同避坑记忆，或查询有效避坑指令列表 |
| `fusion_executive_brief_generate_or_get` | 写 | 基于修订历史、死胡同记忆、预算池与模型胜率生成总导演 10 秒拍板简报与 3 方案卡 |
| `fusion_executive_brief_choose_option` | 写 | 拍板选定 10 秒简报方案卡并同事务裁定 Decision Inbox、生成处方或豁免令牌 |
| `fusion_director_directive_dry_run` | 写 | 解析结构化或受控中文导演手令，零副作用 Dry-Run 输出命中目标、撞锁数与预估积分/时长 |
| `fusion_director_directive_execute` | 写 | 按全局锁序单事务批量执行导演手令（撞锁须显式确认）并发布单条聚合事件 |
| `fusion_director_directive_list` | 读 | 查询项目全局导演手令 Dry-Run 与已执行台账 |
| `fusion_release_safe_zone_precheck` | 写 | 事务外执行 FFprobe/FFmpeg/Java2D 平台 UI 安全区预检并生成热区预览图 |
| `fusion_release_bundle_package` | 写 | 事务外封装商业投放发行包（安全区预览图、3张标题封面、3秒钩子导流片与合规清单） |
| `fusion_retention_telemetry_ingest` | 写 | 回填单集平台真实观众留存时间码曲线与完播/付费转化指标 |
| `fusion_retention_attribution_analyze` | 写 | 将留存曲线时间码精确归因回具体镜头、叙事节拍与 ShotRecipe 权重飞轮 |
| `fusion_retention_playbook_recommendations` | 读 | 查询基于真实留存归因生成的防流失编导策略建议汇总 |
| `fusion_script_ir_compile_and_gate` | 写 | SCRIPT 编译单集剧本块并校验资产预算、口播与可拍性 |
| `fusion_script_ir_lock_and_derive` | 写 | SCRIPT 使用单次人类授权锁稿并派生叙事节拍与资产草案 |
| `fusion_action_sequence_upsert_and_gate` | 写 | SHOT_PLAN 编排连续动作并检查相邻镜头动势 |
| `fusion_action_hitstop_render` | 写 | SURGICAL_REPAIR 使用托管视频离线合成变速与打击顿帧 |
| `fusion_run_delta_review_compile` | 写 | 全工序复用生产运行评审会话并生成增量证据 |
| `fusion_provider_gateway_execute_or_record` | 写 | VIDEO_SUBMIT 审计通道健康、审批模型切换与安全转写重试 |
| `fusion_phase5a_overview_get` | 读 | 全工序只读查看剧本、动作、复审和通道健康 |
| `fusion_attention_triage_build` | 写 | 生成单集三色审片、三帧胶片墙和最多 90 秒精华带 |
| `fusion_attention_triage_decide` | 写 | 导演签收或授权，项目凭证不能代替本人拍板 |
| `fusion_canvas_redline_to_prescription` | 写 | 将原片上的时空框选编译为亚镜头计划或漫剧动效层 |
| `fusion_studio_ip_vault_promote` | 写 | 将已签收或留存验证的资产晋升到工作室金库 |
| `fusion_studio_ip_vault_fork` | 写 | 将同一所有者的金库快照独立克隆到当前项目 |
| `fusion_critique_rule_query` | 读 | 查询导演规则、回放或遵循率 |
| `fusion_critique_rule_draft` | 写 | 从批注起草导演规则，签署限站内 |
| `fusion_season_canon_handover` | 写 | 将上季锁稿正史继承到当前项目首集 |
| `fusion_phase5b_overview_get` | 读 | 读取分集审片、可访问的金库资产和继承记录 |
| `fusion_narrative_gate_commit` | 写 | 按集次和契约版本提交叙事门禁 |
| `fusion_table_read_request` | 写 | 提交本集听审待签，等待真人回签 |
| `fusion_animatic_request` | 写 | 提交预演清单待签，等待真人锁稿 |
| `fusion_self_heal` | 写 | 按镜头执行受限自愈并提交复审 |
| `fusion_work_claim` | 写 | 领取或续租目标与排产节点，检出工作台 |
| `fusion_work_submit` | 写 | 按原工具名和参数提交生产意图 |
| `fusion_work_subscribe` | 写 | 注册事件订阅、拉取或确认游标 |
| `fusion_work_handover` | 写 | 按角色创建、接受、查询或撤销限时交接 |
| `fusion_tool_catalog` | 读 | 按角色、工序与关键词查询可用工具 |
<!-- END MCP REGISTRY -->
