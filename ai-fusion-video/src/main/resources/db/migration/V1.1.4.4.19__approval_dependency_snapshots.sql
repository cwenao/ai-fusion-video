ALTER TABLE afv_decision_inbox
    ADD COLUMN target_version INT NULL COMMENT '审批目标业务修订号',
    ADD COLUMN approval_scope VARCHAR(48) NULL COMMENT '审批依赖范围',
    ADD COLUMN dependency_digest CHAR(64) NULL COMMENT '审批依赖摘要',
    ADD COLUMN evidence_snapshot_json JSON NULL COMMENT '确定性审批证据快照';

ALTER TABLE afv_autonomy_decision_audit
    ADD COLUMN target_version INT NULL COMMENT '审批目标业务修订号',
    ADD COLUMN approval_scope VARCHAR(48) NULL COMMENT '审批依赖范围',
    ADD COLUMN dependency_digest CHAR(64) NULL COMMENT '审批依赖摘要',
    ADD COLUMN evidence_snapshot_json JSON NULL COMMENT '确定性审批证据快照';

ALTER TABLE afv_table_read_session
    ADD COLUMN target_version INT NULL COMMENT '审批目标业务修订号',
    ADD COLUMN approval_scope VARCHAR(48) NULL COMMENT '审批依赖范围',
    ADD COLUMN dependency_digest CHAR(64) NULL COMMENT '审批依赖摘要',
    ADD COLUMN evidence_snapshot_json JSON NULL COMMENT '确定性审批证据快照';

ALTER TABLE afv_target_review_event
    ADD COLUMN target_version INT NULL COMMENT '审批目标业务修订号',
    ADD COLUMN approval_scope VARCHAR(48) NULL COMMENT '审批依赖范围',
    ADD COLUMN dependency_digest CHAR(64) NULL COMMENT '审批依赖摘要',
    ADD COLUMN evidence_snapshot_json JSON NULL COMMENT '确定性审批证据快照';
