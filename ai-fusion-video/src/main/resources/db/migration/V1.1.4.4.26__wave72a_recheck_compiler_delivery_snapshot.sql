CREATE TABLE afv_multimodal_recheck_history (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录编号',
    project_id BIGINT NOT NULL COMMENT '项目',
    target_kind VARCHAR(32) NOT NULL COMMENT '目标类型',
    target_id BIGINT NOT NULL COMMENT '目标',
    media_digest CHAR(64) NOT NULL COMMENT '媒体内容摘要',
    line_idx INT NOT NULL COMMENT '台词序号，无台词为负一',
    check_item VARCHAR(64) NOT NULL COMMENT '检查项',
    eval_version VARCHAR(96) NOT NULL COMMENT '评测版本',
    funnel_stage VARCHAR(32) NOT NULL COMMENT '漏斗阶段',
    modality VARCHAR(32) NOT NULL COMMENT '模态',
    applicability VARCHAR(24) NOT NULL COMMENT '适用范围',
    evidence_grade VARCHAR(32) NOT NULL COMMENT '证据等级',
    verdict VARCHAR(24) NOT NULL COMMENT '裁定',
    missing_checks_json JSON NOT NULL COMMENT '缺项',
    evidence_payload_json JSON NOT NULL COMMENT '实测证据与原因',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
    KEY idx_recheck (project_id, media_digest, line_idx, check_item, eval_version),
    KEY idx_target (project_id, target_kind, target_id, id)
) ENGINE=InnoDB COMMENT='逐项多模态复检历史';

CREATE TABLE afv_shot_execution_compile (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录编号',
    project_id BIGINT NOT NULL COMMENT '项目',
    shot_id BIGINT NOT NULL COMMENT '镜头',
    purpose VARCHAR(32) NOT NULL COMMENT '用途',
    compiled_digest CHAR(64) NOT NULL COMMENT '编译摘要',
    ref_pack_digest CHAR(64) NOT NULL COMMENT '参考包摘要',
    voice_binding_digest CHAR(64) NOT NULL COMMENT '声线摘要',
    taboo_constraint_digest CHAR(64) NOT NULL COMMENT '禁忌摘要',
    effective_constraints_json JSON NOT NULL COMMENT '实发约束',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
    KEY idx_compile (project_id, shot_id, id)
) ENGINE=InnoDB COMMENT='镜头执行编译记录';

CREATE TABLE afv_physical_taboo (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录编号',
    project_id BIGINT NOT NULL COMMENT '项目',
    shot_id BIGINT NULL COMMENT '镜头，空为全项目',
    code VARCHAR(64) NOT NULL COMMENT '约束编码',
    label VARCHAR(256) NOT NULL COMMENT '必须避免的画面',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
    KEY idx_taboo (project_id, shot_id)
) ENGINE=InnoDB COMMENT='项目与镜头强制物理禁忌';

CREATE TABLE afv_delivery_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录编号',
    project_id BIGINT NOT NULL COMMENT '项目',
    episode_id BIGINT NOT NULL COMMENT '分集',
    production_run_id BIGINT NULL COMMENT '制作批次，独立剪辑为空',
    run_epoch BIGINT NULL COMMENT '批次代次',
    snapshot_version INT NOT NULL COMMENT '快照版本',
    snapshot_digest CHAR(64) NOT NULL COMMENT '规范化内容摘要',
    production_profile VARCHAR(32) NOT NULL DEFAULT 'SERIES_EPISODE' COMMENT '制作类型',
    shot_targets_json JSON NOT NULL COMMENT '镜头目标及来源',
    input_media_digests_json JSON NOT NULL COMMENT '输入媒资摘要',
    dialogue_verbatim_json JSON NOT NULL COMMENT '台词原文',
    ref_pack_digests_json JSON NOT NULL COMMENT '参考包及锚点摘要',
    voice_bindings_json JSON NOT NULL COMMENT '声线绑定',
    compliance_rule_pack_sha VARCHAR(64) NULL COMMENT '合规规则版本',
    publish_page_context_json JSON NULL COMMENT '发布页面语境',
    required_checks_json JSON NOT NULL COMMENT '必检项目',
    required_signoffs_json JSON NOT NULL COMMENT '必签角色',
    manifest_digest CHAR(64) NULL COMMENT '剪辑清单摘要',
    status VARCHAR(24) NOT NULL COMMENT '快照状态',
    invalidation_reason VARCHAR(128) NULL COMMENT '失效原因',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
    UNIQUE KEY uk_delivery (project_id, episode_id, snapshot_version)
) ENGINE=InnoDB COMMENT='不可变交付快照';

CREATE TABLE afv_delivery_signoff (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录编号',
    delivery_snapshot_id BIGINT NOT NULL COMMENT '快照',
    snapshot_digest CHAR(64) NOT NULL COMMENT '已审摘要',
    role_code VARCHAR(48) NOT NULL COMMENT '签署角色',
    actor_id BIGINT NOT NULL COMMENT '签署人',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
    UNIQUE KEY uk_sign (delivery_snapshot_id, role_code)
) ENGINE=InnoDB COMMENT='交付快照签署';

ALTER TABLE afv_vlm_critic_report
    ADD COLUMN eval_version VARCHAR(96) NULL COMMENT '评测版本',
    ADD COLUMN asset_family_key CHAR(64) NULL COMMENT '素材族';

ALTER TABLE afv_blind_label_sample
    ADD COLUMN eval_version VARCHAR(96) NULL COMMENT '评测版本',
    ADD COLUMN asset_family_key CHAR(64) NULL COMMENT '素材族',
    ADD COLUMN holdout TINYINT NULL COMMENT '独立留出集';

ALTER TABLE afv_blind_label_calibration
    ADD COLUMN eval_version VARCHAR(96) NULL COMMENT '评测版本',
    ADD COLUMN held_samples INT NULL COMMENT '留出数',
    ADD COLUMN held_positives INT NULL COMMENT '留出正例',
    ADD COLUMN held_fp INT NULL COMMENT '留出误放数',
    ADD COLUMN held_fn INT NULL COMMENT '留出误拒数';

ALTER TABLE afv_orphan_artifact
    ADD COLUMN delivery_snapshot_id BIGINT NULL COMMENT '失效交付快照';

ALTER TABLE afv_prod_entry
    ADD COLUMN delivery_snapshot_id BIGINT NULL COMMENT '时间线送审快照',
    ADD COLUMN snapshot_digest CHAR(64) NULL COMMENT '时间线送审摘要';
