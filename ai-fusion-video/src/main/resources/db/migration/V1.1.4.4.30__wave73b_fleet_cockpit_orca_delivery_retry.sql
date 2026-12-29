CREATE TABLE afv_global_budget_policy (
    id BIGINT PRIMARY KEY COMMENT '全局策略编号',
    max_units BIGINT NOT NULL COMMENT '全部项目合计点数上限',
    updated_by BIGINT NOT NULL COMMENT '操作人',
    updated_at DATETIME(6) NOT NULL COMMENT '更新时间'
) ENGINE=InnoDB COMMENT='全局商单预算策略';

ALTER TABLE afv_external_delivery
    ADD COLUMN attempt_count INT NULL COMMENT '已认领次数',
    ADD COLUMN max_attempts INT NULL COMMENT '最大尝试次数',
    ADD COLUMN next_retry_at DATETIME(6) NULL COMMENT '下次重试时间',
    ADD COLUMN sending_started_at DATETIME(6) NULL COMMENT '本次认领时间',
    ADD COLUMN last_error VARCHAR(64) NULL COMMENT '最近一次失败分类',
    ADD COLUMN escalated_at DATETIME(6) NULL COMMENT '升级站内告警时间';

ALTER TABLE afv_representative_trial
    ADD COLUMN trial_mode VARCHAR(24) NULL COMMENT '本地预演或真实小样';

ALTER TABLE afv_external_approver_binding
    ADD COLUMN role_code VARCHAR(32) NULL COMMENT '审批范围，项目管理或合规复核';
