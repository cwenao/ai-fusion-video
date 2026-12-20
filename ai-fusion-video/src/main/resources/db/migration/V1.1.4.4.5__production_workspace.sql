CREATE TABLE afv_prod_entry (
    id varchar(36) NOT NULL COMMENT '编号',
    project_id bigint NOT NULL COMMENT '项目',
    actor_id bigint NOT NULL COMMENT '发起人',
    team_id bigint NULL COMMENT '团队',
    project_epoch int NOT NULL COMMENT '启用代数',
    kind_code varchar(20) NOT NULL COMMENT '记录类型',
    subject_id varchar(100) NOT NULL COMMENT '业务对象',
    sequence_no int NOT NULL COMMENT '业务版本',
    state_code varchar(32) NOT NULL COMMENT '状态',
    state_ver int NOT NULL COMMENT '状态修订',
    body_json longtext NOT NULL COMMENT '冻结内容',
    digest char(64) NOT NULL COMMENT '内容摘要',
    grant_id varchar(36) NULL COMMENT '授权编号',
    expires_at datetime(6) NULL COMMENT '到期时间',
    submission_id varchar(64) NULL COMMENT '生成受理编号',
    result_json longtext NULL COMMENT '处理结果',
    lease_epoch int NOT NULL COMMENT '执行代数',
    lease_until datetime(6) NULL COMMENT '下次可领取时间',
    created_at datetime(6) NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_revision(project_id,kind_code,subject_id,sequence_no),
    UNIQUE KEY uk_submission(submission_id),
    KEY idx_worker(state_code,lease_until,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='整场制作修订与审定状态';

CREATE TABLE afv_prod_pin (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    project_id bigint NOT NULL COMMENT '项目',
    entry_id varchar(36) NOT NULL COMMENT '制作记录',
    slot_no int NOT NULL COMMENT '位置',
    media_id varchar(64) NOT NULL COMMENT '媒体编号',
    media_version int NOT NULL COMMENT '媒体版本',
    sha256 char(64) NOT NULL COMMENT '内容摘要',
    PRIMARY KEY (id),
    UNIQUE KEY uk_pin(entry_id,slot_no),
    KEY idx_media(media_id),
    FOREIGN KEY (entry_id) REFERENCES afv_prod_entry(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='制作媒体保留引用';
