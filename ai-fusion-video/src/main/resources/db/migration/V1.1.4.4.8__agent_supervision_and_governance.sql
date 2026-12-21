-- Agent 创作治理、确定性 Gate、监督决策台、局部签收血缘与算力护栏数据表

CREATE TABLE afv_target_governance (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    target_kind varchar(32) NOT NULL COMMENT '目标对象类型',
    target_id bigint NOT NULL COMMENT '目标对象编号',
    state varchar(32) NOT NULL DEFAULT 'DRAFT' COMMENT '治理状态',
    version int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    locked_by bigint NULL COMMENT '锁稿操作人编号',
    locked_at datetime NULL COMMENT '锁稿时间',
    lock_reason varchar(500) NULL COMMENT '锁稿或解锁原因',
    dirty_reason varchar(500) NULL COMMENT '级联标脏原因',
    dirty_source_kind varchar(32) NULL COMMENT '触发标脏的上游类型',
    dirty_source_id bigint NULL COMMENT '触发标脏的上游编号',
    revision_count int NOT NULL DEFAULT 0 COMMENT '累计修订次数',
    consecutive_reworks int NOT NULL DEFAULT 0 COMMENT '连续返修次数',
    last_defect_tags_json text NULL COMMENT '最近一次结构化缺陷标签列表',
    last_review_note text NULL COMMENT '最近一次审片批注',
    last_review_timecode varchar(64) NULL COMMENT '最近一次审片问题时间点',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_target_governance (project_id, target_kind, target_id),
    KEY idx_target_governance_state (project_id, state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='创作目标状态机与锁稿基线';

CREATE TABLE afv_target_lease (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    target_kind varchar(32) NOT NULL COMMENT '目标对象类型',
    target_id bigint NOT NULL COMMENT '目标对象编号',
    lease_token varchar(64) NOT NULL COMMENT '租约令牌',
    holder_id varchar(128) NOT NULL COMMENT '持有者标识',
    dispatch_id varchar(128) NULL COMMENT '派工批次标识',
    purpose varchar(255) NULL COMMENT '租约用途说明',
    acquired_at datetime NOT NULL COMMENT '获取租约时间',
    expires_at datetime NOT NULL COMMENT '租约到期时间',
    released_at datetime NULL COMMENT '释放时间',
    active_flag tinyint NOT NULL DEFAULT 1 COMMENT '是否有效：1有效 0已释放',
    PRIMARY KEY (id),
    UNIQUE KEY uk_target_lease_token (lease_token),
    KEY idx_target_lease_lookup (project_id, target_kind, target_id, active_flag, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='目标级写入并发租约';

CREATE TABLE afv_idempotency_ledger (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    actor_id bigint NOT NULL COMMENT '发起人编号',
    operation_code varchar(64) NOT NULL COMMENT '操作编码',
    request_id varchar(128) NOT NULL COMMENT '幂等请求标识',
    request_fingerprint char(64) NOT NULL COMMENT '请求参数摘要指纹',
    run_id varchar(128) NULL COMMENT '关联运行任务编号',
    receipt_json longtext NULL COMMENT '受理回执正文',
    status varchar(32) NOT NULL DEFAULT 'ACCEPTED' COMMENT '账本状态',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_idempotency_request (project_id, operation_code, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='幂等请求受理账本';

CREATE TABLE afv_override_authorization (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    auth_token varchar(64) NOT NULL COMMENT '覆写授权令牌',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    decision_id bigint NULL COMMENT '关联决策单编号',
    target_kind varchar(32) NOT NULL COMMENT '目标对象类型',
    target_id bigint NOT NULL COMMENT '目标对象编号',
    grant_mode varchar(32) NOT NULL COMMENT '授权模式：单次覆写或解锁',
    granted_by bigint NOT NULL COMMENT '审批授权人编号',
    reason varchar(500) NULL COMMENT '授权原因',
    remaining_uses int NOT NULL DEFAULT 1 COMMENT '剩余可用次数',
    expires_at datetime NULL COMMENT '授权过期时间',
    consumed_at datetime NULL COMMENT '最近消费时间',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_override_auth_target (auth_token, target_kind, target_id),
    KEY idx_override_auth_target (project_id, target_kind, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='锁稿受控覆写授权记录';

CREATE TABLE afv_media_precheck (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    target_kind varchar(32) NOT NULL COMMENT '目标对象类型',
    target_id bigint NOT NULL COMMENT '目标对象编号',
    media_resource_id varchar(64) NULL COMMENT '托管媒体编号',
    media_url varchar(1000) NULL COMMENT '媒体地址',
    passed tinyint NOT NULL DEFAULT 0 COMMENT '是否通过预检：1通过 0未通过',
    status varchar(32) NOT NULL COMMENT '预检状态',
    duration_ms bigint NULL COMMENT '媒体时长毫秒',
    width int NULL COMMENT '画面宽度像素',
    height int NULL COMMENT '画面高度像素',
    fps decimal(8,3) NULL COMMENT '帧率',
    has_video tinyint NOT NULL DEFAULT 0 COMMENT '是否包含有效视频轨',
    has_audio tinyint NOT NULL DEFAULT 0 COMMENT '是否包含有效音频轨',
    black_segments_json text NULL COMMENT '黑屏片段检测结果',
    silence_segments_json text NULL COMMENT '静音片段检测结果',
    keyframes_json text NULL COMMENT '关键帧抽帧摘要',
    subtitle_alignment_json text NULL COMMENT '字幕与音画对齐检测结果',
    defect_codes_json text NULL COMMENT '缺陷编码列表',
    summary_json longtext NOT NULL COMMENT '完整预检报告摘要',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_media_precheck_target (project_id, target_kind, target_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='成片入审前多模态技术预检记录';

CREATE TABLE afv_decision_inbox (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    decision_type varchar(32) NOT NULL COMMENT '决策事项大类',
    category varchar(64) NOT NULL COMMENT '业务细类',
    title varchar(255) NOT NULL COMMENT '事项标题',
    summary text NULL COMMENT '事项摘要说明',
    status varchar(32) NOT NULL DEFAULT 'PENDING' COMMENT '决策处理状态',
    target_kind varchar(32) NULL COMMENT '主关联对象类型',
    target_id bigint NULL COMMENT '主关联对象编号',
    target_ids_json text NULL COMMENT '批量关联目标编号列表',
    evidence_json longtext NULL COMMENT '结构化证据与预检摘要',
    requested_by bigint NULL COMMENT '提交人编号',
    requester_role varchar(64) NULL COMMENT '提交角色标识',
    requested_budget_units int NULL COMMENT '申请追加算力单元数',
    decision_action varchar(64) NULL COMMENT '人类裁决动作',
    decision_note text NULL COMMENT '人类裁决意见与整改指令',
    decided_by bigint NULL COMMENT '裁决人编号',
    decided_at datetime NULL COMMENT '裁决时间',
    override_token varchar(64) NULL COMMENT '签发的覆写授权令牌',
    version int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_decision_inbox_project (project_id, status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='面向人类的里程碑与例外决策台';

CREATE TABLE afv_target_lineage (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    upstream_kind varchar(32) NOT NULL COMMENT '上游对象类型',
    upstream_id bigint NOT NULL COMMENT '上游对象编号',
    downstream_kind varchar(32) NOT NULL COMMENT '下游对象类型',
    downstream_id bigint NOT NULL COMMENT '下游对象编号',
    relation_type varchar(64) NOT NULL COMMENT '依赖关系类型',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_target_lineage_edge (project_id, upstream_kind, upstream_id, downstream_kind, downstream_id, relation_type),
    KEY idx_target_lineage_upstream (project_id, upstream_kind, upstream_id),
    KEY idx_target_lineage_downstream (project_id, downstream_kind, downstream_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='全链路创作血缘依赖图';

CREATE TABLE afv_target_review_event (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    target_kind varchar(32) NOT NULL COMMENT '目标对象类型',
    target_id bigint NOT NULL COMMENT '目标对象编号',
    revision_no int NOT NULL DEFAULT 1 COMMENT '审片修订轮次',
    decision varchar(32) NOT NULL COMMENT '审片或状态变更加注结论',
    defect_tags_json text NULL COMMENT '结构化缺陷标签列表',
    timecode varchar(64) NULL COMMENT '问题时间点',
    note text NULL COMMENT '审片批注或变更说明',
    prompt_snapshot text NULL COMMENT '当时提示词快照',
    media_url varchar(1000) NULL COMMENT '当时媒体版本地址',
    precheck_id bigint NULL COMMENT '关联预检记录编号',
    actor_id bigint NULL COMMENT '操作人编号',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_review_event_target (project_id, target_kind, target_id, create_time),
    KEY idx_review_event_project (project_id, decision, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='镜头与资产局部签收及修订事件';

CREATE TABLE afv_aesthetic_memory (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    rule_type varchar(32) NOT NULL COMMENT '约束类型：标杆、避坑或指令',
    title varchar(255) NOT NULL COMMENT '约束标题',
    content text NOT NULL COMMENT '约束正文描述',
    defect_tag varchar(64) NULL COMMENT '关联缺陷标签',
    target_kind varchar(32) NULL COMMENT '标杆来源对象类型',
    target_id bigint NULL COMMENT '标杆来源对象编号',
    media_url varchar(1000) NULL COMMENT '标杆媒体地址',
    source varchar(32) NOT NULL COMMENT '沉淀来源',
    hit_count int NOT NULL DEFAULT 1 COMMENT '触发或引用次数',
    active tinyint NOT NULL DEFAULT 1 COMMENT '是否启用：1启用 0停用',
    created_by bigint NULL COMMENT '创建人编号',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_aesthetic_memory_project (project_id, active, rule_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='项目级人类审美与连续性约束记忆';

CREATE TABLE afv_project_budget (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    max_compute_units int NOT NULL DEFAULT 1000 COMMENT '算力预算硬上限',
    warning_threshold_pct int NOT NULL DEFAULT 80 COMMENT '预算预警百分比阈值',
    consumed_units int NOT NULL DEFAULT 0 COMMENT '已消耗算力单元',
    image_unit_cost int NOT NULL DEFAULT 10 COMMENT '单次资产生图估算算力单元',
    video_unit_cost int NOT NULL DEFAULT 50 COMMENT '单条分镜视频估算算力单元',
    image_runs int NOT NULL DEFAULT 0 COMMENT '累计资产生图次数',
    video_runs int NOT NULL DEFAULT 0 COMMENT '累计分镜视频生成次数',
    hard_stop_enabled tinyint NOT NULL DEFAULT 1 COMMENT '是否开启超预算硬拦截',
    version int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_project_budget (project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='项目算力预算护栏配置与统计';

CREATE TABLE afv_compute_ledger (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    run_id varchar(128) NULL COMMENT '关联运行任务编号',
    request_id varchar(128) NULL COMMENT '关联幂等请求标识',
    operation_type varchar(32) NOT NULL COMMENT '算力操作类型',
    target_count int NOT NULL DEFAULT 1 COMMENT '目标数量',
    units_delta int NOT NULL COMMENT '算力变动单元数',
    note varchar(500) NULL COMMENT '账本说明',
    actor_id bigint NULL COMMENT '操作人编号',
    create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_compute_ledger_project (project_id, create_time),
    KEY idx_compute_ledger_run (project_id, run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='项目算力消耗与提额账本';
