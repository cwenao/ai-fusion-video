ALTER TABLE afv_timeline_render_job
    MODIFY manifest_id BIGINT NULL COMMENT '时间线清单编号，听审无需清单',
    ADD request_digest CHAR(64) NULL COMMENT '听审输入、参数和授权身份摘要',
    ADD UNIQUE KEY uk_render_request (project_id, render_kind, request_digest);

CREATE TABLE afv_episode_budget_bucket (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '子钱包编号',
    project_id BIGINT NOT NULL COMMENT '所属项目',
    episode_number INT NOT NULL COMMENT '项目内集号',
    allocated_units INT NOT NULL COMMENT '已划拨硬顶',
    consumed_units INT NOT NULL DEFAULT 0 COMMENT '已预占、冻结与实扣点数',
    PRIMARY KEY (id),
    UNIQUE KEY uk_episode_wallet (project_id, episode_number),
    CHECK (allocated_units >= 0 AND consumed_units BETWEEN 0 AND allocated_units)
) ENGINE=InnoDB COMMENT='剧集预算子钱包';

ALTER TABLE afv_charge_reservation ADD bucket_id BIGINT NULL COMMENT '原始扣款子钱包，空为项目公共额度';
ALTER TABLE afv_compute_ledger ADD bucket_id BIGINT NULL COMMENT '入口预扣所在子钱包';
ALTER TABLE afv_global_budget_policy ADD committed_units BIGINT NOT NULL DEFAULT 0 COMMENT '公共支出与集划拨合计';
UPDATE afv_global_budget_policy SET committed_units = (SELECT COALESCE(SUM(consumed_units), 0) FROM afv_project_budget);
