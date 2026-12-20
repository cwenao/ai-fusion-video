-- 拉片分析独立领取，过期实例不能回写结果。
CREATE TABLE afv_ed_job (
    id CHAR(36) NOT NULL PRIMARY KEY,
    project_id BIGINT NOT NULL,
    doc_id CHAR(36) NOT NULL,
    input_rev INT NOT NULL,
    actor_id BIGINT NOT NULL,
    team_id BIGINT,
    project_epoch INT NOT NULL,
    state_code VARCHAR(24) NOT NULL,
    state_ver INT NOT NULL,
    lease_until DATETIME(6),
    lease_epoch INT NOT NULL,
    result_id CHAR(36),
    created_at DATETIME(6) NOT NULL,
    INDEX ix_ed_claim (state_code,lease_until,created_at),
    INDEX ix_ed_jobs (project_id,doc_id,created_at),
    FOREIGN KEY (project_id,doc_id,input_rev) REFERENCES afv_ed_revision(project_id,doc_id,rev),
    FOREIGN KEY (project_id,result_id) REFERENCES afv_ed_artifact(project_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
