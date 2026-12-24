-- 旧记录没有可验证的凭证归属，独立命名空间保留历史，不授予新主体。
ALTER TABLE afv_target_lease
    ADD COLUMN principal_key VARCHAR(191) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '授权主体标识';
UPDATE afv_target_lease SET principal_key = CONCAT('legacy:lease:', id);
ALTER TABLE afv_target_lease
    MODIFY principal_key VARCHAR(191) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '授权主体标识',
    ADD KEY idx_lease_principal (project_id, principal_key, holder_id, active_flag);

ALTER TABLE afv_idempotency_ledger
    ADD COLUMN principal_key VARCHAR(191) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '授权主体标识',
    ADD COLUMN locked_until DATETIME NULL COMMENT '执行占位截止时间',
    ADD COLUMN updated_at DATETIME NULL COMMENT '最近状态变更时间',
    ADD COLUMN attempt BIGINT NOT NULL DEFAULT 1 COMMENT '执行轮次，隔离过期执行者',
    ADD COLUMN error_code VARCHAR(64) NULL COMMENT '最近失败错误码',
    ADD COLUMN holder_id VARCHAR(128) NULL COMMENT '租约与工作台回执所属执行者';
-- 沿用已有 status、request_fingerprint 和历史更新时间。
UPDATE afv_idempotency_ledger
SET principal_key = CONCAT('legacy:actor:', actor_id), status = 'ACCEPTED',
    updated_at = update_time, update_time = update_time;
ALTER TABLE afv_idempotency_ledger
    MODIFY principal_key VARCHAR(191) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '授权主体标识',
    MODIFY updated_at DATETIME NOT NULL COMMENT '最近状态变更时间',
    DROP INDEX uk_idempotency_request,
    ADD UNIQUE KEY uk_idempotency_request (project_id, principal_key, operation_code, request_id);

ALTER TABLE afv_agent_workbench_session
    ADD COLUMN principal_key VARCHAR(191) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '检出授权主体标识',
    ADD COLUMN lease_ids_json TEXT NULL COMMENT '公开租约编号列表';
UPDATE afv_agent_workbench_session SET principal_key = CONCAT('legacy:session:', id), updated_at = updated_at;
ALTER TABLE afv_agent_workbench_session
    MODIFY principal_key VARCHAR(191) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '检出授权主体标识',
    ADD KEY idx_session_principal (project_id, principal_key, holder_id, session_status);
