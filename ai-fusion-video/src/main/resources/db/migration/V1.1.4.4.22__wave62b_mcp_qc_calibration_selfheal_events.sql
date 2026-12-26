-- 仅追加结构。旧证据为空时必须复核，沿用原消费者游标。
CREATE TABLE afv_event_project_stream (
    project_id bigint PRIMARY KEY COMMENT '项目编号',
    first_id bigint NULL COMMENT '首次写入位点',
    latest_id bigint NULL COMMENT '已提交事件水位'
) ENGINE=InnoDB COMMENT='项目事件序列提交围栏';

CREATE TABLE afv_event_consumer_dedupe (
    project_id bigint NOT NULL COMMENT '项目编号',
    consumer_id varchar(128) NOT NULL COMMENT '独立消费者',
    event_id bigint NOT NULL COMMENT '已处理事件',
    acknowledged_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '确认时间',
    PRIMARY KEY(project_id, consumer_id, event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='事件累计确认去重';

CREATE TABLE afv_blind_label_sample (
    id bigint PRIMARY KEY AUTO_INCREMENT COMMENT '盲标编号',
    project_id bigint NOT NULL COMMENT '项目编号',
    report_id bigint NOT NULL COMMENT '冻结预测报告编号',
    strata varchar(512) NOT NULL COMMENT '人工复核分层',
    predicted boolean NOT NULL COMMENT '模型预测通过',
    truth boolean NOT NULL COMMENT '人工盲标通过',
    actor_id bigint NOT NULL COMMENT '审核人',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '标注时间',
    UNIQUE KEY uk_blind_sample(project_id,report_id)
) ENGINE=InnoDB COMMENT='独立人工盲标真值';

CREATE TABLE afv_blind_label_calibration (
    project_id bigint NOT NULL COMMENT '项目编号',
    stratum varchar(512) COLLATE utf8mb4_bin NOT NULL COMMENT '分层或组合键',
    samples int NOT NULL DEFAULT 0 COMMENT '样本总数',
    positives int NOT NULL DEFAULT 0 COMMENT '真值通过数',
    false_pass int NOT NULL DEFAULT 0 COMMENT '漏放数',
    false_reject int NOT NULL DEFAULT 0 COMMENT '误拦数',
    state varchar(32) NOT NULL DEFAULT 'UNTRUSTED_LOCKED' COMMENT '校准开关',
    PRIMARY KEY(project_id,stratum)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='分层校准累计混淆矩阵';

ALTER TABLE afv_vlm_critic_report
    ADD COLUMN evidence_grade varchar(32) NULL COMMENT '实测或降级证据等级',
    ADD COLUMN missing_mandatory_checks_json json NULL COMMENT '缺失的必检项',
    ADD COLUMN strata_json json NULL COMMENT '受检镜头的适用分层';

ALTER TABLE afv_media_precheck
    ADD COLUMN evidence_grade varchar(32) NULL COMMENT '实测或降级证据等级',
    ADD COLUMN missing_mandatory_checks_json json NULL COMMENT '缺失的必检项';

ALTER TABLE afv_vocal_acting_score
    ADD COLUMN evidence_grade varchar(32) NULL COMMENT '实测或降级证据等级',
    ADD COLUMN missing_mandatory_checks_json json NULL COMMENT '缺失的必检项';

ALTER TABLE afv_performance_dialogue_track
    ADD COLUMN evidence_grade varchar(32) NULL COMMENT '实测或降级证据等级',
    ADD COLUMN missing_mandatory_checks_json json NULL COMMENT '缺失的必检项';

ALTER TABLE afv_audio_generation_task
    ADD COLUMN mcp_credential_id varchar(36) NULL COMMENT '签发配音任务的项目凭证编号',
    ADD COLUMN shot_id bigint NULL COMMENT '配音所属镜头',
    ADD COLUMN shot_version int NULL COMMENT '配音台词版本';

CREATE TABLE afv_self_heal_candidate (
    id bigint PRIMARY KEY AUTO_INCREMENT COMMENT '候选分支',
    project_id bigint NOT NULL COMMENT '所属项目',
    episode_id bigint NOT NULL COMMENT '所属分集',
    shot_id bigint NOT NULL COMMENT '目标分镜',
    shot_version int NOT NULL COMMENT '原镜版本',
    run_id bigint NOT NULL COMMENT '批次',
    run_epoch bigint NOT NULL COMMENT '代次',
    request_id varchar(128) COLLATE utf8mb4_bin NOT NULL COMMENT '幂等请求编号',
    request_digest char(64) NOT NULL COMMENT '请求摘要',
    fault_code varchar(48) NOT NULL COMMENT '故障码',
    timecode_start_ms bigint NOT NULL COMMENT '缺陷起点毫秒',
    timecode_end_ms bigint NOT NULL COMMENT '缺陷终点毫秒',
    region_json json NOT NULL COMMENT '归一化画框',
    dependencies_json json NOT NULL COMMENT '原镜及邻镜依赖',
    allowed_json json NOT NULL COMMENT '允许的零算力处方',
    evidence_grade varchar(32) NOT NULL COMMENT '复验证据等级',
    attempt int NULL COMMENT '跨分支自动轮次',
    status varchar(48) NOT NULL COMMENT '候选状态',
    media_id varchar(128) NULL COMMENT '候选媒体',
    decision_id bigint NULL COMMENT '人工裁决',
    comparison_json json NULL COMMENT '前后对照',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY uk_repair_request(project_id,shot_id,request_id),
    UNIQUE KEY uk_repair_attempt(project_id,shot_id,attempt),
    KEY idx_repair_fault(project_id,episode_id,fault_code,shot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='镜头定向修复隔离分支';
