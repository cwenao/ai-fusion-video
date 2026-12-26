---
name: fusion-multi-model-orchestration
description: 编排融光项目从想法、梗概、叙事知情权图谱、整季并行排产、剧集圣经、多视角定妆锚点与机位感知参考包、2.5D 舞台走位双关键帧、S/A/B 多模型方言路由、8 维视频提示词、前置 Table Read 听审与 2D Animatic 预演、审美校准 VLM 预审、L1.5 亚镜头微创与漫剧原生分格动效、多轨声景 -14 LUFS 母带、跨集世界状态防漂移雷达、10 秒拍板简报与全局导演手令、多端安全区发行包到观众留存时间码归因飞轮的 AI-Native 制作流程。用于需要 GPT 导演、独立 worker、唯一复用 agy Gemini 评审会话和 Fusion MCP（126 个监督与 AI-Native 工具，全仓 201 个 MCP 工具）协同的项目。
---

## 角色分工表

| 工序 | 谁来做 | 用什么模型 | 输入 → 产出 |
| --- | --- | --- | --- |
| 想法 | 创意 worker | Codex / GPT | 用户需求 → 创意简报与范围（绑定 `Production Run`） |
| 故事梗概 | 编剧 worker | Codex / GPT | 创意简报 → 全季梗概（`SYNOPSIS` 里程碑锁稿） |
| 单集剧本与叙事知情权 | 编剧 worker | Codex / GPT + Fusion MCP | 锁定梗概、集数 → 全集剧本 + 留存契约/节拍/伏笔/知情权矩阵（`fusion_narrative_contract_upsert`、`fusion_narrative_beat_upsert`、`fusion_foreshadow_ledger_upsert`、`fusion_epistemic_state_upsert`）并通过 `fusion_narrative_gate_evaluate` 与 `EPISODE_SCRIPT` 锁稿 |
| 整季并行排产与沙盒 | 排产 worker | Codex / GPT + Fusion MCP | 已锁圣经与集数 → `fusion_season_batch_dry_run` 零算力试算报告 + `fusion_season_batch_create_and_start` 启动 DAG 批次，多 worker 通过 `fusion_season_dag_claim_next` / `fusion_season_dag_node_complete` 并行扇出，共享资产标脏自动或显式触发 `fusion_season_circuit_trip` / `fusion_season_circuit_recover` |
| 视觉资产、场景提取与剧集圣经 | 提取 worker | Codex / GPT + Fusion MCP | 全部剧本 → 资产/场景清单 + 跨集跨场角色变体（`fusion_bible_variant_upsert`）+ 场次 `SceneRig`（`fusion_bible_scene_rig_upsert`）+ 跨集世界状态基线（`fusion_world_state_delta_apply`） |
| 视觉资产、场景提示词 | 提示词 worker | Codex / GPT + Fusion MCP | 清单、圣经上下文包（`fusion_context_pack_get`）、精简工序工作台（`fusion_workbench_checkout` 自动注入参考包/Table Read/避坑记忆/防流失策略）、审美记忆（`fusion_aesthetic_context_get`）→ 逐项生图提示词 |
| Fusion 资产同步与多视角定妆矩阵 | 同步 worker | Codex / GPT + Fusion MCP | 资产、提示词、目标租约 → 项目资产与子资产 ID、血缘图同步（`fusion_lineage_sync`）+ 多视角定妆矩阵（`fusion_anchor_matrix_upsert` / `fusion_anchor_matrix_completeness_gate`）+ 真实身高比例板（`fusion_scale_lineup_compose`） |
| Fusion 单张或批量生图 | 生图 worker | Codex / GPT + Fusion MCP（项目图像模型） | 已同步资产（关键锚点可走 `fusion_tournament_*` 2–4 路探索赛马）→ 定妆照/场景主视觉媒体 ID 与 `ASSET_LOOKDEV` 锁稿 |
| 分镜草案、舞台走位、参考装配与对白表演谱 | 分镜 worker | Codex / GPT + Fusion MCP | 全集剧本、圣经 `ContextPack`、高胜率配方（`fusion_shot_recipe_recommend`）→ `fusion_shot_plan_validate` 接力链 + `fusion_world_state_continuity_gate` 跨集连续性门禁 + 2.5D 舞台走位与双关键帧（`fusion_stage_blocking_upsert`、`fusion_stage_blocking_validate_scene`、`fusion_stage_keyframe_pair_compose`、`fusion_stage_blocking_get`）+ 机位感知参考包（`fusion_view_aware_ref_pack_compile` / `fusion_view_aware_ref_pack_get`，闭环 I 自动承接 `World-State`）+ 对白表演谱与声学空间（`fusion_performance_dialogue_route`、`fusion_voice_cast_upsert`、`fusion_dialogue_audio_bind`、`fusion_vocal_acting_score_upsert`、`fusion_scene_acoustic_rig_upsert`） |
| 前置 Table Read 听审与 2D Animatic 锁稿 | 预剪 worker | Codex / GPT + Fusion MCP | 已测时长配音 + 表演谱 → `fusion_vocal_prosody_emotion_gate` PCM 情绪能量校验 + `fusion_table_read_render` 整集混音与 `-250ms` 抢白叠音预览 → `fusion_table_read_approve_or_get` 人类总导演锁定节奏 + `fusion_animatic_render` 合成 2D 预演并提交 `ANIMATIC_PRE_VIZ` 锁稿 |
| 8 维视频提示词与 S/A/B 多模型方言路由 | 提示词 worker | Codex / GPT + Fusion MCP | 锁定分镜、圣经、机位感知参考包、死胡同避坑记忆（`fusion_dead_end_memory_record_or_list`）、高胜率 `ShotRecipe` → `fusion_video_prompt_compile` + `fusion_video_prompt_completeness_gate` 门禁 → `fusion_model_profile_list` / `fusion_model_profile_upsert` + `fusion_shot_tier_classify_and_route`（B 级静帧过渡可走 `fusion_shot_b_tier_25d_render`） |
| Fusion 分镜同步 | 同步 worker | Codex / GPT + Fusion MCP | 分镜、8 维提示词与接力契约 → 镜头 ID、版本、血缘边与读回结果 |
| 视频生成、亚镜头微创、漫剧动效与声景母带 | 提交与预审 worker | Codex / GPT + Fusion MCP（多模型路由/H3） | 已锁 Animatic/Table Read 的镜头 → `runId` 回填、故障降级回报（`fusion_shot_route_report_outcome`）、FFmpeg 预检（`fusion_media_precheck_run`）、口型校验（`fusion_performance_lipsync_verify`）、审美校准 VLM 预审（`fusion_vlm_critic_evaluate`）、分级自动驾驶（`fusion_autonomy_policy_upsert`、`fusion_autonomy_gate_evaluate`）、L1.5 亚镜头微创与零算力漫剧原生分格动效（`fusion_subshot_surgery_plan_create`、`fusion_subshot_surgery_splice_execute`、`fusion_manga_fx_spec_upsert`、`fusion_manga_fx_render`、`fusion_manga_fx_spec_get`）、声景母带（`fusion_soundscape_cue_register`、`fusion_soundscape_cue_search`、`fusion_soundscape_mix_plan_upsert`、`fusion_episode_master_render`）与 `fusion_golden_drift_evaluate` 防漂移熔断雷达 |
| 拍板简报、导演手令、商业投放与留存飞轮 | 总导演与发行 worker | Codex / GPT + 人类总导演 + Fusion MCP | 升级单 → 10 秒简报（`fusion_executive_brief_generate_or_get` / `fusion_executive_brief_choose_option`，闭环 J）+ 全局导演手令（`fusion_director_directive_dry_run` / `fusion_director_directive_execute` / `fusion_director_directive_list`，闭环 K）→ 沉浸看片室（`fusion_screening_workspace_get`）→ 安全区预检与发行包（`fusion_release_safe_zone_precheck` / `fusion_release_bundle_package`）→ 留存时间码回填与幂等归因飞轮（`fusion_retention_telemetry_ingest` / `fusion_retention_attribution_analyze` / `fusion_retention_playbook_recommendations`，闭环 L） |

- 导演使用 GPT 系列模型，只做设计决策、里程碑锁稿、派工、赛马裁定、10 秒简报拍板、全局导演手令下发与 Gate 裁定。查资料、产出正文、写代码、同步、生成、预检、微创缝合、动效合成与母带渲染都由独立 worker 执行。
- 一次制作流程使用一个平台原生 `Production Run`（`fusion_run_create_or_get`）和一个 Orca Run，以及唯一一名 agy Gemini 评审 worker（通过 `fusion_run_bind_reviewer` 绑定唯一评审会话锁）。评审会话独立于执行会话，跨工序和修订轮次原样复用，每次只评一轮。导演依据报告裁定。
- 分镜视频的 Gemini 评审只核验提交回执、确定性 Gate/技术预检/VLM 预审结构化报告与目标对应关系；最终成片、Table Read 音轨与粗剪视频直接交人类在监督决策台审看拍板，评审任务书不包含视频、抽帧或播放链接。

## 平台原生 AI-Native 流水线与事件驱动派工

### 1. 工序精简工作台协议、叙事知情权锁死与整季沙盒排产
- **精简工序工作台协议（`WORKBENCH_CHECKOUT` / `COMMIT_STAGE`）**：执行 worker 进入任一工序前，优先调用 `fusion_workbench_checkout`（指定 `stageCode`、`scopeTargetKey`、`holderId`、`tokenBudget`），一次获取该工序精简 MCP 工具白名单（6–10 个工具）、必过门禁核对单、目标并发写入租约令牌，以及按预算聚合注入的**闭环 I 上下文包**（`deadEndAvoidances` 避坑指令、`worldStateEntry` 入境快照、`viewAwareRefPack` 机位感知参考包与首尾防串脸锚定板、`tableReadReadiness` 听审就绪摘要与 `retentionPlaybook` 防流失编导策略）。完工后必须由原凭证和原 `holderId` 携带检出回执中的 `leaseTokens` 与已完成的 `completedGateCodes` 调用 `fusion_workbench_commit_stage` 提交核对单并安全释放租约（发布 `WORKBENCH_STAGE_COMMITTED` 事件）。
- 开工前由导演或初始化 worker 调用 `fusion_run_create_or_get` 创建/幂等获取平台原生 `Production Run`（含 11 道工序状态机），随后在首次启动唯一 Gemini 评审会话时通过 `fusion_run_bind_reviewer` 锁定唯一 `reviewerSessionId`，防止任何环节误开第二条评审会话。
- **剧本前期叙事与知情权硬门禁**：逐集通过 `fusion_narrative_contract_upsert` 锁定开场 3s 钩子/爽点间隔/纯对白上限/集末断章，用 `fusion_narrative_beat_upsert` 登记 `OPENING_3S_HOOK` / `REVERSAL_PAYOFF` / `CLIFFHANGER_CUT` 等结构化节拍，用 `fusion_foreshadow_ledger_upsert` 管理跨集伏笔投放与回收账本，用 `fusion_epistemic_state_upsert` 维护角色 `UNKNOWN` / `SUSPECTS` / `KNOWS_TRUTH` / `MISLED` 知情权矩阵与防泄露关键词；开工前强制运行 `fusion_narrative_gate_evaluate`（支持 `includeSeasonMap` 与 `includeContextSlice`），拦截未达标钩子、站桩对白与知情权穿帮（触发 `NARRATIVE_EPISTEMIC_BLOCKED` 事件）。
- **整季多集并行排产与跨集熔断**：开工前先调用 `fusion_season_batch_dry_run` 执行零算力沙盒试算（输出算力区间、预算缺口与人类停靠点清单）；经总导演确认后通过 `fusion_season_batch_create_and_start` 启动整季 DAG 批次（配置 `maxParallelEpisodes` 与 `episodeSharedAssetIds`），多 worker 并发调用 `fusion_season_dag_claim_next` / `fusion_season_dag_node_complete` 领活与回填。当某个共享资产因 L3 返修标脏时，系统同事务自动触发跨集血缘实时熔断冻结其他并行集数依赖节点（亦可显式调用 `fusion_season_circuit_trip`），待上游恢复清洁后再通过 `fusion_season_circuit_recover` 精准解冻。
- 关联生产批次时，首次认领携带 `linkedRunId` 和 `runEpoch`。用同一认证凭证回填原 `linkedRunId`、`attempt`、`leaseToken` 和 `runEpoch`。遇到 `STALE_EPOCH_SUPERSEDED` 或 `STALE_ATTEMPT_SUPERSEDED` 后停止原请求，读取当前批次并重新领取。遇到 `FROZEN_UNKNOWN_CHARGE` 后交由管理员核账，禁止重发。
- 项目图像和视频生成可携带 `productionRunId` 和 `runEpoch`。收到 `QUEUED` 时保存原 `runId`，通过 `fusion_generation_get` 查询受理和执行状态。
- 每道工序推进与修订计数统一同步到 `fusion_run_stage_advance`（内置 5 轮上限自动升级至人类决策台），确保平台台账与 Orca Run 双侧一致。
- 跨机或并行写入前必须先通过 `fusion_governance_lease_acquire`（或 `fusion_workbench_checkout`）申请目标级带 TTL 写入租约（长任务用 `fusion_governance_lease_renew` 续期，完工用 `fusion_governance_lease_release` 释放，状态用 `fusion_governance_lease_list` 核查），并在写工具携带原 `holderId`、`leaseToken`（多目标用 `leaseTokens`）及可选 `dispatchId`；已锁稿对象（`LOCKED`）未经人类决策台签发 `overrideToken` 严禁覆写。状态读回使用 `fusion_governance_state_get` / `fusion_governance_state_transition`，决策单管理使用 `fusion_decision_submit` / `fusion_decision_list` / `fusion_decision_get`，算力漏斗使用 `fusion_observability_funnel_get`。

#### 租约、工作台与受理回执

- 平台以登录用户、团队及 MCP 凭证确定授权主体。Web 与 MCP、同一账号的不同凭证相互隔离。同一凭证内各 worker 使用不同且稳定的 `holderId`。凭证被撤销或失去项目编辑权限后不得继续执行或重放写请求。
- 只有申请、续期与工作台检出成功时才会返回租约令牌及编号。使用同一主体、持有者与令牌续期、自释或写入。REST 写入通过 `X-Fusion-Holder-Id` 和 `X-Fusion-Lease-Token` 提交，多枚令牌用逗号分隔。工作台提交或中止时回传检出的令牌列表，查询会话须指定 `holderId`。
- 租约列表和目标治理快照只读回 `leaseId`、`targetKey`、`holderId`、用途、状态、到期时间和归属等公开摘要。工作台列表只返回当前主体及执行者的会话和 `leaseIds`。仅项目管理员可在 Web 按 `leaseId` 强制释放。私密回执仅由执行者保管，禁止写入任务书、提示词、日志或 Git。
- 幂等键由项目、授权主体、操作与 `requestId` 组成。重试保留原编号及业务参数，`projectId`、`requestId`、`holderId`、`dispatchId`、`overrideToken` 不参与业务指纹。租约及工作台回执仍绑定原执行者。相同请求处理中返回 `REQUEST_IN_PROGRESS`，稍后原样重试。已受理时重放回执，失败或占位过期后可重新抢占。参数冲突返回 `IDEMPOTENCY_CONFLICT`，更改业务参数应换新编号。生成任务须使用提交它的凭证查询。
- 七个工作台工序各保留 10 个工具，全仓 201 个唯一工具，其中监督工具 126 个，Outbox 共 28 类事件。可选字段传入 JSON 空值按省略处理，整数参数不得传入浮点数或字符串，编号仍遵守工具声明的十进制字符串格式。

### 2. 跨集世界状态防漂移、多视角定妆锚点与上下文聚合
- **跨集 `World-State` 连续性硬门禁与 `Golden Drift` 熔断雷达**：每集开工与收官必须调用 `fusion_world_state_delta_apply` 登记位置/变体/伤势/道具/关系张力变更并确定性结算 `EXIT` 快照与 SHA-256 指纹；跨集切换前强制通过 `fusion_world_state_continuity_gate` 校验 `Ep(N).EXIT` 与 `Ep(N+1).ENTRY`，硬拦截 `PROP_RESURRECTED`、`INJURY_RESET`、`LOCATION_TELEPORT` 与 `VARIANT_MISMATCH`。每集渲染完成后调用 `fusion_golden_drift_evaluate` 在事务外对比第 1 集黄金基准帧的 RGB/亮度/饱和度直方图漂移、外观特征偏离与口癖违规率，超阈时自动停用自动驾驶并发布 `GOLDEN_DRIFT_CIRCUIT_TRIPPED` 事件。
- **死胡同避坑记忆库**：每次 Gate 驳回、预审失败或返修踩坑时调用 `fusion_dead_end_memory_record_or_list` 按作用域与失败签名去重累加踩坑次数，避坑指令将自动注入后续 `fusion_workbench_checkout` 上下文包。
- **多视角定妆完备度门禁与机位感知参考包（闭环 I）**：关键角色变体与道具必须调用 `fusion_anchor_matrix_upsert` 登记正视/3/4 侧视/背视/表情九宫格/道具细节托管媒体 ID 与真实 `heightCm`，通过写工具 `fusion_anchor_matrix_completeness_gate`（受 `requestId`、租约与治理保护，支持可选 `holderId` / `dispatchId` / `overrideToken`）按机位方位角、景别与镜头分级校验并落库门禁结果，并用 `fusion_scale_lineup_compose` 在事务外由 Java2D 合成角色身高比例尺标定板。分镜参考装配统一调用 `fusion_view_aware_ref_pack_compile`（未显式强制覆盖变体/道具时自动读取本集 `World-State` `ENTRY` 或最新已结算 `EXIT` 的 `activeVariantId` 与 `propInventory` 优选定妆槽位，合成防串脸首尾锚定板），读回使用 `fusion_view_aware_ref_pack_get`。
- 提取、分镜、提示词和返修工序禁止手工拼凑零散上下文，统一调用 `fusion_context_pack_get`（可设 `tokenBudgetChars` 自动裁剪），一次拉齐剧本片段、角色变体、场次 `SceneRig`、邻镜尾帧接力契约、项目审美记忆、未解决缺陷、Top-K 高胜率 `ShotRecipe`、`narrativeEpistemicSlice` 与 `stageBlockingSummary`。
- 关键创意锚点在发散探索期使用 `fusion_tournament_create` / `fusion_tournament_candidate_submit` 跑 2–4 路并行赛马（独立计入探索预算池，可用 `fusion_budget_pool_status` 核对双池余量）；人类通过 `fusion_tournament_resolve` 裁定胜出分支并吸收特征后自动沉淀至审美记忆标杆库与 `ShotRecipe` 飞轮。

### 3. 防割裂分镜、2.5D 舞台走位、前置 Table Read 听审门禁与 S/A/B 路由
- 分镜拆场工序必须先调用 `fusion_shot_plan_validate` 校验单节拍遵循时长窗口（推荐 2.0s–5.0s）及显式连续性接力契约（`TAIL_TO_HEAD_FRAME` / `AXIS_EYELINE_MATCH_CUT` / `AUDIO_JL_BRIDGE`）。
- **2.5D 舞台走位与首尾双关键帧锚定**：对白与正反打场次必须调用 `fusion_stage_blocking_upsert` 登记角色平面坐标、朝向、持物手与机位视锥，调用 `fusion_stage_blocking_validate_scene` 拦截 180° 越轴跳轴（`STAGE_AXIS_CROSS_BLOCKED`）；通过 `fusion_stage_keyframe_pair_compose` 合成双联空间引导图，后续用 `fusion_stage_blocking_get` 读回。
- **视频生成前 1 分钟 `Table Read` 听审门禁**：对白场次先调用 `fusion_performance_dialogue_route` 指定口型模式，通过 `fusion_voice_cast_upsert` / `fusion_dialogue_audio_bind` 绑定配音后，调用 `fusion_vocal_acting_score_upsert` 录入可执行对白表演谱（情绪标签、唤醒度、语速、气口、`-250ms` 抢白叠音模式），调用 `fusion_scene_acoustic_rig_upsert` 配置场次声学空间（混响干湿比、高/低通滤波与距离衰减）。强制通过 `fusion_vocal_prosody_emotion_gate`（事务外解码 PCM 测算 RMS 与动态范围，拦截情绪能量错位台词），随后调用 `fusion_table_read_render` 生成整集声学滤波与抢白叠音混音预览，最终由人类总导演调用 `fusion_table_read_approve_or_get`（`action: "APPROVE"`）锁死对白节奏（发布 `TABLE_READ_APPROVED` 事件）。
- **8 维提示词编译与 S/A/B 异构多模型路由**：先通过 `fusion_video_prompt_compile` 编译 8 维槽位并强制通过 `fusion_video_prompt_completeness_gate`（≥ 85 分，0 BLOCKER）；随后调用 `fusion_model_profile_list` / `fusion_model_profile_upsert` 与 `fusion_shot_tier_classify_and_route` 执行分级与方言编译（B 级静帧过渡镜走 `fusion_shot_b_tier_25d_render`，故障回报走 `fusion_shot_route_report_outcome` 触发 `MODEL_ROUTE_DEGRADED` 自动降级）。
- **生视频前必经 Animatic 里程碑**：调用 `fusion_timeline_manifest_upsert` 建声明式时间线并调用 `fusion_animatic_render`（`submitMilestoneLock: true`）产出 2D Animatic 预演，待人类在决策台批准 `ANIMATIC_PRE_VIZ` 锁稿后再放行批量视频生成。

### 4. L1.5 亚镜头微创、零视频算力 Manga-FX、10 秒简报舱、全局导演手令与声景母带
- 视频出片回填后，按序执行：`fusion_governance_gate_check` → `fusion_media_precheck_run`（读回 `fusion_media_precheck_get`）→ `fusion_performance_lipsync_verify` → 审美校准 VLM 连续性预审（`fusion_vlm_critic_evaluate` / `fusion_vlm_critic_get`）→ `fusion_autonomy_policy_upsert` / `fusion_autonomy_gate_evaluate`（人类推翻 VLM 结论时必须调用 `fusion_taste_calibration_record` / `fusion_taste_calibration_pack_get` 沉淀校准标尺，发布 `TASTE_CALIBRATION_UPDATED`）。
- **总导演 10 秒简报舱与闭环 J（`OPTION_A_SALVAGE` → L1.5 亚镜头手术 → 时间线热替换）**：异常升级单提交决策台后，总导演调用 `fusion_executive_brief_generate_or_get` 查看量化冲突摘要与 3 张方案卡；`fusion_executive_brief_choose_option` 与涉及破锁的 `fusion_director_directive_execute` 仅限人类项目管理员在 REST 控制台审批裁定（MCP 或非管理员编辑调用将返回 `403 HUMAN_APPROVAL_REQUIRED`）。总导演选定 `OPTION_A_SALVAGE`（零/低算力抢救）时，同事务自动创建/关联 `L1.5` 亚镜头手术计划并返回 `surgeryPlanId`（发布 `EXECUTIVE_BRIEF_RESOLVED` 事件）。执行 worker 随后调用 `fusion_subshot_surgery_plan_create` 提取黄金保留段末帧锚点，再通过 `fusion_subshot_surgery_splice_execute`（`applyToTimeline: true`）完成断点续接/黑白打击闪帧遮罩/变速裁切并原子热替换粗剪时间线（发布 `SUBSHOT_SURGERY_SPLICED` 事件），免去整镜重生成。
- **零视频算力 `Manga-FX` 漫剧原生分格动效层**：通过 `fusion_manga_fx_spec_upsert` 声明斜切双人/三格推进/画中画布局、放射/斜向速度线、冲击黑白闪帧、震屏曲线、拟声花字与情绪调色预设（`MEMORY_DESAT_COOL` / `AWAKEN_CRIMSON_CONTRAST` / `DREAM_SOFT_BLOOM`），调用 `fusion_manga_fx_render`（`applyToTimeline: true`）在事务外渲染成片并同步热替换时间线（发布 `SUBSHOT_SURGERY_SPLICED`），查询使用 `fusion_manga_fx_spec_get`。
- **全局导演手令与闭环 K（Dry-Run → 统一破锁批量联动漫剧 LUT/动效 + 声学预设）**：跨集批量修订必须先调用 `fusion_director_directive_dry_run` 做零副作用预演，核对命中目标数、撞锁数量与预估积分/时长 delta；经确认后由人类项目管理员触发 `fusion_director_directive_execute`（Phase 4B 写工具均支持可选 `holderId` / `dispatchId` / `overrideToken`；服务端事务内实时重算锁稿数，撞锁时须人类审批且显式传 `confirmBreakLocks: true`），按全局锁序（最先锁全可达 `afv_target_governance` 闭包）在统一 `batchOverrideToken` 下同步更新分镜、批量 upsert `afv_manga_fx_layer_spec`（标脏待重渲染）并按场次联动 `afv_scene_acoustic_rig`，单事务仅发布 1 条 `DIRECTOR_DIRECTIVE_EXECUTED` 聚合事件，台账使用 `fusion_director_directive_list` 查询。
- **三级微创返修与声景 `-14 LUFS` 母带**：问题镜提交 `fusion_repair_annotate_and_compile`（查询/确认使用 `fusion_repair_prescription_list` / `fusion_repair_prescription_ack`）：L1 零算力裁剪走 `fusion_timeline_hot_swap_shot` / `fusion_timeline_render_rough_cut` / `fusion_timeline_resolve_timecode`；L2 锁 seed 锁锚点微创重修；L3 沿血缘标脏触发跨集熔断并消费 `fusion_lineage_manifest_get`。母带渲染使用 `fusion_soundscape_cue_register`、`fusion_soundscape_cue_search`、`fusion_soundscape_mix_plan_upsert`、`fusion_episode_master_render`（发布 `EPISODE_MASTER_RENDERED`），直通 `fusion_screening_workspace_get` 沉浸看片室。
- 每次产出与返修通过 `fusion_trajectory_record` / `fusion_trajectory_diff_get` 记录演化轨迹；一次过审标杆或赛马胜出镜头调用 `fusion_shot_recipe_distill` 沉淀 8 维配方，复用后通过 `fusion_shot_recipe_feedback` 升降权，并通过 `fusion_flywheel_metrics_get` 追踪跨集一次过审率与单镜成本改善。

### 5. 多端商业投放安全区发行包与观众留存时间码归因飞轮（闭环 L）
- **安全区预检与商业发行包**：面向抖音/红果/快手/ReelShort（9:16）及 B 站（16:9）交付前，先调用写工具 `fusion_release_safe_zone_precheck`（受 `requestId`、分集租约与锁稿治理保护，支持可选 `holderId` / `dispatchId` / `overrideToken`）在事务外完成 FFprobe 画幅核验、字幕死区与主体 ROI 遮挡风险测算、生成 Java2D 热区预览图并落库发行包预检状态；确认达标后调用 `fusion_release_bundle_package` 产出含热区预览图、3 张标题花字封面候选、3 秒 FFmpeg 实裁钩子导流片 MP4 与合规敏感词/模型溯源清单的发行包（发布 `RELEASE_BUNDLE_PACKAGED` 事件）。
- **观众留存时间码归因飞轮（严格净差值幂等）**：平台上线后调用 `fusion_retention_telemetry_ingest` 回填单集真实留存时间码曲线、3 秒钩子留存率、完播率与付费转化率；随后调用 `fusion_retention_attribution_analyze`（`writeBackRecipeWeights: true`）按时间码精确归因回具体镜头、`VIRAL_HOOK_PEAK` / `HIGH_HOLD` / `DRAG_ZONE` / `DROP_OFF_SPIKE` 与关联 `ShotRecipe`。同一 `(telemetryId, shotId)` 重复执行归因严格按净差值更新（先回滚上次已应用的权重增量再写入新增量），绝不重复叠加双倍权重；产出的防流失编导策略可通过 `fusion_retention_playbook_recommendations` 查询并在闭环 I 中自动回流至后续创作 worker 的 `fusion_workbench_checkout` 上下文包。

### 6. 第五轮路线 A 的工序与审批

先按 Stage-Scoped Workbench 领取租约。七个工序沿用各自的门禁清单，每次只用本工序的 6–10 个核心工具。切换前提交清单并释放租约。下表列出新增工具的使用时机。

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
- 平台在全链路关键状态变迁时同事务写入 `Event Outbox`，覆盖以下全部 **28 类标准事件**：
  - 编排与治理：`RUN_STAGE_UPDATED`、`REVIEW_REQUESTED`、`GENERATION_COMPLETED`、`CRITIC_SELF_HEAL_REQUIRED`、`DECISION_RESOLVED`、`TOURNAMENT_RESOLVED`、`REPAIR_PRESCRIPTION_ISSUED`、`LINEAGE_DIRTY_PROPAGATED`
  - 叙事、舞台与母带：`EPISODE_MASTER_RENDERED`、`NARRATIVE_EPISTEMIC_BLOCKED`、`STAGE_AXIS_CROSS_BLOCKED`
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
| 单集剧本与叙事知情权 | 唯一集号数等于计划集数；通过 `fusion_narrative_gate_evaluate` 与 `EPISODE_SCRIPT` 锁稿。 |
| 视觉资产、圣经与定妆矩阵 | 场次覆盖率 100%，`fusion_governance_gate_check` 悬空引用为 0；角色变体、`SceneRig`、多视角定妆矩阵与 `World-State` 基线已建立。 |
| 视觉资产提示词与生图 | 关键锚点赛马已裁定；`fusion_anchor_matrix_completeness_gate` 通过，成功图片覆盖 100% 并完成 `ASSET_LOOKDEV` 锁稿。 |
| 分镜、舞台走位与参考装配 | 通过 `fusion_shot_plan_validate`、`fusion_stage_blocking_validate_scene`、`fusion_world_state_continuity_gate` 与 `fusion_view_aware_ref_pack_compile`。 |
| Table Read 听审与 2D Animatic 锁稿 | 通过 `fusion_vocal_prosody_emotion_gate`、`fusion_table_read_approve_or_get`（人类审批）及 `ANIMATIC_PRE_VIZ` 锁稿。 |
| 8 维视频提示词与多模型路由 | `fusion_video_prompt_completeness_gate` 得分 ≥ 85、BLOCKER 为 0；已记录死胡同避坑校验并完成 `S_HERO`/`A_CORE`/`B_TRANSITION` 路由。 |
| 视频生成、微创动效与声景母带 | 待生成目标 100% 对应有效 `runId`；通过技术预检、口型校验、VLM 预审与 `fusion_golden_drift_evaluate`（未熔断）；局部瑕疵优先走 `L1`/`L1.5` 亚镜头挽救与 `Manga-FX`；完成 `-14 LUFS` 母带。 |
| 多端投放与留存归因闭环 | 通过 `fusion_release_safe_zone_precheck` 与 `fusion_release_bundle_package`（合规清洁）；上线后回填留存曲线并完成幂等归因反写与策略回流。 |

## 异常处理表

| 情况 | 处理 |
| --- | --- |
| 交付内容未通过 Gate | 导演一次汇总有证据的缺陷，打回执行 worker。第 5 次修订后仍未通过则自动提交 `REWORK_LIMIT` 升级单，交总导演 10 秒简报舱（`OPTION_A/B/C`）裁定。 |
| 跨集世界状态穿帮或画风漂移超阈 | `PROP_RESURRECTED` / `INJURY_RESET` / `LOCATION_TELEPORT` 硬阻断开工；`GOLDEN_DRIFT_CIRCUIT_TRIPPED` 自动停用自动驾驶，须人工复核修复后恢复。 |
| 局部镜头缺陷 | 优先使用 `L1` 时间线微调或 `L1.5` 亚镜头微创缝合 / `Manga-FX` 遮罩挽救（免整镜重生成）；仅整体光影/动作崩溃时升级 `L2`/`L3`。 |
| 跨集批量修订撞锁 | `fusion_director_directive_dry_run` 显示撞锁数 > 0 时禁止静默覆盖，必须人类显式传 `confirmBreakLocks: true` 签发统一 `batchOverrideToken`。 |
| 评审限流、原会话不可复用或回执丢失 | 暂停并报告，保留原 Run 与评审会话锁，禁止自动另开评审会话。 |
| 预算池超限或工具契约不匹配 | 启动前核实 Fusion MCP **126 个监督与 AI-Native 工具（全仓 201 个 MCP 工具）** 与目标模型可用性；超限走 `BUDGET_EXCEEDED` 决策单等待提额。 |

## 护栏

- 资产图片和分镜视频的单条或批量生成统一通过 Fusion MCP（`fusion_asset_image_generate` / `fusion_asset_image_batch_generate` 与 `fusion_storyboard_video_generate` / `fusion_storyboard_video_batch_generate`），生成前确认预算池余量、`ANIMATIC_PRE_VIZ` 锁稿、`Table Read` 审批及跨集 `World-State` 连续性门禁。
- 严禁向任何媒体/预检/VLM/动效/安全区/发行包接口注入宿主机 `localFilePath` 或绕开项目归属校验；严禁使用 FFmpeg `drawtext` 或 shell 拼接。
- 并行写入前必须通过 `fusion_governance_lease_acquire` 或 `fusion_workbench_checkout` 获取租约并携带稳定 `requestId` 实现幂等重放；`LOCKED` 对象未经人类 `overrideToken` 或 `confirmBreakLocks: true` 统一破锁手令严禁覆写。
- 任务书仅携带已授权的项目数据与非敏感配置；严禁将明文凭据、Token、Secret 放进提示词、任务书、回报、日志或 Git。
- 导演不能以自己的成品、转述或自评代替执行及评审回执，也不得用高频轮询替代 `Event Outbox`。

## 常见错误

- 跳过 `fusion_workbench_checkout` 直接调用全量工具造成上下文爆炸、遗忘死胡同避坑指令与防流失策略。
- 跳过 `fusion_anchor_matrix_completeness_gate`、`fusion_table_read_approve_or_get` 或 `fusion_world_state_continuity_gate` 直接批量生视频，导致多视角串脸、台词情绪错位与跨集道具复活穿帮。
- 在局部瑕疵镜头上盲目整镜重生成，忽视 10 秒简报 `OPTION_A_SALVAGE`、`L1.5` 亚镜头续接与零算力 `Manga-FX` 动效挽救。
- 在留存归因分析中未校验幂等性而重复叠加 `ShotRecipe` 权重，或未确认撞锁就强行批量执行导演手令。
- 按工序或修订反复开评审窗口或高频轮询 `Event Outbox`。
