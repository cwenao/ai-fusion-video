ALTER TABLE afv_storyboard_item
    ADD COLUMN provenance_type VARCHAR(24) NULL COMMENT '片段来源类型';

CREATE TABLE afv_compliance_rule_pack (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NULL COMMENT '项目，空为平台级',
    pack_code VARCHAR(64) NOT NULL COMMENT '规则包',
    domain_code VARCHAR(64) NOT NULL COMMENT '适用领域',
    role_code VARCHAR(48) NOT NULL COMMENT '签署角色',
    rule_git_commit_sha CHAR(40) NOT NULL COMMENT '规则提交版本',
    effective_date DATE NOT NULL COMMENT '生效日期',
    license_category VARCHAR(96) NOT NULL COMMENT '许可类别',
    commercial_ad BOOLEAN NOT NULL COMMENT '商业广告',
    page_context_json JSON NOT NULL COMMENT '页面语境和声明',
    approval_material_digest CHAR(64) NOT NULL COMMENT '审查材料摘要',
    rules_json JSON NOT NULL COMMENT '逐句规则',
    policy_tags_json JSON NOT NULL COMMENT '适用策略',
    version INT NOT NULL COMMENT '包版本',
    status VARCHAR(24) NOT NULL COMMENT '发布状态',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '记录时间',
    KEY idx_active (project_id, status, pack_code, domain_code)
) ENGINE=InnoDB COMMENT='合规规则包版本';

CREATE TABLE afv_compliance_audit_log (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目',
    pack_code VARCHAR(64) NOT NULL COMMENT '规则包',
    rule_git_commit_sha CHAR(40) NOT NULL COMMENT '规则提交版本',
    pack_version INT NOT NULL COMMENT '包版本',
    checkpoint VARCHAR(48) NOT NULL COMMENT '检查点',
    target_kind VARCHAR(48) NOT NULL COMMENT '对象类型',
    target_id BIGINT NOT NULL COMMENT '对象编号',
    line_idx INT NOT NULL COMMENT '句序',
    verbatim_text LONGTEXT NOT NULL COMMENT '原文',
    matched_rule_code VARCHAR(96) NULL COMMENT '命中规则',
    matched_term TEXT NULL COMMENT '命中内容',
    blocked BOOLEAN NOT NULL COMMENT '拦截结果',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '记录时间',
    KEY idx_target (project_id, target_kind, target_id, checkpoint)
) ENGINE=InnoDB COMMENT='逐句合规核验流水';

CREATE TABLE afv_project_compliance_role (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目',
    user_id BIGINT NOT NULL COMMENT '签署人',
    role_code VARCHAR(48) NOT NULL COMMENT '角色编码',
    domain_code VARCHAR(64) NOT NULL COMMENT '适用领域',
    UNIQUE KEY uk_assignment (project_id, user_id, role_code, domain_code)
) ENGINE=InnoDB COMMENT='项目领域签署授权';

CREATE TABLE afv_commercial_profile (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目',
    production_profile VARCHAR(32) NOT NULL COMMENT '制作类型',
    pack_code VARCHAR(64) NOT NULL COMMENT '绑定规则包',
    domain_code VARCHAR(64) NOT NULL COMMENT '适用领域',
    platform_pack BOOLEAN NOT NULL COMMENT '使用平台规则包',
    badge_enabled BOOLEAN NOT NULL COMMENT '片段角标',
    UNIQUE KEY uk_project (project_id)
) ENGINE=InnoDB COMMENT='制作配置与准入规则';

CREATE TABLE afv_compliance_decision (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    delivery_snapshot_id BIGINT NOT NULL COMMENT '交付快照',
    snapshot_digest CHAR(64) NOT NULL COMMENT '送审摘要',
    compliance_rule_pack_sha CHAR(40) NOT NULL COMMENT '规则提交版本',
    artifact_digest CHAR(64) NOT NULL COMMENT '送审素材集合摘要',
    actor_id BIGINT NOT NULL COMMENT '签署人',
    role_code VARCHAR(48) NOT NULL COMMENT '角色编码',
    domain_code VARCHAR(64) NOT NULL COMMENT '领域',
    decision VARCHAR(12) NOT NULL COMMENT '裁决',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '签署时间',
    UNIQUE KEY uk_decision (delivery_snapshot_id, role_code, actor_id, decision)
) ENGINE=InnoDB COMMENT='合规签署与否决流水';

CREATE TABLE afv_compliance_output (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    delivery_snapshot_id BIGINT NOT NULL COMMENT '交付快照',
    snapshot_digest CHAR(64) NOT NULL COMMENT '送审摘要',
    content_hash CHAR(64) NOT NULL COMMENT '导出文件摘要',
    metadata_json JSON NULL COMMENT '回读元数据',
    UNIQUE KEY uk_output (delivery_snapshot_id, content_hash)
) ENGINE=InnoDB COMMENT='交付文件回读凭据';
