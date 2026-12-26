package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.storyboard.retake.RetakeOperation;

import java.util.Locale;

enum McpProjectTool {
    PRODUCTION_SCENE(false, "读取整场制作镜头、稿面时间、原片候选和选片版本。按场次和版本查询"),
    PRODUCTION_CAPABILITIES(false, "读取当前项目可用的整场 H3 工作流、槽位和画幅"),
    PRODUCTION_PLAN(true, "预检整场或指定片段的生成参数并保存计划，需本人回主站核对和授权，不发起生成"),
    PRODUCTION_EXECUTE(true, "仅凭主站对本凭证的单次明确委托提交已授权计划，会发起一次生成。使用计划版本与已确认摘要"),
    EDITOR_CAMERA_LIST(false, "查询当前凭证获邀的在线预演镜头与机位，view 为顺时针 30 度档位"),
    EDITOR_CAMERA_SUGGEST(true, "按邀请和修订号建议机位，view 为 0 至 11。仅当邀请含 staging 时可附群演数、动作和灯光，省略的项保持不变。由用户确认后加入草稿"),
    PRODUCTION_TAKE(false, "核对项目候选状态和原片实测信息"),
    PRODUCTION_PROPOSE(true, "将已确认区间保存为逐镜选片草稿，不送审或覆盖已批准版本"),
    EDITOR_DOCUMENT_LIST(false, "按对象分页查询共享工程及最新修订，下一页使用返回的 cursor"),
    EDITOR_DOCUMENT_GET(false, "读取共享工程指定修订的内容摘要、引用数量和版本"),
    EDITOR_PROPOSAL_GET(false, "读取指定工程提案的服务端差异"),
    WORKSPACE_GET(false, "读取项目、剧本和分镜主档 ID 与版本"),
    WORKSPACE_INITIALIZE(true, "补齐项目缺失的剧本或分镜主档"),
    SCRIPT_LIST(false, "分页读取分集或场次。分集剧情概述为 synopsis，剧本原文为 rawContent，可用 includeRawContent=false 省略原文"),
    SCRIPT_GET(false, "读取剧本、分集或场次详情。分集默认返回剧情概述 synopsis 和剧本原文 rawContent；主档可用 includeRawContent=true 读取原文"),
    SCRIPT_BATCH_GET(false, "按 ID 批量读取同类剧本对象的完整详情"),
    SCRIPT_CREATE(true, "在剧本或分集中追加分集或场次"),
    SCRIPT_BATCH_CREATE(true, "在同一剧本或分集中批量创建分集或场次，整批提交"),
    SCRIPT_UPDATE(true, "按版本更新剧本、分集或场次"),
    SCRIPT_BATCH_UPDATE(true, "按目标版本批量更新同类剧本对象，整批提交"),
    SCRIPT_DELETE(true, "按版本删除剧本场次"),
    SCRIPT_BATCH_DELETE(true, "在同一项目中按版本批量删除剧本场次，整批提交"),
    SCRIPT_REORDER_SCENES(true, "按剧本分集版本调整直属场次顺序，须传完整 ID 列表"),
    STORYBOARD_LIST(false, "分页读取分镜分集、场景或镜头"),
    STORYBOARD_GET(false, "读取分镜主档、分集、场景或镜头详情，包括提示词、自定义内容和媒体绑定"),
    STORYBOARD_BATCH_GET(false, "按 ID 批量读取同类分镜对象的完整详情"),
    STORYBOARD_CREATE(true, "在分镜父对象下追加分集、场景或镜头"),
    STORYBOARD_BATCH_CREATE(true, "在同一父对象下批量创建分镜分集、场景或镜头，整批提交"),
    STORYBOARD_UPDATE(true, "按版本更新分镜内容。原流程可设置视频审核 videoReviewStatus 和锁定 videoLocked。制剧工作台项目须由负责人在主站审核和解锁"),
    STORYBOARD_BATCH_UPDATE(true, "按目标版本批量更新同类分镜对象，整批提交"),
    STORYBOARD_REORDER(true, "按父对象版本调整直属分集、场次或镜头的顺序，须传完整 ID 列表"),
    STORYBOARD_DELETE(true, "按版本删除镜头或删除场次及场次内镜头"),
    STORYBOARD_BATCH_DELETE(true, "按版本批量删除镜头或分镜场景，删除场景会同时删除其镜头"),
    STORYBOARD_APPEND_SHOTS(true, "在同一场景内原子追加一批镜头"),
    STORYBOARD_VIDEO_GENERATE(true, "为指定分镜场次中的一个镜头提交视频生成。使用系统默认视频模型，完成后自动回填。返回 runId"),
    STORYBOARD_VIDEO_BATCH_GENERATE(true, "为同一分镜场次中指定的多个镜头提交一次视频生成流水线，完成后自动回填。返回 runId"),
    STORYBOARD_VIDEO_GET(false, "读取指定分镜场次中一个镜头的视频链接、版本、审核和锁定状态"),
    STORYBOARD_VIDEO_HISTORY(false, "读取当前镜头的审核、锁定状态及最近 30 条视频变更，按版本倒序，含操作者和时间"),
    STORYBOARD_VIDEO_BATCH_GET(false, "读取同一分镜场次中指定镜头的视频链接，或分页读取全场镜头的视频链接、版本、审核和锁定状态"),
    STORYBOARD_RETAKE_INSPECT(RetakeOperation.INSPECT, "检查分镜底片、实际帧率、音轨、历史版本、草稿和视频模型，不生成"),
    STORYBOARD_RETAKE_OPEN(RetakeOperation.OPEN, "按确认的原件区间建草稿。帧号从零开始，含入点不含出点，cuts 为实际硬切帧"),
    STORYBOARD_RETAKE_STATUS(RetakeOperation.STATUS, "恢复草稿，查询候选任务、试剪、耗时、提交秒数及采用帧数"),
    STORYBOARD_RETAKE_MARK(RetakeOperation.MARK, "保存实际切点，切点按升序排列，不含工作区间两端"),
    STORYBOARD_RETAKE_BIND(RetakeOperation.BIND, "选择同分镜历史原件或已导入片段，按素材入点等长取帧，不生成"),
    STORYBOARD_RETAKE_MEASURE(RetakeOperation.MEASURE, "核对候选原件的实际帧数、画幅、色彩和帧率，锁定素材版本"),
    STORYBOARD_RETAKE_OPTIONS(RetakeOperation.OPTIONS, "读取模型时长、工作流、分辨率及按序参考图"),
    STORYBOARD_RETAKE_PLAN(RetakeOperation.PLAN, "预检局部补拍。单段传 target 等，或用 segments 一次列出多处不重叠的选区及各自动作、引导、种子和图序。references 按顺序填参考图索引，核对拆段与总秒数"),
    STORYBOARD_RETAKE_GENERATE(RetakeOperation.GENERATE, "按已确认方案一次提交单段或多段付费补拍，每段一条。需原预检参数及 confirmation，不回填分镜"),
    STORYBOARD_RETAKE_PREVIEW(RetakeOperation.PREVIEW, "按全部启用区间试剪并核验无损母版，使用原声，不调用模型"),
    STORYBOARD_RETAKE_UNDO(RetakeOperation.UNDO, "撤回指定区间并从底片重剪，核验后需显式应用"),
    STORYBOARD_RETAKE_CANCEL(RetakeOperation.CANCEL, "取消本草稿的候选或试剪任务"),
    STORYBOARD_RETAKE_APPLY(RetakeOperation.APPLY, "采用已验收的试剪，将无损母版和封面写回原分镜"),
    STORYBOARD_RETAKE_RESTORE(RetakeOperation.RESTORE, "按历史分镜版本恢复视频和封面，不调用模型"),
    PROMPT_GET(false, "读取指定镜头或资产的提示词槽位和版本"),
    PROMPT_BATCH_GET(false, "批量读取同类镜头或资产的指定提示词槽位和版本"),
    PROMPT_SET(true, "按版本首次填写、修改或清空指定提示词槽位"),
    PROMPT_BATCH_SET(true, "按版本批量填写、修改或清空同类对象的指定提示词槽位，整批提交"),
    ASSET_LIST(false, "分页读取项目资产，或按父资产读取子资产及其时间线和表现状态"),
    ASSET_GET(false, "读取主资产设定，或子资产的时间线、表现状态、外观描述和生图提示词"),
    ASSET_BATCH_GET(false, "按 ID 批量读取资产详情。kind 为 asset 时，每条主资产的 items 同时返回全部子资产详情"),
    ASSET_CREATE(true, "一次创建主资产及其多个子资产，或向已有主资产追加一个子资产"),
    ASSET_BATCH_CREATE(true, "批量创建主资产，或在同一主资产下批量追加子资产，整批提交"),
    ASSET_UPDATE(true, "按版本更新资产设定，或更新子资产的时间线、表现状态、外观和生图提示词"),
    ASSET_BATCH_UPDATE(true, "按版本批量更新主资产或子资产，整批提交。更新子资产时，统一填写顶层 expectedParentVersion 或逐项填写 targets[].expectedParentVersion"),
    ASSET_BATCH_DELETE(true, "按版本批量删除主资产及其子资产，或仅删除同一主资产下指定的子资产"),
    PROJECT_CREATE(true, "在当前身份所属空间创建项目，仅限全范围写凭证"),
    STORYBOARD_FRAME_GENERATE(true, "按已保存的首尾帧提示词异步生成前置或正式帧"),
    DIALOGUE_TTS_SUBMIT(true, "按镜头对白异步生成听审样声或正式配音"),
    ASSET_IMAGE_GENERATE(true, "使用子资产已保存的生图提示词提交单张图片生成，完成后自动回填。返回 runId"),
    ASSET_IMAGE_BATCH_GENERATE(true, "为同一项目中指定的多个子资产提交一次生图流水线，完成后自动回填。返回 runId"),
    GENERATION_GET(false, "按 runId 查询资产生图或分镜视频，按 jobId 查询分镜帧或配音作业"),
    MEDIA_GET(false, "读取项目媒体原件元数据和下载路径"),
    MEDIA_BATCH_GET(false, "按媒体 ID 批量读取项目原件的元数据和下载路径"),
    MEDIA_BIND(true, "按版本绑定已上传的原件、替换或清空指定槽位"),
    MEDIA_BATCH_BIND(true, "按版本批量绑定、替换或清空同类对象的媒体槽位，整批提交"),
    GOVERNANCE_STATE_GET(false, "查询目标对象的治理状态机、版本号、锁稿基线、标脏原因及活跃租约"),
    GOVERNANCE_STATE_TRANSITION(true, "按乐观锁版本流转目标对象的治理状态（DRAFT/IN_REVIEW/APPROVED/LOCKED/REJECTED/DIRTY）"),
    GOVERNANCE_LEASE_ACQUIRE(true, "为指定目标集合申请或续占带 TTL 的并发写入租约，防止跨 worker 冲突写入"),
    GOVERNANCE_LEASE_RENEW(true, "续期已持有的目标写入租约"),
    GOVERNANCE_LEASE_RELEASE(true, "主动释放已持有的目标写入租约"),
    GOVERNANCE_LEASE_LIST(false, "查询项目或指定目标当前的活跃并发写入租约"),
    GOVERNANCE_GATE_CHECK(false, "运行平台确定性四维结构 Gate（剧本场次覆盖率、悬空引用、镜头唯一性、媒体完备性），输出结构化阻塞报告"),
    MEDIA_PRECHECK_RUN(true, "对视频/媒体执行入审前多模态技术预检（流指标、黑屏/静音异常、关键帧与字幕对齐）并自动分流"),
    MEDIA_PRECHECK_GET(false, "读取指定目标最近一次媒体技术预检报告"),
    DECISION_SUBMIT(true, "向人类监督决策台提交里程碑锁稿（MILESTONE_LOCK）或异常升级（EXCEPTION_ESCALATION）待决事项"),
    DECISION_LIST(false, "分页或按状态查询项目监督决策台待决与已决事项"),
    DECISION_GET(false, "按 decisionId 查询人类裁决结果及已签发的受控覆写授权令牌"),
    LINEAGE_SYNC(true, "同步或登记项目全链路创作血缘图（剧本场次 -> 资产 -> 分镜镜头 -> 视频）"),
    LINEAGE_MANIFEST_GET(false, "获取最小重跑清单（Minimal Re-run Manifest），精准列出 REJECTED/DIRTY/PRECHECK_FAILED 目标及原因"),
    AESTHETIC_CONTEXT_GET(false, "拉取项目级人类审美与连续性约束上下文（正向标杆、高频缺陷规避与导演指令）供生成注入"),
    OBSERVABILITY_FUNNEL_GET(false, "查询项目工序漏斗、Gate 一次通过率、缺陷热点及算力预算消耗状态"),
    // === BEGIN PHASE 2A ===
    BIBLE_VARIANT_UPSERT(true, "新增或更新剧集圣经角色跨集跨场状态变体，并强制校验定妆参考媒体同项目归属"),
    BIBLE_SCENE_RIG_UPSERT(true, "新增或更新场次连续性锚点包 SceneRig（主视觉基准图、主光源色温、180°空间轴线与在场道具）"),
    CONTEXT_PACK_GET(false, "单次聚合获取工序级 Context Pack（剧本片段、生效角色变体、SceneRig、邻镜尾帧接力、审美约束与未解决缺陷，支持 tokenBudgetChars 裁剪）"),
    SHOT_PLAN_VALIDATE(false, "校验分镜时长物理遵循窗口、单节拍过载、冲突运镜、台词时长溢出与连续短镜碎切割裂风险，并输出原子拆镜接力提案"),
    VIDEO_PROMPT_COMPILE(true, "将 8 维结构化提示词槽位与剧集圣经/上镜尾帧确定性编译为 H3 视频提示词与参考媒体绑定清单"),
    VIDEO_PROMPT_COMPLETENESS_GATE(false, "对 8 维结构化提示词或自由文本提示词执行 0-100 完整度与连续性确定性门禁审查并输出补齐处方"),
    VLM_CRITIC_EVALUATE(true, "对托管成片执行真实 FFmpeg 抽帧宫格接触表 + 尾帧提取 + 5 维视觉连续性预审与前置自愈/超限升级路由"),
    VLM_CRITIC_GET(false, "读取指定目标最近一次多模态视觉连续性预审报告、宫格媒体 ID、尾帧锚点与自愈处方"),
    VOICE_CAST_UPSERT(true, "新增或更新角色音色锚点配置（voiceCode、语速倍率、默认情绪与样音）"),
    DIALOGUE_AUDIO_BIND(true, "绑定分镜配音音频或合成占位导轨，通过真实 FFprobe 测量时长并回写驱动分镜时长校验"),
    ANIMATIC_RENDER(true, "调用真实 FFmpeg 合成 2D Animatic 动态故事板预演视频并可选发起 ANIMATIC_PRE_VIZ 里程碑锁稿"),
    TIMELINE_MANIFEST_UPSERT(true, "新增或更新声明式多轨粗剪时间线清单（视频轨、J/L-Cut 对白轨、BGM 闪避轨与字幕轨）"),
    TIMELINE_HOT_SWAP_SHOT(true, "在保留原有音频桥接与时间线拓扑前提下热替换单个分镜成片素材并标记粗剪待重渲染"),
    TIMELINE_RENDER_ROUGH_CUT(true, "调用真实 FFmpeg 按时间线清单渲染多轨粗剪成片并生成总时间码反查映射表"),
    TIMELINE_RESOLVE_TIMECODE(false, "根据粗剪总进度条秒数精确反查所属镜头 shotId、镜号与镜内相对时间戳"),
    // === END PHASE 2A ===
    // === BEGIN PHASE 2B ===
    TOURNAMENT_CREATE(true, "针对关键决策锚点创建 2..4 路并行多变体探索赛马会话"),
    TOURNAMENT_CANDIDATE_SUBMIT(true, "向多变体赛马会话提交一路候选分支并从探索预算池原子记账"),
    TOURNAMENT_RESOLVE(true, "人类选定赛马胜出分支并跨候选吸收局部特征，沉淀至项目审美标杆库"),
    BUDGET_POOL_STATUS(false, "查询项目探索赛马预算池与量产执行预算池的双池消耗与剩余额度"),
    REPAIR_ANNOTATE_AND_COMPILE(true, "提交帧级时间戳与画面局部框选批注，自动编译 L1/L2/L3 三级微创返修处方"),
    REPAIR_PRESCRIPTION_LIST(false, "查询项目或指定目标的三级微创返修处方列表"),
    REPAIR_PRESCRIPTION_ACK(true, "签收或标记微创返修处方执行完成回执"),
    RUN_CREATE_OR_GET(true, "创建或幂等获取平台原生 Production Run 编排台账与 11 道工序状态机"),
    RUN_STAGE_ADVANCE(true, "推进 Production Run 工序状态或修订轮次（含唯一评审会话锁与 5 轮自动升级）"),
    RUN_BIND_REVIEWER(true, "为 Production Run 绑定唯一复用评审会话锁，防止重复开评审会话"),
    EVENT_SUBSCRIPTION_UPSERT(true, "注册或更新项目 Webhook 反应式事件订阅（内置 SSRF 校验与 HMAC-SHA256 签名）"),
    EVENT_OUTBOX_PULL(false, "按增量游标 afterEventId 与事件类型过滤拉取事务级 Event Outbox 事件"),
    EVENT_CURSOR_ACK(true, "确认消费者增量事件消费游标位点"),
    TRAJECTORY_RECORD(true, "记录目标 v0..vN 演化轨迹快照（时长/动作节拍/提示词维度/模型参数/算力消耗/裁定）"),
    TRAJECTORY_DIFF_GET(false, "读取目标 v0..vN 演化轨迹对比与连续返修卡壳诊断"),
    SHOT_RECIPE_DISTILL(true, "从一次过审或标杆镜头蒸馏沉淀 8 维提示词骨架与黄金时长窗口 ShotRecipe 配方"),
    SHOT_RECIPE_RECOMMEND(false, "按题材画风、场次类型、景别运镜与目标时长召回 Top-K 高胜率 ShotRecipe 配方"),
    SHOT_RECIPE_FEEDBACK(true, "回传 ShotRecipe 复用后的过审/打回结果以动态升降权"),
    FLYWHEEL_METRICS_GET(false, "查询跨集一次过审率曲线、单已签收镜头平均成本曲线及 L1/L2/L3 返修分布"),
    // === END PHASE 2B ===
    // === BEGIN PHASE 3A ===
    NARRATIVE_CONTRACT_UPSERT(true, "新增或更新单集漫剧留存契约（开场3秒钩子、爽点间隔、纯对白上限与集末断章）"),
    NARRATIVE_BEAT_UPSERT(true, "新增或更新结构化叙事节拍（类型、时长、动作密度、张力评分与知情权引用）"),
    FORESHADOW_LEDGER_UPSERT(true, "新增或更新跨集伏笔投放与回收账本记录"),
    EPISTEMIC_STATE_UPSERT(true, "新增或更新角色跨集知情权状态矩阵与防穿帮泄露关键词"),
    NARRATIVE_GATE_EVALUATE(false, "评估单集叙事钩子/反站桩/断章/知情权/伏笔门禁，并可选返回全季心电图与知情权上下文切片"),
    STAGE_BLOCKING_UPSERT(true, "新增或更新镜头2.5D舞台走位坐标、朝向、持物手与摄像机视锥并确定性推导银幕投影"),
    STAGE_BLOCKING_VALIDATE_SCENE(false, "校验同场次跨镜正反打180°轴线跳轴与无声明角色瞬移，给出镜像修正机位"),
    STAGE_KEYFRAME_PAIR_COMPOSE(true, "事务外绘制双联2.5D空间引导图并绑定首尾双关键帧，可选同步回写8维提示词规范"),
    STAGE_BLOCKING_GET(false, "读取镜头2.5D舞台走位方案、投影推导结果与首尾双关键帧锚点对"),
    PERFORMANCE_DIALOGUE_ROUTE(true, "配置镜头对白表演路由（LIPSYNC/OS/VO/BREATH）与自动闭嘴/口型约束子句"),
    PERFORMANCE_LIPSYNC_VERIFY(true, "事务外执行真实PCM声压包络与下半脸口部运动对齐分析，拦截腹语静止或OS张嘴穿帮"),
    SOUNDSCAPE_CUE_REGISTER(true, "注册同项目托管BGM/SFX声景素材，或通过FFmpeg合成标准原型声景音频"),
    SOUNDSCAPE_CUE_SEARCH(false, "按类别与情绪关键词检索项目声景库"),
    SOUNDSCAPE_MIX_PLAN_UPSERT(true, "新增或更新单集多轨声景混音编排（BGM段落、卡点SFX、人声闪避与-14 LUFS母带配置）"),
    EPISODE_MASTER_RENDER(true, "事务外调用FFmpeg执行BGM闪避混音、卡点SFX、-14 LUFS标准化、ebur128实测与Java2D字幕成片渲染"),
    // === END PHASE 3A ===
    // === BEGIN PHASE 3B ===
    MODEL_PROFILE_UPSERT(true, "新增或覆盖项目级异构视频模型与生成模式能力画像"),
    MODEL_PROFILE_LIST(false, "查询项目生效的异构视频模型能力画像与拉普拉斯平滑胜率"),
    SHOT_TIER_CLASSIFY_AND_ROUTE(true, "对分镜执行 S/A/B 算力分级、异构多模型路由并确定性编译目标模型提示词方言"),
    SHOT_ROUTE_REPORT_OUTCOME(true, "回填路由执行结果并平滑更新胜率，失败时沿降级链自动切换模型并重编译方言"),
    SHOT_B_TIER_25D_RENDER(true, "在数据库事务外调用真实 FFmpeg 将同项目静态图渲染为 B 级 2.5D 微动过渡视频"),
    AUTONOMY_POLICY_UPSERT(true, "配置项目级分级自动驾驶治理策略与强制人工审批里程碑"),
    AUTONOMY_GATE_EVALUATE(true, "执行目标级自动驾驶放行或挂起裁决（含审美校准红牌与必审里程碑保护）"),
    TASTE_CALIBRATION_RECORD(true, "记录人类推翻 VLM 的正负视觉审美校准样本并同步沉淀至项目审美记忆库"),
    TASTE_CALIBRATION_PACK_GET(false, "获取项目当前生效的正负审美校准标尺、维度偏移与 Few-Shot 判例提示词"),
    SCREENING_WORKSPACE_GET(false, "单次聚合获取总导演沉浸看片室（最新粗剪/预演、候选对照、五轨对齐镜头时间轴与省审统计）"),
    SEASON_BATCH_DRY_RUN(true, "执行整季多集开工前零算力试算沙盒，输出算力区间、预算缺口与人类停靠点清单"),
    SEASON_BATCH_CREATE_AND_START(true, "创建并启动整季多集并行制片 DAG 批次（含跨集衔接依赖与共享资产清单）"),
    SEASON_DAG_CLAIM_NEXT(true, "并发安全领活下一个 READY 的整季 DAG 节点（严格受 max_parallel_episodes 约束）"),
    SEASON_DAG_NODE_COMPLETE(true, "回填整季 DAG 节点完成状态并按拓扑自动解锁下游节点"),
    SEASON_CIRCUIT_TRIP(true, "触发跨集血缘实时熔断器，原子冻结其他集数依赖脏资产的节点并记录避免浪费算力"),
    SEASON_CIRCUIT_RECOVER(true, "校验上游脏资产已脱离 DIRTY 后精准解冻恢复跨集熔断节点"),
    // === END PHASE 3B ===
    // === BEGIN PHASE 4A ===
    ANCHOR_MATRIX_UPSERT(true, "新增或更新角色变体/道具多视角定妆锚点矩阵并重算完备度门禁"),
    ANCHOR_MATRIX_COMPLETENESS_GATE(true, "按机位方位角、景别与镜头分级校验多视角定妆锚点完备度并回写门禁状态"),
    SCALE_LINEUP_COMPOSE(true, "事务外调用 Java2D 按真实 height_cm 合成角色身高比例尺 PNG 标定板"),
    VIEW_AWARE_REF_PACK_COMPILE(true, "按机位方位角优选定妆参考槽位并合成实拍级首尾防串脸锚定板"),
    VIEW_AWARE_REF_PACK_GET(false, "读取镜头机位感知参考图装配包与防串脸分区布局"),
    SUBSHOT_SURGERY_PLAN_CREATE(true, "创建 L1.5 亚镜头微创手术计划并用 FFmpeg 提取黄金保留段末帧锚点"),
    SUBSHOT_SURGERY_SPLICE_EXECUTE(true, "事务外执行 FFmpeg 亚镜头断点续接/黑白打击闪帧遮罩/变速裁切无缝拼接"),
    MANGA_FX_SPEC_UPSERT(true, "新增或更新声明式漫剧原生分格、速度线、闪帧震屏、拟声花字与情绪调色层配置"),
    MANGA_FX_RENDER(true, "事务外使用 Java2D 叠层与 FFmpeg 滤镜图渲染漫剧原生分格与动效成片"),
    MANGA_FX_SPEC_GET(false, "读取镜头漫剧原生分格与动效合成层配置"),
    VOCAL_ACTING_SCORE_UPSERT(true, "新增或更新可执行对白表演谱（情绪唤醒度、语速、气口、抢白接力模式）并重置门禁"),
    SCENE_ACOUSTIC_RIG_UPSERT(true, "新增或更新场次声学空间预设（混响干湿比、高/低通滤波与距离衰减）"),
    VOCAL_PROSODY_EMOTION_GATE(true, "事务外真实解码 PCM 测算 RMS 与动态范围，拦截情绪能量错位台词"),
    TABLE_READ_RENDER(true, "事务外执行声学滤波与 -250ms 抢白叠音混音，渲染整集 Table Read 音轨与轻量预览"),
    TABLE_READ_APPROVE_OR_GET(true, "查询整集 Table Read 会话或由人类总导演审批锁定对白节奏"),
    // === END PHASE 4A ===
    // === BEGIN PHASE 4B ===
    WORKBENCH_CHECKOUT(true, "检出指定工序精简 MCP 工具白名单工作台、申请目标租约并聚合裁剪上下文包"),
    WORKBENCH_COMMIT_STAGE(true, "校验工序门禁核对单后提交或中止工作台会话并安全释放目标租约"),
    WORLD_STATE_DELTA_APPLY(true, "应用单集世界状态变更 delta 并确定性计算 EXIT 快照与 SHA-256 指纹"),
    WORLD_STATE_CONTINUITY_GATE(false, "校验跨集 Ep(N).EXIT 与 Ep(N+1).ENTRY 连续性，硬拦截道具复活、伤势重置与空间瞬移"),
    GOLDEN_DRIFT_EVALUATE(true, "事务外对比第 1 集黄金基准帧与当前集直方图/外观/口癖漂移，超阈自动熔断自动驾驶"),
    DEAD_END_MEMORY_RECORD_OR_LIST(true, "按作用域与失败签名去重累加死胡同避坑记忆，或查询有效避坑指令列表"),
    EXECUTIVE_BRIEF_GENERATE_OR_GET(true, "基于修订历史、死胡同记忆、预算池与模型胜率生成总导演 10 秒拍板简报与 3 方案卡"),
    EXECUTIVE_BRIEF_CHOOSE_OPTION(true, "拍板选定 10 秒简报方案卡并同事务裁定 Decision Inbox、生成处方或豁免令牌"),
    DIRECTOR_DIRECTIVE_DRY_RUN(true, "解析结构化或受控中文导演手令，零副作用 Dry-Run 输出命中目标、撞锁数与预估积分/时长"),
    DIRECTOR_DIRECTIVE_EXECUTE(true, "按全局锁序单事务批量执行导演手令（撞锁须显式确认）并发布单条聚合事件"),
    DIRECTOR_DIRECTIVE_LIST(false, "查询项目全局导演手令 Dry-Run 与已执行台账"),
    RELEASE_SAFE_ZONE_PRECHECK(true, "事务外执行 FFprobe/FFmpeg/Java2D 平台 UI 安全区预检并生成热区预览图"),
    RELEASE_BUNDLE_PACKAGE(true, "事务外封装商业投放发行包（安全区预览图、3张标题封面、3秒钩子导流片与合规清单）"),
    RETENTION_TELEMETRY_INGEST(true, "回填单集平台真实观众留存时间码曲线与完播/付费转化指标"),
    RETENTION_ATTRIBUTION_ANALYZE(true, "将留存曲线时间码精确归因回具体镜头、叙事节拍与 ShotRecipe 权重飞轮"),
    RETENTION_PLAYBOOK_RECOMMENDATIONS(false, "查询基于真实留存归因生成的防流失编导策略建议汇总"),
    // === END PHASE 4B ===
    // BEGIN PHASE 5A
    SCRIPT_IR_COMPILE_AND_GATE(true, "SCRIPT 编译单集剧本块并校验资产预算、口播与可拍性"),
    SCRIPT_IR_LOCK_AND_DERIVE(true, "SCRIPT 使用单次人类授权锁稿并派生叙事节拍与资产草案"),
    ACTION_SEQUENCE_UPSERT_AND_GATE(true, "SHOT_PLAN 编排连续动作并检查相邻镜头动势"),
    ACTION_HITSTOP_RENDER(true, "SURGICAL_REPAIR 使用托管视频离线合成变速与打击顿帧"),
    RUN_DELTA_REVIEW_COMPILE(true, "全工序复用生产运行评审会话并生成增量证据"),
    PROVIDER_GATEWAY_EXECUTE_OR_RECORD(true, "VIDEO_SUBMIT 审计通道健康、审批模型切换与安全转写重试"),
    PHASE5A_OVERVIEW_GET(false, "全工序只读查看剧本、动作、复审和通道健康"),
    // END PHASE 5A
    // BEGIN PHASE 5B
    ATTENTION_TRIAGE_BUILD(true, "生成单集三色审片、三帧胶片墙和最多 90 秒精华带"),
    ATTENTION_TRIAGE_DECIDE(true, "导演签收或授权，项目凭证不能代替本人拍板"),
    CANVAS_REDLINE_TO_PRESCRIPTION(true, "将原片上的时空框选编译为亚镜头计划或漫剧动效层"),
    STUDIO_IP_VAULT_PROMOTE(true, "将已签收或留存验证的资产晋升到工作室金库"),
    STUDIO_IP_VAULT_FORK(true, "将同一所有者的金库快照独立克隆到当前项目"),
    SEASON_CANON_HANDOVER(true, "将上季锁稿正史继承到当前项目首集"),
    PHASE5B_OVERVIEW_GET(false, "读取分集审片、可访问的金库资产和继承记录");
    // END PHASE 5B

    final boolean write;
    final String description;
    final RetakeOperation retake;

    McpProjectTool(RetakeOperation retake, String description) {
        this.retake = retake;
        this.write = retake.write;
        this.description = description;
    }

    McpProjectTool(boolean write, String description) {
        this.retake = null;
        this.write = write;
        this.description = description;
    }

    String toolName() {
        return "fusion_" + name().toLowerCase(Locale.ROOT);
    }

    boolean canReplaceContent() {
        return switch (this) {
            case SCRIPT_UPDATE, SCRIPT_BATCH_UPDATE, SCRIPT_DELETE, SCRIPT_BATCH_DELETE, SCRIPT_REORDER_SCENES,
                 STORYBOARD_UPDATE, STORYBOARD_BATCH_UPDATE, STORYBOARD_DELETE, STORYBOARD_BATCH_DELETE, STORYBOARD_REORDER,
                 PROMPT_SET, PROMPT_BATCH_SET, ASSET_UPDATE, ASSET_BATCH_UPDATE, ASSET_BATCH_DELETE,
                 ASSET_IMAGE_GENERATE, ASSET_IMAGE_BATCH_GENERATE, STORYBOARD_VIDEO_GENERATE, STORYBOARD_VIDEO_BATCH_GENERATE,
                 STORYBOARD_RETAKE_APPLY, STORYBOARD_RETAKE_RESTORE, MEDIA_BIND, MEDIA_BATCH_BIND -> true;
            default -> false;
        };
    }
}
