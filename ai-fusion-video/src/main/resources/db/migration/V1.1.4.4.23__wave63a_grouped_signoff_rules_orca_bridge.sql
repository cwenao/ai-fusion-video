ALTER TABLE afv_override_authorization
    ADD COLUMN approver_principal BIGINT NULL COMMENT '站内审批人编号',
    ADD COLUMN allowed_action VARCHAR(48) NULL COMMENT '准许动作',
    ADD COLUMN target_version INT NULL COMMENT '目标修订号',
    ADD COLUMN lock_version INT NULL COMMENT '锁定时治理版本';

CREATE TABLE afv_director_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    subject_id BIGINT NOT NULL COMMENT '对象编号',
    operation VARCHAR(64) NOT NULL COMMENT '操作',
    actor_id BIGINT NOT NULL COMMENT '操作人',
    version INT NOT NULL COMMENT '修订号',
    created_at DATETIME(6) NOT NULL COMMENT '操作时间',
    KEY ix_audit (project_id, subject_id)
) ENGINE=InnoDB COMMENT='导演操作审计';

CREATE TABLE afv_critique_rule (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    source_kind VARCHAR(24) NOT NULL COMMENT '来源类型',
    source_id BIGINT NOT NULL COMMENT '来源编号',
    constraint_text TEXT NOT NULL COMMENT '规则内容',
    positive_examples_json JSON NOT NULL COMMENT '正例',
    negative_examples_json JSON NOT NULL COMMENT '反例',
    character_ids_json JSON NOT NULL COMMENT '角色范围',
    scene_ids_json JSON NOT NULL COMMENT '场景范围',
    effective_from_episode INT NOT NULL COMMENT '起始集数',
    effective_to_episode INT NOT NULL COMMENT '结束集数',
    status VARCHAR(24) NOT NULL COMMENT '规则状态',
    version INT NOT NULL COMMENT '规则版本',
    created_at DATETIME(6) NOT NULL COMMENT '创建时间',
    KEY ix_status (project_id, status)
) ENGINE=InnoDB COMMENT='批注规则';

CREATE TABLE afv_critique_replay (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    rule_id BIGINT NOT NULL COMMENT '规则编号',
    impacts_json JSON NOT NULL COMMENT '签收镜头命中清单',
    replay_digest VARCHAR(128) NOT NULL COMMENT '回放摘要',
    created_at DATETIME(6) NOT NULL COMMENT '回放时间',
    UNIQUE KEY uk_replay (project_id, rule_id)
) ENGINE=InnoDB COMMENT='批注历史回放';

CREATE TABLE afv_director_policy (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    max_direct_bulk_reshoot_shots INT NOT NULL COMMENT '直接重拍上限',
    updated_at DATETIME(6) NOT NULL COMMENT '更新时间',
    UNIQUE KEY uk_policy (project_id)
) ENGINE=InnoDB COMMENT='项目重拍授权';

CREATE TABLE afv_representative_trial (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    request_id VARCHAR(96) NOT NULL COMMENT '幂等编号',
    request_digest VARCHAR(128) NOT NULL COMMENT '请求摘要',
    run_id BIGINT NOT NULL COMMENT '运行编号',
    run_epoch BIGINT NOT NULL COMMENT '运行代次',
    session_id BIGINT NOT NULL COMMENT '赛马编号',
    shot_id BIGINT NOT NULL COMMENT '代表镜编号',
    target_version INT NOT NULL COMMENT '代表镜修订号',
    dependency_digest VARCHAR(128) NOT NULL COMMENT '代表镜依赖',
    decision_id BIGINT NULL COMMENT '选优裁决编号',
    scope_digest VARCHAR(128) NOT NULL COMMENT '影响范围摘要',
    source_kind VARCHAR(32) NOT NULL COMMENT '变动类型',
    source_id BIGINT NOT NULL COMMENT '变动编号',
    status VARCHAR(32) NOT NULL COMMENT '试制状态',
    approved_by BIGINT NULL COMMENT '确认人',
    created_at DATETIME(6) NOT NULL COMMENT '创建时间',
    UNIQUE KEY uk_request (project_id, request_id),
    UNIQUE KEY uk_session (session_id)
) ENGINE=InnoDB COMMENT='代表镜试制';

CREATE TABLE afv_orca_channel (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    target_url VARCHAR(1024) NOT NULL COMMENT '通知地址',
    secret_key VARCHAR(512) NOT NULL COMMENT '签名密钥密文',
    enabled BOOLEAN NOT NULL COMMENT '是否启用',
    updated_at DATETIME(6) NOT NULL COMMENT '更新时间',
    UNIQUE KEY uk_channel (project_id)
) ENGINE=InnoDB COMMENT='外部审批通道';

CREATE TABLE afv_external_approver_binding (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    external_id VARBINARY(128) NOT NULL COMMENT '外部主体',
    user_id BIGINT NOT NULL COMMENT '站内账号',
    enabled BOOLEAN NOT NULL COMMENT '是否启用',
    updated_at DATETIME(6) NOT NULL COMMENT '更新时间',
    UNIQUE KEY uk_binding (project_id, external_id)
) ENGINE=InnoDB COMMENT='外部审批人映射';

CREATE TABLE afv_external_delivery (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    decision_id BIGINT NOT NULL COMMENT '决策编号',
    decision_version INT NOT NULL COMMENT '决策版本',
    channel_key VARCHAR(32) NOT NULL COMMENT '通道',
    status VARCHAR(24) NOT NULL COMMENT '投递状态',
    created_at DATETIME(6) NOT NULL COMMENT '投递时间',
    UNIQUE KEY uk_delivery (project_id, decision_id, decision_version, channel_key)
) ENGINE=InnoDB COMMENT='外部裁决通知';

CREATE TABLE afv_external_callback (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    callback_id VARBINARY(128) NOT NULL COMMENT '回签编号',
    decision_id BIGINT NOT NULL COMMENT '决策编号',
    body_digest VARCHAR(128) NOT NULL COMMENT '回签摘要',
    user_id BIGINT NOT NULL COMMENT '站内账号',
    created_at DATETIME(6) NOT NULL COMMENT '回签时间',
    UNIQUE KEY uk_callback (project_id, callback_id)
) ENGINE=InnoDB COMMENT='外部回签凭据摘要';

CREATE TABLE afv_reshoot_freeze (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '冻结范围编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    source_kind VARCHAR(32) NOT NULL COMMENT '变更来源类型',
    source_id BIGINT NOT NULL COMMENT '变更来源编号',
    shot_ids_json JSON NOT NULL COMMENT '受影响镜头编号集合',
    UNIQUE KEY uk_reshoot_source (project_id, source_kind, source_id)
) ENGINE=InnoDB COMMENT='跨请求的重拍授权范围';
