ALTER TABLE afv_season_batch_run
    ADD COLUMN plan_hash CHAR(64) NULL COMMENT '自主编排预检摘要',
    ADD COLUMN intent_hash CHAR(64) NULL COMMENT '幂等请求摘要',
    ADD COLUMN intent_json JSON NULL COMMENT '季级规划与授权身份引用',
    ADD COLUMN deadline_epoch BIGINT NULL COMMENT '截止时间的秒级时间戳',
    ADD INDEX idx_season_worker (status, deadline_epoch, id),
    ADD INDEX idx_season_project_run (project_id, production_run_id);

ALTER TABLE afv_season_episode_dag_node
    ADD COLUMN `fencing_token` BIGINT NULL COMMENT '自主领活的单调栅栏',
    ADD COLUMN lease_expires_at DATETIME(6) NULL COMMENT '领活失效时间',
    ADD COLUMN retry_after DATETIME(6) NULL COMMENT '允许重试时间',
    ADD COLUMN failure_count INT NULL COMMENT '连续失败次数',
    ADD COLUMN progress_json JSON NULL COMMENT '逐镜断点与核验产物',
    ADD COLUMN decision_id BIGINT NULL COMMENT '真人审片决策编号',
    ADD INDEX idx_season_ready (batch_id, status, lease_expires_at, retry_after),
    ADD UNIQUE INDEX uk_season_decision (decision_id);

ALTER TABLE afv_event_outbox
    ADD INDEX idx_season_changes (project_id, aggregate_kind, aggregate_id, id);
