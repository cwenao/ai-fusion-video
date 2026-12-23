-- Phase 3B：镜头 S/A/B 算力分级与多模型方言路由 + 分级自动驾驶与 VLM 审美校准沉浸看片室 + 整季多集并行 DAG 与跨集血缘熔断试算沙盒
-- 严格遵守 Phase 3A/3B 并行隔离契约：固定版本 V1.1.4.4.12（Phase 3A 独占 V1.1.4.4.11）
-- 表前缀：afv_model_* / afv_shot_tier_* / afv_autonomy_* / afv_taste_calibration_* / afv_screening_* / afv_season_* / afv_cross_episode_*

CREATE TABLE afv_model_capability_profile (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL DEFAULT 0 COMMENT '所属项目编号：0表示平台内置默认画像，非0表示项目定制覆写',
    model_code varchar(64) NOT NULL COMMENT '异构模型编码，如 H3_FLAGSHIP / H3_STANDARD / FLF_BRIDGE_PRO / R2V_MULTI_CAST / H3_LITE / PARALLAX_25D_FFMPEG',
    generation_mode varchar(48) NOT NULL COMMENT '生成模式：FIRST_FRAME_I2V / FIRST_LAST_FRAME_FLF / MULTI_SUBJECT_R2V / STATIC_25D_MOTION',
    dialect_family varchar(48) NOT NULL COMMENT '提示词方言族：STRUCTURED_8SLOT_H3 / NATURAL_FLF_MOTION / INDEXED_SUBJECT_R2V / KEN_BURNS_25D_SPEC',
    display_name varchar(128) NULL COMMENT '展示名称',
    min_duration_sec decimal(5,2) NOT NULL DEFAULT 1.50 COMMENT '最小建议时长（秒）',
    max_duration_sec decimal(5,2) NOT NULL DEFAULT 6.00 COMMENT '最大遵循时长（秒）',
    cost_units_per_sec decimal(8,3) NOT NULL DEFAULT 8.000 COMMENT '每秒估算算力单元',
    prior_alpha int NOT NULL DEFAULT 3 COMMENT '拉普拉斯/Beta平滑先验成功数',
    prior_beta int NOT NULL DEFAULT 1 COMMENT '拉普拉斯/Beta平滑先验失败数',
    attempt_count int NOT NULL DEFAULT 0 COMMENT '累计实际调用尝试次数',
    first_pass_count int NOT NULL DEFAULT 0 COMMENT '累计一次通过次数',
    smoothed_win_rate decimal(6,4) NOT NULL DEFAULT 0.7500 COMMENT '平滑胜率评分（0..1）',
    fallback_model_code varchar(64) NULL COMMENT '故障降级链下一备选模型编码',
    enabled tinyint NOT NULL DEFAULT 1 COMMENT '是否启用：1启用 0停用',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_model_cap_profile (project_id, model_code, generation_mode),
    KEY idx_model_cap_enabled (project_id, enabled, smoothed_win_rate)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='异构视频模型与生成模式能力画像';

-- 平台内置 6 条开箱即用默认模型画像（project_id = 0）
INSERT IGNORE INTO afv_model_capability_profile (
    project_id, model_code, generation_mode, dialect_family, display_name,
    min_duration_sec, max_duration_sec, cost_units_per_sec,
    prior_alpha, prior_beta, attempt_count, first_pass_count, smoothed_win_rate,
    fallback_model_code, enabled
) VALUES
    (0, 'H3_FLAGSHIP', 'FIRST_FRAME_I2V', 'STRUCTURED_8SLOT_H3', 'H3 旗舰 I2V',
     2.00, 6.00, 11.000, 3, 1, 0, 0, 0.7500, 'H3_STANDARD', 1),
    (0, 'FLF_BRIDGE_PRO', 'FIRST_LAST_FRAME_FLF', 'NATURAL_FLF_MOTION', '首尾双锚点 FLF Pro',
     2.00, 5.50, 9.500, 3, 1, 0, 0, 0.7500, 'H3_FLAGSHIP', 1),
    (0, 'R2V_MULTI_CAST', 'MULTI_SUBJECT_R2V', 'INDEXED_SUBJECT_R2V', '多主体同框 R2V',
     2.00, 5.00, 8.500, 3, 1, 0, 0, 0.7500, 'H3_STANDARD', 1),
    (0, 'H3_STANDARD', 'FIRST_FRAME_I2V', 'STRUCTURED_8SLOT_H3', 'H3 标准 I2V',
     2.00, 5.00, 6.000, 3, 1, 0, 0, 0.7500, 'H3_LITE', 1),
    (0, 'H3_LITE', 'FIRST_FRAME_I2V', 'STRUCTURED_8SLOT_H3', 'H3 轻量过渡',
     1.50, 4.00, 1.500, 3, 1, 0, 0, 0.7500, 'PARALLAX_25D_FFMPEG', 1),
    (0, 'PARALLAX_25D_FFMPEG', 'STATIC_25D_MOTION', 'KEN_BURNS_25D_SPEC', '2.5D 静帧微动（零GPU）',
     1.00, 8.00, 0.400, 3, 1, 0, 0, 0.7500, NULL, 1);

CREATE TABLE afv_shot_tier_routing_plan (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_id bigint NULL COMMENT '所属分镜分集编号',
    shot_id bigint NOT NULL COMMENT '所属分镜镜头编号',
    shot_tier varchar(24) NOT NULL COMMENT '算力等级：S_HERO / A_CORE / B_TRANSITION',
    shot_archetype varchar(48) NOT NULL COMMENT '镜头原型：OPENING_HOOK / CLIMAX_ACTION / DIALOGUE_ACTING / OTS_REVERSE / AMBIENT_ESTABLISHING / PROP_CUTAWAY',
    selected_model_code varchar(64) NOT NULL COMMENT '当前选定模型编码',
    selected_generation_mode varchar(48) NOT NULL COMMENT '当前选定生成模式',
    dialect_family varchar(48) NOT NULL COMMENT '当前提示词方言族',
    tournament_branch_count int NOT NULL DEFAULT 1 COMMENT '赛马分支数（S级默认3，A/B级为1）',
    budget_pool_target varchar(32) NOT NULL COMMENT '目标扣费预算池：EXPLORATION_POOL / PRODUCTION_POOL',
    estimated_compute_units decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '估算单镜算力单元',
    compiled_dialect_prompt longtext NULL COMMENT '按当前模型方言确定性编译的提示词正文',
    reference_bindings_json text NULL COMMENT '结构化参考图与首尾帧绑定清单 JSON',
    fallback_chain_json text NULL COMMENT '确定性故障降级模型链 JSON',
    attempt_index int NOT NULL DEFAULT 0 COMMENT '当前尝试/降级索引',
    last_failure_code varchar(48) NULL COMMENT '最近一次失败编码',
    rendered_media_id varchar(64) NULL COMMENT '已渲染或2.5D合成的同项目托管媒体编号',
    status varchar(32) NOT NULL DEFAULT 'ROUTED' COMMENT '路由状态：ROUTED / ROUTED_FALLBACK / FIRST_PASS_APPROVED / RENDERED_25D / EXHAUSTED_ESCALATED',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_shot_tier_plan (project_id, shot_id),
    KEY idx_shot_tier_plan_ep (project_id, episode_id, shot_tier)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='分镜 S/A/B 算力分级与异构多模型路由计划';

CREATE TABLE afv_autonomy_governance_policy (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    profile_mode varchar(32) NOT NULL DEFAULT 'BALANCED_SHOWRUNNER' COMMENT '自治模式：CONSERVATIVE / BALANCED_SHOWRUNNER / OVERNIGHT_AUTOPILOT / CUSTOM',
    b_tier_auto_approve_min_vlm int NOT NULL DEFAULT 82 COMMENT 'B级镜头自动放行校准VLM下限',
    a_tier_auto_approve_min_vlm int NOT NULL DEFAULT 88 COMMENT 'A级镜头自动放行校准VLM下限',
    s_tier_require_human tinyint NOT NULL DEFAULT 1 COMMENT 'S级旗舰镜头是否强制人工拍板：1是 0否',
    mandatory_human_gates_json text NOT NULL COMMENT '强制人工审批里程碑列表 JSON',
    max_critic_rule_divergence int NOT NULL DEFAULT 18 COMMENT 'VLM评分与确定性门禁最大允许分差',
    max_budget_overrun_pct int NOT NULL DEFAULT 15 COMMENT '最大允许预算超支百分比',
    enabled tinyint NOT NULL DEFAULT 1 COMMENT '是否开启分级自动驾驶：1开启 0关闭',
    policy_version int NOT NULL DEFAULT 1 COMMENT '策略版本号',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_autonomy_policy_project (project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='项目级分级自动驾驶治理策略';

CREATE TABLE afv_autonomy_decision_audit (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_id bigint NULL COMMENT '所属分镜分集编号',
    target_kind varchar(32) NOT NULL COMMENT '目标对象类型',
    target_id bigint NOT NULL COMMENT '目标对象编号',
    shot_tier varchar(24) NOT NULL COMMENT '目标算力等级',
    raw_vlm_score int NULL COMMENT '原始 VLM 预审得分',
    calibrated_vlm_score int NULL COMMENT '经审美校准纠偏后得分',
    deterministic_gate_passed tinyint NOT NULL DEFAULT 0 COMMENT '确定性门禁是否通过',
    continuity_warnings_count int NOT NULL DEFAULT 0 COMMENT '连续性警告数量',
    policy_version int NOT NULL DEFAULT 1 COMMENT '裁决时策略版本号',
    verdict varchar(48) NOT NULL COMMENT '裁决结论：AUTO_APPROVED / HELD_MANDATORY_MILESTONE / HELD_S_TIER_PICK / ESCALATED_SCORE_BELOW_THRESHOLD / ESCALATED_TASTE_CONFLICT',
    reason_detail varchar(1000) NULL COMMENT '裁决原因明细',
    decision_inbox_id bigint NULL COMMENT '挂起升级时关联的决策台事项编号',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '裁决时间',
    PRIMARY KEY (id),
    KEY idx_autonomy_audit_project (project_id, created_at),
    KEY idx_autonomy_audit_target (project_id, target_kind, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='分级自动驾驶裁决审计账本';

CREATE TABLE afv_taste_calibration_anchor (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    target_kind varchar(32) NOT NULL COMMENT '来源目标类型',
    target_id bigint NOT NULL COMMENT '来源目标编号',
    media_id varchar(64) NULL COMMENT '参考托管媒体编号',
    vlm_score_at_override int NULL COMMENT '人工推翻时的原始 VLM 分数',
    vlm_verdict_at_override varchar(32) NULL COMMENT '人工推翻时的原始 VLM 结论',
    human_override_type varchar(32) NOT NULL COMMENT '纠偏类型：REJECT_FALSE_PASS / APPROVE_FALSE_FAIL',
    taste_dimension varchar(48) NOT NULL COMMENT '审美维度：CHARACTER_FACE_TEXTURE / LIGHTING_MOOD / CAMERA_PACING / MOTION_STYLE / COLOR_GRADING',
    taste_tag varchar(64) NOT NULL COMMENT '审美特征标签，如 PLASTIC_OVER_SMOOTH_FACE',
    director_note varchar(1000) NULL COMMENT '总导演纠偏批注',
    score_penalty_or_boost int NOT NULL DEFAULT 0 COMMENT '校准偏移分（-30..+30）',
    active tinyint NOT NULL DEFAULT 1 COMMENT '是否生效：1生效 0停用',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_taste_anchor_project (project_id, active, taste_dimension)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='VLM 审美校准正负视觉样本锚点';

CREATE TABLE afv_screening_room_note (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_id bigint NULL COMMENT '所属分镜分集编号',
    screening_media_id varchar(64) NULL COMMENT '审片播放的托管媒体编号',
    episode_timecode_ms bigint NOT NULL DEFAULT 0 COMMENT '整集时间轴毫秒时间码',
    resolved_shot_id bigint NULL COMMENT '反查命中的镜头编号',
    shot_relative_ms bigint NULL COMMENT '镜头内相对偏移毫秒',
    region_box_json text NULL COMMENT '归一化局部框选坐标 JSON',
    action_type varchar(48) NOT NULL COMMENT '操作类型：BATCH_SIGN_OFF_RANGE / ROUTE_REPAIR / SWAP_TOURNAMENT_WINNER / CALIBRATE_TASTE',
    director_comment varchar(2000) NOT NULL COMMENT '总导演审片批注',
    repair_prescription_id bigint NULL COMMENT '关联微创返修处方编号',
    taste_anchor_id bigint NULL COMMENT '关联审美校准锚点编号',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '批注时间',
    PRIMARY KEY (id),
    KEY idx_screening_note_episode (project_id, episode_id, episode_timecode_ms),
    KEY idx_screening_note_shot (project_id, resolved_shot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='总导演沉浸看片室时间轴批注与分派记录';

CREATE TABLE afv_season_batch_run (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    batch_code varchar(96) NOT NULL COMMENT '批次唯一编码',
    title varchar(255) NOT NULL COMMENT '批次名称',
    episode_numbers_json text NOT NULL COMMENT '纳入批次的分集序号列表 JSON',
    max_parallel_episodes int NOT NULL DEFAULT 3 COMMENT '最大并行推进集数',
    budget_cap_units int NULL COMMENT '批次预算硬上限（算力单元）',
    consumed_units int NOT NULL DEFAULT 0 COMMENT '批次已消耗算力单元',
    autonomy_profile_mode varchar(32) NOT NULL DEFAULT 'BALANCED_SHOWRUNNER' COMMENT '批次自动驾驶模式',
    status varchar(32) NOT NULL DEFAULT 'PLANNED' COMMENT '状态：PLANNED / RUNNING / CIRCUIT_BROKEN / PAUSED_HUMAN_GATE / COMPLETED / CANCELLED',
    active_circuit_breaks int NOT NULL DEFAULT 0 COMMENT '当前活跃跨集熔断数',
    version int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_season_batch_code (project_id, batch_code),
    KEY idx_season_batch_status (project_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='整季多集并行制片批次总控表';

CREATE TABLE afv_season_episode_dag_node (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    batch_id bigint NOT NULL COMMENT '所属批次编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_number int NOT NULL COMMENT '分集序号（0代表全季根节）',
    episode_id bigint NULL COMMENT '关联分镜分集编号',
    stage_code varchar(48) NOT NULL COMMENT '工序编码：SEASON_BIBLE_LOCK / EP_SCRIPT_STORYBOARD / EP_ANIMATIC_GATE / EP_VIDEO_GENERATION / EP_TIMELINE_SCREENING',
    depends_on_node_ids_json text NULL COMMENT '前置依赖节点编号列表 JSON',
    shared_asset_ids_json text NULL COMMENT '依赖的共享角色或场景资产编号列表 JSON',
    claimed_by_worker varchar(128) NULL COMMENT '当前领活执行 Worker 标识',
    linked_run_id bigint NULL COMMENT '关联 Production Run 编号',
    status varchar(32) NOT NULL DEFAULT 'PENDING' COMMENT '节点状态：PENDING / READY / RUNNING / FROZEN_CIRCUIT_BREAK / WAITING_HUMAN / SUCCEEDED / FAILED',
    estimated_units int NOT NULL DEFAULT 0 COMMENT '预估消耗算力单元',
    actual_units int NOT NULL DEFAULT 0 COMMENT '实际消耗算力单元',
    freeze_reason varchar(500) NULL COMMENT '熔断冻结原因说明',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_season_dag_node (batch_id, episode_number, stage_code),
    KEY idx_season_dag_batch_status (batch_id, status, episode_number),
    KEY idx_season_dag_project (project_id, batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='整季多集工序并行 DAG 节点表';

CREATE TABLE afv_cross_episode_circuit_event (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    batch_id bigint NOT NULL COMMENT '所属批次编号',
    source_episode_number int NOT NULL COMMENT '触发熔断的源集数',
    dirty_target_kind varchar(32) NOT NULL COMMENT '标脏上游对象类型',
    dirty_target_id bigint NOT NULL COMMENT '标脏上游对象编号',
    affected_episode_numbers_json text NOT NULL COMMENT '受波及冻结集数列表 JSON',
    frozen_node_ids_json text NOT NULL COMMENT '实际冻结的节点编号列表 JSON',
    prevented_waste_units int NOT NULL DEFAULT 0 COMMENT '成功避免的在途浪费算力单元',
    status varchar(24) NOT NULL DEFAULT 'TRIPPED' COMMENT '状态：TRIPPED / RECOVERED',
    reason varchar(1000) NULL COMMENT '熔断原因说明',
    tripped_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '熔断触发时间',
    recovered_at datetime NULL COMMENT '解冻恢复时间',
    PRIMARY KEY (id),
    KEY idx_circuit_event_batch (project_id, batch_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='跨集血缘实时熔断与解冻台账';

CREATE TABLE afv_season_dry_run_report (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_numbers_json text NOT NULL COMMENT '试算分集序号列表 JSON',
    total_episodes int NOT NULL DEFAULT 0 COMMENT '总试算集数',
    total_shots int NOT NULL DEFAULT 0 COMMENT '估算或实际总镜头数',
    s_tier_shots int NOT NULL DEFAULT 0 COMMENT 'S级旗舰镜头数',
    a_tier_shots int NOT NULL DEFAULT 0 COMMENT 'A级主干镜头数',
    b_tier_shots int NOT NULL DEFAULT 0 COMMENT 'B级过渡镜头数',
    estimated_units_min int NOT NULL DEFAULT 0 COMMENT '预估最低算力消耗',
    estimated_units_expected int NOT NULL DEFAULT 0 COMMENT '预估期望算力消耗',
    estimated_units_max int NOT NULL DEFAULT 0 COMMENT '预估最高算力消耗',
    available_budget_units int NOT NULL DEFAULT 0 COMMENT '项目当前可用算力预算',
    budget_sufficient tinyint NOT NULL DEFAULT 1 COMMENT '预算是否充足：1充足 0不足',
    human_stop_points_json longtext NULL COMMENT '人类必审停靠点列表 JSON',
    readiness_warnings_json longtext NULL COMMENT '准备度风险与缺口告警列表 JSON',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '试算时间',
    PRIMARY KEY (id),
    KEY idx_season_dry_run_project (project_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='整季多集开工前零算力试算沙盒报告';
