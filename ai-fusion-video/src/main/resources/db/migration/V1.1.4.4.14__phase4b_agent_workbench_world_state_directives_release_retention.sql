-- Phase 4B：工序态精简 MCP 工作台与跨集世界状态结算/防漂移/死胡同记忆库 + 总导演十秒拍板简报舱与全局导演手令 + 多端投放安全区封装与观众留存时间码归因飞轮
-- 严格遵守 Phase 4A/4B 并行隔离契约：固定版本 V1.1.4.4.14（Phase 4A 独占 V1.1.4.4.13，严禁创建 .13）
-- 表清单（共 9 张新表）：
--   afv_agent_workbench_session / afv_world_state_snapshot / afv_golden_drift_audit / afv_dead_end_memory
--   afv_executive_decision_brief / afv_director_directive
--   afv_release_package_bundle / afv_retention_telemetry_curve / afv_retention_shot_attribution

CREATE TABLE afv_agent_workbench_session (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    run_id bigint NULL COMMENT '关联 Production Run 编号',
    stage_code varchar(48) NOT NULL COMMENT '工序编码：SCRIPT / ASSET_ANCHOR / SHOT_PLAN / VIDEO_PROMPT / VIDEO_SUBMIT / SURGICAL_REPAIR / MASTER_RELEASE',
    scope_target_key varchar(128) NOT NULL COMMENT '作用域规范化目标键（CanonicalTargetKey）',
    holder_id varchar(128) NOT NULL COMMENT '持锁 Worker 或 Agent 身份',
    lease_tokens_json text NULL COMMENT '已申请或续约的目标租约令牌列表 JSON',
    curated_tool_names_json text NOT NULL COMMENT '按工序精简映射的 MCP 工具白名单 JSON',
    gate_checklist_json text NOT NULL COMMENT '本工序必过门禁核对单 JSON',
    token_budget int NOT NULL DEFAULT 2400 COMMENT '上下文预算上限（估算 Token）',
    compressed_context_json longtext NULL COMMENT '按 token_budget 裁剪聚合后的工序上下文包 JSON',
    session_status varchar(24) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE / COMMITTED / ABORTED',
    checked_out_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '检出时间',
    committed_at datetime NULL COMMENT '提交或中止时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_wb_session_project_status (project_id, session_status, stage_code),
    KEY idx_wb_session_scope (project_id, scope_target_key, holder_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='工序态精简 MCP 工作台检出会话';

CREATE TABLE afv_world_state_snapshot (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_no int NOT NULL COMMENT '分集序号',
    boundary_type varchar(16) NOT NULL COMMENT '边界类型：ENTRY / EXIT',
    entity_key varchar(128) NOT NULL COMMENT '规范化实体键（CanonicalTargetKey，如 ASSET:12 / ASSET_ITEM:5）',
    location_scene_code varchar(96) NULL COMMENT '所在场次空间编码',
    active_variant_id bigint NULL COMMENT '当前生效外观变体编号',
    injury_state_tag varchar(64) NULL COMMENT '伤势/状态标签（如 HEALTHY / LEFT_ARM_INJURED）',
    prop_inventory_json text NULL COMMENT '持有道具清单 JSON',
    relationship_tension_json text NULL COMMENT '与其他实体关系张力映射 JSON',
    timeline_marker varchar(128) NULL COMMENT '剧内时间轴标记',
    state_hash varchar(64) NOT NULL COMMENT '确定性状态指纹 SHA-256',
    locked tinyint NOT NULL DEFAULT 0 COMMENT '是否已锁定基线：1是 0否',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_world_state_boundary (project_id, episode_no, boundary_type, entity_key),
    KEY idx_world_state_project_ep (project_id, episode_no, boundary_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='跨集世界状态确定性入出境快照';

CREATE TABLE afv_golden_drift_audit (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_no int NOT NULL COMMENT '被审计分集序号',
    baseline_episode_no int NOT NULL DEFAULT 1 COMMENT '初代黄金基准分集序号',
    palette_histogram_drift decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '色板直方图 L1/Wasserstein 综合漂移（0..1）',
    identity_feature_drift decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '角色外观特征偏离度（0..1）',
    persona_speech_drift decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '人设口癖与禁用词违背率（0..1）',
    composite_drift_score decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '综合画风与人设漂移分（0..1）',
    alert_level varchar(24) NOT NULL DEFAULT 'HEALTHY' COMMENT '告警级别：HEALTHY / WARN / CIRCUIT_TRIP',
    autopilot_halted tinyint NOT NULL DEFAULT 0 COMMENT '是否已触发自动驾驶熔断停机：1是 0否',
    diagnosis_json longtext NULL COMMENT '漂移诊断明细 JSON',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_golden_drift_ep (project_id, episode_no),
    KEY idx_golden_drift_alert (project_id, alert_level)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='初代黄金基准防漂移审计雷达';

CREATE TABLE afv_dead_end_memory (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    scope_target_key varchar(128) NOT NULL COMMENT '规范化作用域目标键（CanonicalTargetKey）',
    stage_code varchar(48) NOT NULL COMMENT '工序编码',
    signature_hash varchar(64) NOT NULL COMMENT '失败模式去重指纹 SHA-256',
    failed_mutation_summary varchar(1000) NOT NULL COMMENT '失败改动摘要',
    rejection_code varchar(64) NOT NULL COMMENT '打回或失败原因码',
    avoidance_directive varchar(1000) NOT NULL COMMENT '注入后续 checkout 上下文的避坑指令',
    hit_count int NOT NULL DEFAULT 1 COMMENT '累计命中踩坑次数',
    active tinyint NOT NULL DEFAULT 1 COMMENT '是否生效：1生效 0停用',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_dead_end_sig (project_id, scope_target_key, signature_hash),
    KEY idx_dead_end_scope (project_id, active, stage_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='长程防重复踩坑死胡同记忆库';

CREATE TABLE afv_executive_decision_brief (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    decision_id bigint NOT NULL COMMENT '关联 Decision Inbox 编号',
    target_key varchar(128) NOT NULL COMMENT '规范化目标键（CanonicalTargetKey）',
    headline_conflict varchar(500) NOT NULL COMMENT '一句话核心冲突标题',
    attempts_root_cause varchar(2000) NOT NULL COMMENT '历史返修失败根因聚合摘要',
    visual_evidence_json text NULL COMMENT '视觉佐证媒体与关键指标 JSON',
    option_cards_json longtext NOT NULL COMMENT '三选一量化方案权衡卡 JSON',
    recommended_option_code varchar(48) NOT NULL COMMENT '推荐方案编码',
    selected_option_code varchar(48) NULL COMMENT '人类最终拍板方案编码',
    resolved_by bigint NULL COMMENT '拍板人用户编号',
    resolved_at datetime NULL COMMENT '拍板时间',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_exec_brief_decision (project_id, decision_id),
    KEY idx_exec_brief_project (project_id, selected_option_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='总导演十秒拍板简报舱';

CREATE TABLE afv_director_directive (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    directive_code varchar(96) NOT NULL COMMENT '手令唯一编码',
    raw_directive_text varchar(2000) NOT NULL COMMENT '原始自然语言或结构化手令文本',
    scope_selector_json text NOT NULL COMMENT '筛选作用域条件 JSON',
    patch_actions_json text NOT NULL COMMENT '编译后的批量修订动作 JSON',
    matched_targets_json longtext NOT NULL COMMENT 'Dry-Run 命中的目标明细 JSON',
    locked_target_break_count int NOT NULL DEFAULT 0 COMMENT '将触发破锁的已锁稿目标数量',
    estimated_credits_cost int NOT NULL DEFAULT 0 COMMENT '预估新增算力积分消耗',
    estimated_duration_delta_ms int NOT NULL DEFAULT 0 COMMENT '预估总时长变化（毫秒）',
    status varchar(24) NOT NULL DEFAULT 'DRY_RUN_READY' COMMENT '状态：DRY_RUN_READY / EXECUTED / CANCELLED',
    batch_override_token varchar(96) NULL COMMENT '批量破锁统一授权令牌',
    executed_by bigint NULL COMMENT '执行人用户编号',
    executed_at datetime NULL COMMENT '执行时间',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_director_directive_code (project_id, directive_code),
    KEY idx_director_directive_status (project_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='全局导演手令编译与批量执行台账';

CREATE TABLE afv_release_package_bundle (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_id bigint NOT NULL COMMENT '所属分镜分集编号',
    platform_profile varchar(32) NOT NULL COMMENT '平台档案：DOUYIN_9X16 / HONGGUO_9X16 / KUAISHOU_9X16 / BILIBILI_16X9 / REELSHORT_9X16',
    master_video_media_id varchar(64) NOT NULL COMMENT '源母带或成片托管媒体编号',
    aspect_ratio_matched tinyint NOT NULL DEFAULT 0 COMMENT '画幅比例是否匹配平台要求：1是 0否',
    safe_zone_passed tinyint NOT NULL DEFAULT 0 COMMENT '安全区遮挡预检是否通过：1是 0否',
    subtitle_occlusion_risk decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '字幕死区遮挡风险（0..1）',
    subject_roi_occlusion_risk decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '主体显著 ROI 遮挡风险（0..1）',
    safe_zone_preview_media_id varchar(64) NULL COMMENT 'Java2D 绘制的安全区热区叠加预览图媒体编号',
    cover_candidates_json longtext NULL COMMENT '3 张带标题花字封面候选列表 JSON',
    hook_teaser_media_id varchar(64) NULL COMMENT 'FFmpeg 实裁 3 秒钩子导流片 MP4 媒体编号',
    compliance_manifest_json longtext NULL COMMENT '合规敏感词扫描与模型溯源清单 JSON',
    bundle_status varchar(24) NOT NULL DEFAULT 'PRECHECKED' COMMENT '发行包状态：PRECHECKED / PACKAGED / BLOCKED',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_release_bundle_ep_plat (project_id, episode_id, platform_profile),
    KEY idx_release_bundle_project (project_id, bundle_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='多端商业投放安全区预检与发行包';

CREATE TABLE afv_retention_telemetry_curve (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_id bigint NOT NULL COMMENT '所属分镜分集编号',
    platform_profile varchar(32) NOT NULL COMMENT '平台档案',
    sample_views bigint NOT NULL DEFAULT 0 COMMENT '样本播放量',
    hook_3s_retention_rate decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '3 秒钩子留存率（0..1）',
    completion_rate decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '完播率（0..1）',
    paywall_conversion_rate decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '付费卡点转化率（0..1）',
    timecode_buckets_json longtext NOT NULL COMMENT '时间码区间留存曲线 JSON',
    ingested_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '回填时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_retention_curve_ep_plat (project_id, episode_id, platform_profile),
    KEY idx_retention_curve_project (project_id, episode_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='观众真实留存时间码遥测曲线';

CREATE TABLE afv_retention_shot_attribution (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    telemetry_id bigint NOT NULL COMMENT '关联留存曲线编号',
    episode_id bigint NOT NULL COMMENT '所属分镜分集编号',
    shot_id bigint NOT NULL COMMENT '映射命中的分镜镜头编号',
    start_ms bigint NOT NULL COMMENT '镜头起点毫秒',
    end_ms bigint NOT NULL COMMENT '镜头终点毫秒',
    retention_delta_pct decimal(7,4) NOT NULL DEFAULT 0.0000 COMMENT '区间留存变化百分点',
    attribution_class varchar(32) NOT NULL COMMENT '归因分类：VIRAL_HOOK_PEAK / HIGH_HOLD / DROP_OFF_SPIKE / DRAG_ZONE',
    linked_beat_type varchar(64) NULL COMMENT '关联叙事节拍类型',
    linked_recipe_id bigint NULL COMMENT '关联镜头配方编号',
    recipe_weight_delta decimal(6,4) NOT NULL DEFAULT 0.0000 COMMENT '商业验证后的配方权重调整量',
    playbook_recommendation varchar(1000) NULL COMMENT '防流失编导策略建议',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_retention_attr_project_ep (project_id, episode_id),
    KEY idx_retention_attr_telemetry (telemetry_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='观众留存时间码归因至镜头与配方台账';
