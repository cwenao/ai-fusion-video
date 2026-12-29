ALTER TABLE afv_critique_rule
    ADD COLUMN priority_tier varchar(32) NULL COMMENT '优先层级，历史规则按风格偏好处理',
    ADD COLUMN priority_weight int NULL COMMENT '层内权重，越大越优先',
    ADD COLUMN conflict_group_key varchar(96) NULL COMMENT '同一作用域内的互斥约束域',
    ADD COLUMN inherited_from_rule_id bigint NULL COMMENT '上季已签署规则编号';

ALTER TABLE afv_narrative_foreshadow_ledger
    ADD COLUMN inherited_from_thread_id bigint NULL COMMENT '上季伏笔编号';

CREATE TABLE afv_critique_rule_observation (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '观测编号',
    project_id bigint NOT NULL COMMENT '项目编号',
    rule_id bigint NOT NULL COMMENT '本季规则编号',
    episode_id bigint NULL COMMENT '分集编号，独立资产可为空',
    character_id bigint NULL COMMENT '适用角色资产条目编号',
    shot_id bigint NULL COMMENT '镜头编号，独立资产可为空',
    target_kind varchar(32) NOT NULL COMMENT '编译或复检通路',
    compile_digest char(64) NOT NULL COMMENT '编译内容摘要',
    verdict varchar(16) NOT NULL COMMENT '遵循、违例或未验证',
    violation_detail text NULL COMMENT '违例证据及时间',
    created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '观测时间',
    PRIMARY KEY (id),
    KEY idx_rule_metrics (project_id, rule_id, episode_id, character_id, verdict),
    CONSTRAINT chk_rule_verdict CHECK (verdict IN ('COMPLIANT', 'VIOLATED', 'UNVERIFIED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='导演规则执行和逐条复检记录';
