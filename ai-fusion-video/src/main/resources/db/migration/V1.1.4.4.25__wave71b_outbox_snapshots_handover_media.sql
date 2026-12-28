ALTER TABLE afv_season_episode_dag_node
    ADD COLUMN role_queue VARCHAR(24) NULL COMMENT '工序角色队列',
    ADD COLUMN lease_epoch BIGINT NULL COMMENT '认领租约代次',
    ADD COLUMN heartbeat_at DATETIME(6) NULL COMMENT '最后有效心跳';

CREATE TABLE afv_generation_snapshot_projection (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL COMMENT '项目编号',
    source VARCHAR(24) NOT NULL COMMENT '来源',
    submission_key VARCHAR(191) NOT NULL COMMENT '提交号',
    job_id VARCHAR(128) NOT NULL COMMENT '执行号',
    agent_run_id VARCHAR(128) NULL COMMENT '发起生成的根运行编号',
    sub_task_key VARCHAR(191) NULL COMMENT '子任务编号',
    production_run_id BIGINT NULL COMMENT '生产运行编号',
    run_epoch BIGINT NULL COMMENT '生产代次',
    modality VARCHAR(24) NOT NULL COMMENT '媒体类型',
    target_kind VARCHAR(48) NOT NULL COMMENT '目标类型',
    target_id BIGINT NULL COMMENT '目标编号',
    stage VARCHAR(48) NOT NULL COMMENT '生成阶段',
    status VARCHAR(32) NOT NULL COMMENT '执行状态',
    revision BIGINT NOT NULL COMMENT '任务修订',
    artifact_media_ids_json JSON NOT NULL COMMENT '托管产物编号',
    error_code VARCHAR(128) NULL COMMENT '错误码',
    last_event_id BIGINT NULL COMMENT '终态事件水位',
    updated_at DATETIME(6) NOT NULL COMMENT '更新时间',
    UNIQUE KEY uk_terminal (project_id, source, job_id, stage, revision),
    UNIQUE KEY uk_job (project_id, source, job_id, stage),
    KEY idx_agent (project_id, agent_run_id),
    KEY idx_snapshot (project_id, production_run_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='项目生成任务与产物投影';

CREATE TABLE afv_agent_handover (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    handover_code VARCHAR(64) NOT NULL COMMENT '交接编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    from_principal_key VARCHAR(200) NOT NULL COMMENT '发起人',
    from_role VARCHAR(32) NOT NULL COMMENT '发起角色',
    to_principal_key VARCHAR(200) NULL COMMENT '定向接收人',
    to_role VARCHAR(32) NOT NULL COMMENT '接收角色',
    task_ref VARCHAR(191) NOT NULL COMMENT '交接任务编号',
    dag_node_id BIGINT NULL COMMENT '关联排产节点',
    lease_epoch BIGINT NULL COMMENT '节点代次',
    production_run_id BIGINT NOT NULL COMMENT '生产运行编号',
    run_epoch BIGINT NOT NULL COMMENT '生产代次',
    evidence_version BIGINT NOT NULL COMMENT '证据版本',
    summary VARCHAR(2048) NOT NULL COMMENT '交接说明',
    summary_digest CHAR(64) NOT NULL COMMENT '说明摘要',
    remaining_budget_units BIGINT NOT NULL COMMENT '剩余额度',
    expires_at DATETIME(6) NOT NULL COMMENT '授权截止时间',
    status VARCHAR(16) NOT NULL COMMENT '交接状态',
    accepted_by_principal_key VARCHAR(200) NULL COMMENT '接收人',
    accepted_at DATETIME(6) NULL COMMENT '接收时间',
    receipt_digest CHAR(64) NULL COMMENT '回执摘要',
    UNIQUE KEY uk_code (handover_code),
    KEY idx_grant (project_id, task_ref, accepted_by_principal_key, status, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='项目任务交接与查单委派';

CREATE TABLE afv_mcp_media_transfer (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL COMMENT '项目编号',
    principal_key VARCHAR(200) NOT NULL COMMENT '上传人',
    transfer_id CHAR(36) NOT NULL COMMENT '传输编号',
    request_id VARCHAR(160) NOT NULL COMMENT '初始化请求号',
    file_name VARCHAR(255) NOT NULL COMMENT '原件名称',
    mime_type VARCHAR(128) NOT NULL COMMENT '媒体类型',
    total_bytes BIGINT NOT NULL COMMENT '原件长度',
    sha256 CHAR(64) NOT NULL COMMENT '原件摘要',
    expires_at DATETIME(6) NOT NULL COMMENT '失效时间',
    media_resource_id VARCHAR(128) NULL COMMENT '已登记的原件编号',
    UNIQUE KEY uk_transfer (transfer_id),
    UNIQUE KEY uk_request (project_id, principal_key, request_id),
    KEY idx_cleanup (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='凭证绑定的原件上传会话';

CREATE TABLE afv_mcp_media_chunk (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    transfer_id CHAR(36) NOT NULL COMMENT '传输编号',
    chunk_index INT NOT NULL COMMENT '从零起始的块序号',
    payload MEDIUMBLOB NOT NULL COMMENT '原始分块内容',
    UNIQUE KEY uk_chunk (transfer_id, chunk_index),
    FOREIGN KEY (transfer_id) REFERENCES afv_mcp_media_transfer (transfer_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='限时上传分块';
