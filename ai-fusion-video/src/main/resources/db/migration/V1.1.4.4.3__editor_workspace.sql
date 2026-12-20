-- 仅显式安装的项目启用工作台。业务标识与摘要按大小写精确匹配。
CREATE TABLE afv_ed_project (
    project_id BIGINT NOT NULL PRIMARY KEY,
    mode_code VARCHAR(16) NOT NULL,
    epoch INT NOT NULL,
    releases LONGTEXT NOT NULL,
    actor_id BIGINT NOT NULL,
    CHECK (mode_code IN ('STUDIO','FROZEN','SHADOW_READ'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_document (
    id CHAR(36) NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    editor_id VARCHAR(64) NOT NULL,
    editor_version VARCHAR(32) NOT NULL,
    subject_kind VARCHAR(32) NOT NULL,
    subject_id BIGINT NOT NULL,
    subject_version INT NOT NULL,
    author_id BIGINT NOT NULL,
    head_rev INT NOT NULL,
    origin_doc CHAR(36),
    origin_rev INT,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE (project_id,id),
    INDEX ix_ed_subject (project_id,subject_kind,subject_id,editor_id),
    CHECK (head_rev >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_session (
    id CHAR(36) NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    doc_id CHAR(36) NOT NULL,
    actor_id BIGINT NOT NULL,
    team_id BIGINT,
    mode_code VARCHAR(8) NOT NULL,
    epoch INT NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    closed BOOLEAN NOT NULL,
    FOREIGN KEY (project_id,doc_id) REFERENCES afv_ed_document(project_id,id),
    INDEX ix_ed_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_artifact (
    id CHAR(36) NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    doc_id CHAR(36) NOT NULL,
    author_id BIGINT NOT NULL,
    purpose VARCHAR(16) NOT NULL,
    mime VARCHAR(64) NOT NULL,
    byte_count INT NOT NULL,
    part_count INT NOT NULL,
    digest CHAR(64) NOT NULL,
    ready BOOLEAN NOT NULL,
    created_at DATETIME(6) NOT NULL,
    UNIQUE (project_id,id),
    FOREIGN KEY (project_id,doc_id) REFERENCES afv_ed_document(project_id,id),
    CHECK (part_count > 0 AND byte_count > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_part (
    id BIGINT AUTO_INCREMENT NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    object_id CHAR(36) NOT NULL,
    part_no INT NOT NULL,
    digest CHAR(64) NOT NULL,
    byte_count INT NOT NULL,
    UNIQUE (project_id,object_id,part_no),
    FOREIGN KEY (project_id,object_id) REFERENCES afv_ed_artifact(project_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_revision (
    id BIGINT AUTO_INCREMENT NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    doc_id CHAR(36) NOT NULL,
    rev INT NOT NULL,
    snapshot_json LONGTEXT NOT NULL,
    payload_id CHAR(36) NOT NULL,
    author_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    UNIQUE (project_id,doc_id,rev),
    FOREIGN KEY (project_id,doc_id) REFERENCES afv_ed_document(project_id,id),
    FOREIGN KEY (project_id,payload_id) REFERENCES afv_ed_artifact(project_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_pin (
    id BIGINT AUTO_INCREMENT NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    doc_id CHAR(36) NOT NULL,
    rev INT NOT NULL,
    slot_no INT NOT NULL,
    media_id CHAR(36) NOT NULL,
    media_version INT NOT NULL,
    digest CHAR(64) NOT NULL,
    UNIQUE (project_id,doc_id,rev,slot_no),
    INDEX ix_ed_media (media_id),
    FOREIGN KEY (project_id,doc_id,rev) REFERENCES afv_ed_revision(project_id,doc_id,rev)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_proposal (
    id CHAR(36) NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    doc_id CHAR(36) NOT NULL,
    rev INT NOT NULL,
    change_id CHAR(36) NOT NULL,
    digest CHAR(64) NOT NULL,
    author_id BIGINT NOT NULL,
    state_code VARCHAR(16) NOT NULL,
    state_ver INT NOT NULL,
    diff_json LONGTEXT NOT NULL,
    signed_digest CHAR(64),
    reason VARCHAR(2000),
    command_id CHAR(36),
    UNIQUE (project_id,command_id),
    UNIQUE (project_id,doc_id,rev),
    FOREIGN KEY (project_id,doc_id,rev) REFERENCES afv_ed_revision(project_id,doc_id,rev),
    FOREIGN KEY (project_id,change_id) REFERENCES afv_ed_artifact(project_id,id),
    CHECK ((state_code='APPLIED') = (command_id IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_review (
    id BIGINT AUTO_INCREMENT NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    subject_id BIGINT NOT NULL,
    stage_code VARCHAR(32) NOT NULL,
    consecutive INT NOT NULL,
    state_ver INT NOT NULL,
    UNIQUE (project_id,subject_id,stage_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_receipt (
    id BIGINT AUTO_INCREMENT NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    team_id BIGINT,
    request_key VARCHAR(128) NOT NULL,
    action_name VARCHAR(160) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    request_json LONGTEXT NOT NULL,
    result_json LONGTEXT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    UNIQUE (project_id,actor_id,request_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE afv_ed_event (
    id BIGINT AUTO_INCREMENT NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    subject_id VARCHAR(64) NOT NULL,
    event_kind VARCHAR(32) NOT NULL,
    state_ver INT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    INDEX ix_ed_feed (project_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
