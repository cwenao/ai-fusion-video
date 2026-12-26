ALTER TABLE afv_audio_generation_task
    ADD project_id BIGINT NULL COMMENT '付费项目',
    ADD production_run_id BIGINT NULL COMMENT '生产批次',
    ADD run_epoch BIGINT NULL COMMENT '派发代次';

ALTER TABLE afv_compute_ledger
    ADD unallocated_units INT NULL COMMENT '未划拨的根运行预占';

ALTER TABLE afv_project_budget
    ADD audio_quote_upper_bound INT NULL COMMENT '每次音频派发报价上限';

ALTER TABLE afv_production_run
    ADD run_epoch BIGINT NULL COMMENT '执行代次',
    ADD budget_pool_id BIGINT NULL COMMENT '共享项目预算池',
    ADD snapshot_id BIGINT NULL COMMENT '当前不可变快照',
    ADD hold_decision_id BIGINT NULL COMMENT '暂停裁决单',
    ADD schedule_json JSON NULL COMMENT '整集工期分布';

ALTER TABLE afv_season_batch_run
    ADD production_run_id BIGINT NULL COMMENT '绑定生产批次';

ALTER TABLE afv_season_episode_dag_node
    ADD claimed_principal_key VARCHAR(255) NULL COMMENT '认证主体',
    ADD claim_attempt BIGINT NULL COMMENT '认领次数',
    ADD claimed_lease_token VARCHAR(64) NULL COMMENT '本次认领凭据',
    ADD claimed_run_epoch BIGINT NULL COMMENT '认领代次',
    ADD claim_expires_at DATETIME(6) NULL COMMENT '租约到期时间';

CREATE TABLE afv_run_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '快照',
    project_id BIGINT NOT NULL COMMENT '项目',
    run_id BIGINT NOT NULL COMMENT '批次',
    run_epoch BIGINT NOT NULL COMMENT '代次',
    run_version INT NOT NULL COMMENT '批次版本',
    parent_snapshot_id BIGINT NULL COMMENT '父快照',
    parent_version INT NULL COMMENT '父版本',
    seed BIGINT NOT NULL COMMENT '随机种子',
    prompt_digest CHAR(64) NOT NULL COMMENT '提示词摘要',
    ref_pack_digest CHAR(64) NOT NULL COMMENT '参考包摘要',
    routing_plan_version BIGINT NOT NULL COMMENT '路由版本',
    routing_digest CHAR(64) NOT NULL COMMENT '路由摘要',
    decision_digest CHAR(64) NOT NULL COMMENT '裁决摘要',
    stage_code VARCHAR(80) NOT NULL COMMENT '当前阶段',
    status VARCHAR(40) NOT NULL COMMENT '批次状态',
    stages_json JSON NOT NULL COMMENT '工序状态',
    inputs_json JSON NOT NULL COMMENT '冻结输入',
    created_at DATETIME(6) NOT NULL COMMENT '创建时间',
    UNIQUE KEY uk_snapshot (run_id, run_version)
) ENGINE=InnoDB COMMENT='不可变生产批次快照';

CREATE TABLE afv_charge_reservation (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '流水',
    project_id BIGINT NOT NULL COMMENT '项目',
    budget_pool_id BIGINT NOT NULL COMMENT '预算池',
    run_id BIGINT NULL COMMENT '生产批次',
    run_epoch BIGINT NULL COMMENT '代次',
    submission_key VARCHAR(160) NOT NULL COMMENT '提交键',
    target_key VARCHAR(191) NOT NULL COMMENT '目标',
    modality VARCHAR(32) NOT NULL COMMENT '媒体类型',
    quote_upper_bound INT NOT NULL COMMENT '预占上限',
    actual_units INT NULL COMMENT '实扣',
    status VARCHAR(40) NOT NULL COMMENT '状态',
    external_billing_id VARCHAR(191) NULL COMMENT '外部账单流水',
    evidence VARCHAR(512) NULL COMMENT '核账凭据',
    terminal_state VARCHAR(40) NULL COMMENT '远端终态',
    audit_note VARCHAR(512) NULL COMMENT '审计备注',
    reviewed_by BIGINT NULL COMMENT '核账人',
    created_at DATETIME(6) NOT NULL COMMENT '预占时间',
    updated_at DATETIME(6) NOT NULL COMMENT '更新时间',
    UNIQUE KEY uk_submission (submission_key),
    UNIQUE KEY uk_bill (external_billing_id),
    KEY ix_target (budget_pool_id, target_key, status),
    KEY ix_run (run_id, run_epoch, status)
) ENGINE=InnoDB COMMENT='跨媒体预占与核销';

CREATE TABLE afv_orphan_artifact (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录',
    run_id BIGINT NOT NULL COMMENT '原始批次',
    run_epoch BIGINT NOT NULL COMMENT '旧代次',
    submission_key VARCHAR(160) NOT NULL COMMENT '原作业',
    reservation_id BIGINT NOT NULL COMMENT '真实账目',
    media_json JSON NOT NULL COMMENT '媒体引用',
    created_at DATETIME(6) NOT NULL COMMENT '隔离时间',
    UNIQUE KEY uk_orphan (submission_key)
) ENGINE=InnoDB COMMENT='迟到产物隔离记录';

CREATE TABLE afv_dispatch_plan (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '计划',
    job_id VARCHAR(160) NOT NULL COMMENT '稳定作业号',
    kind VARCHAR(32) NOT NULL COMMENT '任务类型',
    project_id BIGINT NOT NULL COMMENT '项目',
    actor_id BIGINT NOT NULL COMMENT '发起人',
    team_id BIGINT NULL COMMENT '团队',
    payload_json JSON NOT NULL COMMENT '冻结请求',
    business_digest CHAR(64) NULL COMMENT '加密前的规范化业务摘要',
    attempt_count INT NOT NULL DEFAULT 0 COMMENT '已执行尝试数',
    max_attempts INT NOT NULL DEFAULT 3 COMMENT '尝试上限',
    production_run_id BIGINT NULL COMMENT '关联生产批次',
    run_epoch BIGINT NULL COMMENT '受理时生产代次',
    status VARCHAR(32) NOT NULL COMMENT '计划状态',
    next_retry_at DATETIME(6) NOT NULL COMMENT '下次执行时间',
    claim_token VARCHAR(64) NULL COMMENT '领取令牌',
    result_id VARCHAR(160) NULL COMMENT '执行结果',
    UNIQUE KEY uk_plan (job_id),
    KEY ix_due (kind,status,next_retry_at)
) ENGINE=InnoDB COMMENT='持久化异步受理及重试计划';
