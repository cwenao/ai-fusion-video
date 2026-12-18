CREATE TABLE afv_storyboard_retake (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '修订操作序号',
    project_id BIGINT NOT NULL COMMENT '所属项目',
    shot_id BIGINT NOT NULL COMMENT '原分镜',
    actor_user_id BIGINT NOT NULL COMMENT '操作用户',
    draft_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '草稿标识',
    draft_version INT NOT NULL COMMENT '操作后草稿版本',
    request_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '幂等请求标识',
    request_hash CHAR(64) CHARACTER SET ascii NOT NULL COMMENT '操作内容与身份摘要',
    operation VARCHAR(16) NOT NULL COMMENT '操作类型',
    snapshot_json JSON NOT NULL COMMENT '底片、候选、选段、试剪及采用记录',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '操作时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_retake_version (draft_id, draft_version),
    UNIQUE KEY uk_retake_request (actor_user_id, request_id),
    KEY idx_retake_shot (project_id, shot_id, actor_user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='分镜视频局部修订版本';
