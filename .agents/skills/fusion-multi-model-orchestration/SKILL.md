---
name: fusion-multi-model-orchestration
description: 编排融光项目从想法、梗概和全季剧本到剧集圣经、资产生图、防割裂分镜、8 维 H3 视频提示词、2D Animatic 预演锁稿、多模态视觉预审、多轨粗剪与赛马/微创返修的多模型 AI-Native 制作流程。用于需要 GPT 导演、独立 worker、唯一复用 agy Gemini 评审会话和 Fusion MCP（50 个治理与创作工具）协同的项目。
---

## 角色分工表

| 工序 | 谁来做 | 用什么模型 | 输入 → 产出 |
| --- | --- | --- | --- |
| 想法 | 创意 worker | Codex / GPT | 用户需求 → 创意简报与范围（绑定 `Production Run`） |
| 故事梗概 | 编剧 worker | Codex / GPT | 创意简报 → 全季梗概（`SYNOPSIS` 里程碑锁稿） |
| 单集剧本 | 编剧 worker | Codex / GPT | 锁定梗概、集数 → 全部集的剧本（`EPISODE_SCRIPT` 里程碑锁稿） |
| 视觉资产、场景提取与剧集圣经 | 提取 worker | Codex / GPT + Fusion MCP | 全部剧本 → 资产/场景清单 + 跨集跨场角色变体（`fusion_bible_variant_upsert`）+ 场次 `SceneRig`（`fusion_bible_scene_rig_upsert`） |
| 视觉资产、场景提示词 | 提示词 worker | Codex / GPT + Fusion MCP | 清单、圣经上下文包（`fusion_context_pack_get`）、审美记忆（`fusion_aesthetic_context_get`）→ 逐项生图提示词 |
| Fusion 资产同步 | 同步 worker | Codex / GPT + Fusion MCP | 资产、提示词、目标租约 → 项目资产与子资产 ID、血缘图同步（`fusion_lineage_sync`） |
| Fusion 单张或批量生图 | 生图 worker | Codex / GPT + Fusion MCP（项目图像模型） | 已同步资产（关键锚点可走 `fusion_tournament_*` 2–4 路探索赛马）→ 定妆照/场景主视觉媒体 ID 与 `ASSET_LOOKDEV` 锁稿 |
| 分镜草案、拆场与音色导轨 | 分镜 worker | Codex / GPT + Fusion MCP | 全集剧本、圣经 `ContextPack`、高胜率配方（`fusion_shot_recipe_recommend`）→ 经 `fusion_shot_plan_validate` 校验的逐场逐镜接力链 + 音色锚点与配音时长（`fusion_voice_cast_upsert` / `fusion_dialogue_audio_bind`） |
| 2D Animatic 动态预演锁稿 | 预剪 worker | Codex / GPT + Fusion MCP | 已测时长配音 + 关键帧/分镜清单 → `fusion_animatic_render` 合成 2D 预演成片并提交 `ANIMATIC_PRE_VIZ` 里程碑锁稿 |
| 8 维 H3 视频提示词 | 提示词 worker | Codex / GPT + Fusion MCP | 锁定分镜、圣经与上镜尾帧、高胜率 `ShotRecipe` → `fusion_video_prompt_compile` 编译 8 维提示词并通过 `fusion_video_prompt_completeness_gate` 门禁 |
| Fusion 分镜同步 | 同步 worker | Codex / GPT + Fusion MCP | 分镜、8 维提示词与接力契约 → 镜头 ID、版本、血缘边与读回结果 |
| Fusion 分镜视频生成、视觉预审与多轨粗剪 | 提交与预审 worker | Codex / GPT + Fusion MCP（H3） | 已锁 Animatic 的镜头 → `runId` 回填、FFmpeg 技术预检（`fusion_media_precheck_run`）、VLM 连续性预审（`fusion_vlm_critic_evaluate`）与热替换多轨粗剪（`fusion_timeline_hot_swap_shot` / `fusion_timeline_render_rough_cut`） |

- 导演使用 GPT 系列模型，只做设计决策、里程碑锁稿、派工、赛马裁定和 Gate 裁定。查资料、产出正文、写代码、同步、生成、预检和渲染都由独立 worker 执行。
- 一次制作流程使用一个平台原生 `Production Run`（`fusion_run_create_or_get`）和一个 Orca Run，以及唯一一名 agy Gemini 评审 worker（通过 `fusion_run_bind_reviewer` 绑定唯一评审会话锁）。评审会话独立于执行会话，跨工序和修订轮次原样复用，每次只评一轮。导演依据报告裁定。
- 分镜视频的 Gemini 评审只核验提交回执、确定性 Gate/技术预检/VLM 预审结构化报告与目标对应关系；最终成片及粗剪视频直接交人类在监督决策台审看拍板，评审任务书不包含视频、抽帧或播放链接。

## 平台原生 AI-Native 流水线与事件驱动派工

### 1. 开工初始化与原生台账绑定
- 开工前由导演或初始化 worker 调用 `fusion_run_create_or_get` 创建/幂等获取平台原生 `Production Run`（含 11 道工序状态机），随后在首次启动唯一 Gemini 评审会话时通过 `fusion_run_bind_reviewer` 锁定唯一 `reviewerSessionId`，防止任何环节误开第二条评审会话。
- 每道工序推进与修订计数统一同步到 `fusion_run_stage_advance`（内置 5 轮上限自动升级至人类决策台），确保平台台账与 Orca Run 双侧一致。
- 跨机或并行写入前必须先通过 `fusion_governance_lease_acquire` 申请目标级带 TTL 写入租约（长任务用 `fusion_governance_lease_renew` 续期，完工用 `fusion_governance_lease_release` 释放），并在写工具携带 `holderId` / `dispatchId`；已锁稿对象（`LOCKED`）未经人类决策台签发 `overrideToken` 严禁覆写。

### 2. 上下文聚合与高胜率配方复用
- 提取、分镜、提示词和返修工序禁止手工拼凑零散上下文，统一调用 `fusion_context_pack_get`（可设 `tokenBudgetChars` 自动裁剪），一次拉齐剧本片段、当前集/场生效角色状态变体（`BibleCharacterVariant`）、场次 `SceneRig`（主光源/色温/180° 空间轴线/在场道具）、邻镜尾帧接力契约、项目审美记忆（正向标杆 + 高频缺陷规避 + 导演指令）、未解决缺陷与 Top-K 高胜率 `ShotRecipe`。
- 关键创意锚点（`CHARACTER_LOOKDEV`、`SCENE_KEY_VISUAL`、`ACTION_STORYBOARD`、`VIDEO_PROMPT_VARIANT`）在发散探索期使用 `fusion_tournament_create` / `fusion_tournament_candidate_submit` 跑 2–4 路并行赛马（独立计入探索预算池，不挤占量产执行池，可用 `fusion_budget_pool_status` 核对双池余量）；人类通过 `fusion_tournament_resolve` 选出胜出分支并跨候选吸收局部特征后，自动沉淀至审美记忆标杆库与 `ShotRecipe` 飞轮。

### 3. 防割裂分镜、8 维提示词门禁与 2D Animatic 锁稿
- 分镜拆场工序必须先调用 `fusion_shot_plan_validate` 校验单节拍遵循时长窗口（推荐 2.0s–5.0s，严禁超长单镜硬塞多动作或连续碎切无接力），并对相邻镜头声明显式连续性接力契约：`TAIL_TO_HEAD_FRAME`（尾帧接首帧）、`AXIS_EYELINE_MATCH_CUT`（轴线/视线匹配切）或 `AUDIO_JL_BRIDGE`（J/L-Cut 音频桥接）。
- H3 视频提示词工序必须通过 `fusion_video_prompt_compile` 将 8 维结构化槽位（主体变体锚点、场次光影锚点、景别轴线、运镜原语、起帧状态、单一原子动作弧、尾帧交接状态、风格与负向防崩护栏）编译为确定性提示词与参考媒体绑定清单；支持显式传入 `recipeId` 或自动按匹配的高胜率 `ShotRecipe` 补强负向护栏词、推荐接力模式与黄金时长区间提示，并强制通过 `fusion_video_prompt_completeness_gate`（≥ 85 分，0 BLOCKER）方可入库。
- **生视频前必经 Animatic 里程碑**：先通过 `fusion_voice_cast_upsert` 锁定角色音色、通过 `fusion_dialogue_audio_bind` 绑定真实配音或合成占位导轨并由 FFprobe 实测回写镜头时长；随后调用 `fusion_timeline_manifest_upsert` 建声明式时间线并调用 `fusion_animatic_render`（`submitMilestoneLock: true`）产出 2D Animatic 动态故事板预演，提交 `ANIMATIC_PRE_VIZ` 决策单，待人类在决策台批准锁稿后再放行批量 H3 视频生成。

### 4. 多模态前置自愈、多轨粗剪热替换与三级微创返修
- 视频出片回填后，按序执行：确定性四维结构 Gate（`fusion_governance_gate_check`）→ FFmpeg 技术预检（`fusion_media_precheck_run`，校验黑屏/静音/流参数/字幕对齐）→ **VLM 多模态视觉连续性预审**（`fusion_vlm_critic_evaluate`，自动抽帧宫格接触表与尾帧锚点并评分）。
  - 预审为 `SELF_HEAL_REQUIRED` 且在自愈轮次护栏内时，系统自动写入 `CRITIC_SELF_HEAL_REQUIRED` 事件携带缺陷维度与槽位修补处方，由执行 worker 精准局部自愈；超过自愈上限时自动 `ESCALATED_TO_HUMAN` 提交决策台，禁止无限烧算力。
  - 预审 `PASS` 后自动回填尾帧锚点至下一接力镜并写入 `GENERATION_COMPLETED` 事件；随后调用 `fusion_timeline_hot_swap_shot` 热替换该镜成片（保留原有 J/L-Cut 音频与时间线拓扑），再通过 `fusion_timeline_render_rough_cut` 渲染最新粗剪，人类可在总进度条任意秒数通过 `fusion_timeline_resolve_timecode` 反查对应 `shotId`。
- 人类审片发现问题时，通过帧级时间戳与归一化框选提交 `fusion_repair_annotate_and_compile`，由平台按三级微创策略自动路由：
  - **L1（`L1_TIMELINE_AUDIO_TRIM`）**：节奏拖沓、首尾停顿、切点割裂、J/L-Cut 偏移或字幕错字 → **零视频算力**，直接应用裁剪/倍速/音频桥接/字幕补丁至声明式多轨粗剪时间线（`autoApplyL1ToTimeline: true` 或一键应用）并重渲染粗剪；
  - **L2（`L2_ANCHORED_CONTROLLED_REGEN`）**：局部肢体/表情/道具瑕疵但整体光影构图合格 → 锁 seed、锁首尾帧锚点、冻结保留维度，仅放开受损维度微创重修；
  - **L3（`L3_UPSTREAM_LINEAGE_DIRTY`）**：动作过载需拆镜或上游设定偏差 → 自动触发 `ImpactLineageService` 沿血缘图级联标脏（未波及的已锁镜头保持锁定），执行 worker 只消费 `fusion_lineage_manifest_get` 最小重跑清单精准补拍。
- 每次产出与返修通过 `fusion_trajectory_record` / `fusion_trajectory_diff_get` 记录 v0..vN 演化轨迹与算力成本；一次过审标杆或赛马胜出镜头自动/显式调用 `fusion_shot_recipe_distill` 沉淀 8 维配方，复用后通过 `fusion_shot_recipe_feedback` 升降权，并通过 `fusion_flywheel_metrics_get` 持续追踪跨集一次过审率与单镜成本改善。

### 5. 零轮询反应式事件唤醒与 Orca 派工纪律
- 平台在 VLM 预审结论、人类决策台拍板（`DECISION_RESOLVED`，含 `ANIMATIC_PRE_VIZ` 锁稿放行）、血缘级联标脏（`LINEAGE_DIRTY_PROPAGATED`）、赛马裁定（`TOURNAMENT_RESOLVED`）、微创返修下发（`REPAIR_PRESCRIPTION_ISSUED`）与工序推进时均在同一事务写入 `Event Outbox`。外部编排器与执行 worker **优先通过 Webhook（`fusion_event_subscription_upsert`，HMAC-SHA256 验签）、SSE 推送流或游标增量拉取（`fusion_event_outbox_pull` + `fusion_event_cursor_ack`）实现零轮询唤醒**，避免频繁全表轮询。
- 在本地 MBP 或目标节点指定导演、执行和评审落点。本机显式用 `--environment local`。评审选定后固定机器、Gemini 模型和会话。
- 每道新工序用 `worker-start --spec-file` 新开一个 Codex 执行 worker。任务书独立可读，包含锁定输入、目标机器、允许操作、产出位置、预期值、核验方法和回报格式。Fusion 工序另附项目 ID、Run ID、对象 ID、租约 `holderId`、授权范围和允许写入的字段。跨机器只使用目标机可读的固定版本或任务书内证据。
- 执行 worker 回传固定版本的交付物及数字检查结果。分集、镜头、执行批次按工序汇总，每轮只送审一次。复审提供本轮变更、上轮阻塞项和受影响 Gate 所需证据，沿用未受影响且可追溯的核验结论。
- 同一 Run 只由一个导演派评审。在 `dev-docs/` 对应需求目录记录 Run ID、平台 `Production Run ID`、唯一评审会话标识、最新评审 Dispatch、锁定版本和每轮裁定。以工序和修订轮次标识每轮评审。发出前固定产出版本并记为「待回执」，取得回执后补记 Task、Dispatch 和可用的请求编号。已有待回执、在途任务或报告的同一轮只对账。暂停恢复或接手时先核对原 Run 和未结评审记录。任务书与原始回报放 `.local/verification/`。
- 首次具备送审条件时，用 `worker-start --run <Run ID> --keep-open --agent antigravity --model <Gemini 模型 ID> --spec-file <评审任务书>` 启动唯一评审会话，并立即调用 `fusion_run_bind_reviewer` 写入唯一评审会话锁。
- 后续等上一轮 `worker_done` 并裁定。用 `worker-show` 确认原会话可复用且空闲，再用 `send --to dispatch:<最近评审 Dispatch> --subject <本轮主题> --body-file <评审任务书>` 发下一轮，跨机器也使用该 Dispatch 地址。Task 和 Dispatch 可随轮次变化，以回执确认会话标识一致。已关闭或无法确认身份的会话禁止发送，回执显示另起会话时停报，禁止重新 `worker-start`。
- 评审 worker 只读核验本轮，按项一次回报工序、轮次、版本、预期值、实测值、证据和阻塞项。输入不足或环境阻塞也只回报一次。通过 `worker_done` 结束本轮，等待导演派工。禁止自发复审、派子评审或轮询产出。
- 导演等 Orca 回报或平台 Event Outbox 事件唤醒。未收到回报时只核对原任务状态，避免催评、重复发送和并发排队。暂停时评审保持空闲。本轮约定范围全部交付或流程已取消后，按 Orca 指南对拥有该会话资源的已结算 Dispatch 执行 `worker-release`。

## 工序与关卡

开工前由导演锁定集数、目标清单、上游版本和交付范围。按表顺序推进，导演记录 Gate 通过或人类在决策台明确放行后才派下一道工序。Orca Task 的 `succeeded` 表示回报已完成，导演仍须核对 Gate。评审通过要求当前版本的执行回报 1 份、同一评审会话的 Gemini 回报 1 份、必审项覆盖率 100% 和未解决阻塞项 0。审美或叙事判断由评审指出具体位置和理由，导演裁定。

初稿为第 0 轮。导演仅在发现 Gate 阻塞项并打回修改后推进轮次，最多修订 5 次。同一工序最多送审初稿 1 次和修订稿 5 次，普通建议不触发重评。以已核对的新版本复审，旧回报、重复唤醒或生成状态刷新均不触发评审。

| 工序 | Gate 通过条件 |
| --- | --- |
| 想法 | 创意简报 1 份；目标受众、类型、核心冲突、目标集数 4 项齐全；已完成 `fusion_run_create_or_get` 绑定。 |
| 故事梗概 | 全季梗概 1 份；前提、主角目标、主要冲突、结局 4 项齐全；覆盖全部计划集并通过 `SYNOPSIS` 里程碑锁稿。 |
| 单集剧本 | 唯一集号数等于计划集数，缺集和重复集均为 0；全部集过关并通过 `EPISODE_SCRIPT` 锁稿后才进入提取。 |
| 视觉资产、场景提取与圣经 | 剧本场次覆盖率 100%，`fusion_governance_gate_check` 悬空引用与重复标识为 0；关键角色跨场状态变体与场次 `SceneRig` 已入圣经。 |
| 视觉资产、场景提示词 | 锁定的生图目标各有 1 条非空提示词，已注入 `fusion_context_pack_get` 与审美约束；缺项、重复目标及未定义引用均为 0。 |
| Fusion 资产同步 | 目标读回覆盖率 100%，血缘图 `fusion_lineage_sync` 已同步；项目、资产层级、目标 ID 和提示词与清单差异数为 0。 |
| Fusion 单张或批量生图 | 关键锚点赛马已裁定；待生成目标最新有效结果的成功图片数达到要求，待完成或缺失媒体数为 0，并通过 `ASSET_LOOKDEV` 锁稿。 |
| 分镜草案、拆场与音色导轨 | 源场次覆盖率 100%，通过 `fusion_shot_plan_validate`（2.0s–5.0s 单节拍时长遵循 + 显式接力链，0 BLOCKER）；对白镜头已完成音色绑定与 FFprobe 时长校准。 |
| 2D Animatic 动态预演锁稿 | `fusion_animatic_render` 已生成可播放预演视频，`ANIMATIC_PRE_VIZ` 决策单已获人类批准锁稿（`animaticApproved = true`）。 |
| 8 维 H3 视频提示词 | 每个目标镜头通过 `fusion_video_prompt_compile`（关联圣经变体、`SceneRig`、尾帧与高胜率 `ShotRecipe`）且 `fusion_video_prompt_completeness_gate` 得分 ≥ 85、BLOCKER 为 0。 |
| Fusion 分镜同步 | 目标读回覆盖率 100%，顺序、提示词、资产、接力契约及血缘边差异数为 0。 |
| Fusion 分镜视频生成、预审与粗剪 | 提交 Gate 要求待生成目标 100% 对应有效 `runId`（缺失/重复/拒绝为 0）；回填后通过 `fusion_media_precheck_run` 与 `fusion_vlm_critic_evaluate`（`PASS`），完成 `fusion_timeline_hot_swap_shot` 与 `fusion_timeline_render_rough_cut`，交人类在决策台审看签收（问题镜走 L1/L2/L3 微创返修，过审标杆自动蒸馏 `ShotRecipe`）。 |

## 异常处理表

| 情况 | 处理 |
| --- | --- |
| 交付内容未通过 Gate | 导演一次汇总有证据的缺陷，打回执行 worker。收到修订版后在原评审会话复审。第 5 次修订后仍未通过则暂停（`fusion_run_stage_advance` 自动提交 `REWORK_LIMIT` 升级单），交人类决策台裁定。 |
| VLM 视觉预审未通过 | 护栏轮次内（`SELF_HEAL_REQUIRED`）按事件中的 `slotRepairSuggestions` 由执行 worker 定向自愈重跑；超出上限自动 `ESCALATED_TO_HUMAN` 提交决策台，禁止无限循环生视频。 |
| 评审限流、额度耗尽、原会话不可复用或已有多个评审 | 暂停并报告工序、轮次、原派工编号及阻塞原因。保留原 Run 与评审会话锁。禁止自动重试、另开评审、换机器或换模型绕过。 |
| 评审回执丢失、送达状态不明或重复唤醒 | 按记录查原 Task、Dispatch 或用 `request-show` 查原 CLI 请求。已在途就等原回报，已回报就复用原结果。只按 CLI 指示使用原请求 ID 恢复收发。状态无法确认则停报，禁止补派评审。 |
| 执行 worker 启动失败或失联 | 按 Orca 回执与恢复指南查原任务。原任务存活或租约/副作用未核实前保留占用。状态不明则停报。 |
| Fusion 写入或生成请求超时 | 已有 `runId` 就查询原生成运行。回执丢失且契约支持幂等时，沿用原工具、原参数和相同 `requestId` 重放以取回回执。无法确认安全重放或重放后结果仍不明时停报。 |
| 部分生成失败或上游设定变更 | 保留已成功的锁定媒体及任务。上游变更走 L3 血缘标脏后，仅按 `fusion_lineage_manifest_get` 最小重跑清单派修订任务；切点/节奏类问题优先走 L1 零算力时间线微调。 |
| 预算池超限或权限/契约不匹配 | 探索池与量产池分别受硬护栏保护，超限自动提交 `BUDGET_EXCEEDED` 决策单等待人类提额；启动前核实目标机器可用模型及 Fusion MCP 50 个监督与创作工具清单。 |

## 护栏

- 资产图片和分镜视频的单条或批量生成统一通过 Fusion MCP（`fusion_asset_image_generate` / `fusion_asset_image_batch_generate` 与 `fusion_storyboard_video_generate` / `fusion_storyboard_video_batch_generate`），以目标服务公布的工具契约为准。生成前确认权限、工具、预算池余量与 `ANIMATIC_PRE_VIZ` 锁稿状态，视频使用系统默认视频模型并确认其为 H3。条件不满足时暂停受影响工序并报告。
- 图片和视频生成均省略 `reviewModelId`，关闭 Fusion 生成后的额外外部 AI 审查（改用平台内置确定性预检与 VLM 连续性预审）。记录每批 `requestId`、`runId`、目标 ID 与生成前媒体绑定，按逐目标读回确认回填。视频批次按同一场次组织。未经人类决策台 `overrideToken` 授权禁止覆写已锁稿对象或滥用 `regenerate: true`。
- 同一个 Fusion 项目内，存在目标交集或共享受写入影响的父版本时，跨机器只允许一个写入或提交 worker 持有并发租约（`fusion_governance_lease_acquire`）。导演登记目标 ID、占用者、派工编号和在途任务，前一批完成或释放租约后再处理重叠目标。独立目标可并行，遵守服务端批次与并发限制。
- 同步前读取目标版本，写入后读回核对。所有写操作必须携带稳定 `requestId` 实现幂等重放。权限不足、版本冲突、租约冲突或目标不符时停止写入。
- 任务书仅携带已授权的项目数据与非敏感配置。凭据与 Webhook 签名密钥留在对应授权环境，由该机客户端在请求时使用。禁止将明文凭据、Token、Secret 放进提示词、任务书、回报、日志、Git 或转发到另一台机器；严禁在媒体预检/VLM 接口注入宿主机本地文件路径。
- 仅执行任务书授权的项目操作。删数据、覆盖锁定稿、跨池调额和发布均需对应授权。导演不能以自己的成品、转述或自评代替执行及评审回执。

## 常见错误

- 导演口头分工后自行把所有工序做完，导致产出质量下降。每道 Gate 必须能对上执行与独立评审的真实回报，导演自制版本不能作为该工序交付。
- 按工序、修订或缺失回执反复开评审窗口，耗尽 agy 额度。整个 Run 只启动一个评审会话并绑定 `fusion_run_bind_reviewer` 锁，按工序汇总送审，缺回执先查原派工。
- 跳过 `fusion_shot_plan_validate`、`fusion_video_prompt_completeness_gate` 或 `ANIMATIC_PRE_VIZ` 锁稿直接批量生 H3 视频，导致长镜动作失控、切点碎切与高返工率。
- 在需要 L1 剪辑微调（停顿、切点、J/L-Cut、字幕）时盲目整镜重生成视频，浪费量产预算池算力并引入漂移。
- 用高频轮询替代 `Event Outbox`（Webhook / SSE / 增量游标），造成无意义接口噪音与状态竞争。
