-- 设计评审稿。只含新增表，不是 Flyway 迁移。不可在旧库直接执行。
-- ID 由服务分配。应用将既有 BIGINT ID 转为规范十进制字符串。MySQL 生产使用 InnoDB、utf8mb4、区分大小写的标识列和 UTC。
-- 所有正向引用都带 project_id。按下述复合键关联，禁止把本地路径或签名链接写进快照。
CREATE TABLE afv_ed_release (
  editor_id VARCHAR(80) NOT NULL,
  editor_ver VARCHAR(36) NOT NULL,
  protocol INT NOT NULL,
  doc_kind VARCHAR(32) NOT NULL,
  entry_key VARCHAR(128) NOT NULL,
  manifest_digest CHAR(64) NOT NULL,
  bundle_digest CHAR(64) NOT NULL,
  manifest_json LONGTEXT NOT NULL,
  release_state VARCHAR(16) NOT NULL,
  PRIMARY KEY (editor_id, editor_ver),
  CONSTRAINT ck_ed_release_state CHECK (release_state IN ('STAGED','ACTIVE','REVOKED','RETIRED'))
);
CREATE TABLE afv_ed_project (
  project_id BIGINT NOT NULL PRIMARY KEY,
  mode_code VARCHAR(20) NOT NULL,
  policy_rev BIGINT NOT NULL,
  catalog_rev BIGINT NOT NULL,
  mode_epoch BIGINT NOT NULL,
  CONSTRAINT ck_ed_project_mode CHECK (mode_code IN ('LEGACY','SHADOW_READ','STUDIO','FROZEN'))
);
CREATE TABLE afv_ed_install (
  project_id BIGINT NOT NULL,
  editor_id VARCHAR(80) NOT NULL,
  editor_ver VARCHAR(36) NOT NULL,
  caps_json LONGTEXT NOT NULL,
  install_state VARCHAR(16) NOT NULL,
  updated_by BIGINT NOT NULL,
  PRIMARY KEY (project_id, editor_id),
  FOREIGN KEY (project_id) REFERENCES afv_ed_project(project_id),
  FOREIGN KEY (editor_id, editor_ver) REFERENCES afv_ed_release(editor_id, editor_ver)
);
CREATE TABLE afv_ed_object (
  project_id BIGINT NOT NULL,
  object_id VARCHAR(64) NOT NULL,
  purpose VARCHAR(16) NOT NULL,
  object_key VARCHAR(255) NOT NULL,
  sha256 CHAR(64) NOT NULL,
  mime VARCHAR(128) NOT NULL,
  byte_count BIGINT NOT NULL,
  part_count INT NOT NULL,
  object_state VARCHAR(16) NOT NULL,
  document_scope VARCHAR(64) NOT NULL,
  owner_user_id BIGINT NOT NULL,
  expires_at DATETIME(6),
  PRIMARY KEY (project_id, object_id),
  UNIQUE (object_key),
  FOREIGN KEY (project_id) REFERENCES afv_ed_project(project_id),
  CHECK (object_state IN ('STAGING','READY','REJECTED','EXPIRED')),
  CHECK (part_count > 0 AND byte_count > 0)
);
CREATE TABLE afv_ed_part (
  project_id BIGINT NOT NULL,
  object_id VARCHAR(64) NOT NULL,
  part_no INT NOT NULL,
  part_digest CHAR(64) NOT NULL,
  byte_count BIGINT NOT NULL,
  part_key VARCHAR(255) NOT NULL,
  PRIMARY KEY (project_id,object_id,part_no),
  FOREIGN KEY (project_id,object_id) REFERENCES afv_ed_object(project_id,object_id),
  CHECK (part_no >= 0 AND byte_count > 0)
);
CREATE TABLE afv_ed_document (
  project_id BIGINT NOT NULL,
  doc_id VARCHAR(64) NOT NULL,
  title VARCHAR(256) NOT NULL,
  doc_kind VARCHAR(32) NOT NULL,
  subject_kind VARCHAR(40) NOT NULL,
  subject_id VARCHAR(100) NOT NULL,
  head_rev INT NOT NULL,
  base_doc VARCHAR(64),
  base_rev INT,
  author_id BIGINT NOT NULL,
  visibility VARCHAR(12) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  PRIMARY KEY (project_id,doc_id),
  FOREIGN KEY (project_id) REFERENCES afv_ed_project(project_id),
  CHECK (head_rev >= 0),
  CHECK (visibility IN ('PRIVATE','PROJECT')),
  CHECK ((base_doc IS NULL AND base_rev IS NULL) OR (base_doc IS NOT NULL AND base_rev IS NOT NULL))
);
CREATE INDEX ix_ed_doc_target ON afv_ed_document(project_id,subject_kind,subject_id,doc_kind,updated_at);
CREATE TABLE afv_ed_revision (
  project_id BIGINT NOT NULL,
  doc_id VARCHAR(64) NOT NULL,
  rev INT NOT NULL,
  editor_id VARCHAR(80) NOT NULL,
  editor_ver VARCHAR(36) NOT NULL,
  schema_ver INT NOT NULL,
  payload_id VARCHAR(64) NOT NULL,
  content_digest CHAR(64) NOT NULL,
  source_refs LONGTEXT NOT NULL,
  author_id BIGINT NOT NULL,
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (project_id,doc_id,rev),
  FOREIGN KEY (project_id,doc_id) REFERENCES afv_ed_document(project_id,doc_id),
  FOREIGN KEY (project_id,payload_id) REFERENCES afv_ed_object(project_id,object_id),
  FOREIGN KEY (editor_id,editor_ver) REFERENCES afv_ed_release(editor_id,editor_ver),
  CHECK (rev >= 0 AND schema_ver > 0)
);
CREATE TABLE afv_ed_session (
  project_id BIGINT NOT NULL,
  session_id VARCHAR(64) NOT NULL,
  doc_id VARCHAR(64) NOT NULL,
  editor_id VARCHAR(80) NOT NULL,
  editor_ver VARCHAR(36) NOT NULL,
  actor_id BIGINT NOT NULL,
  actor_scope CHAR(64) NOT NULL,
  grant_json LONGTEXT NOT NULL,
  session_epoch BIGINT NOT NULL,
  mode_epoch BIGINT NOT NULL,
  policy_rev BIGINT NOT NULL,
  state_code VARCHAR(16) NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  PRIMARY KEY (project_id,session_id),
  FOREIGN KEY (project_id,doc_id) REFERENCES afv_ed_document(project_id,doc_id),
  FOREIGN KEY (editor_id,editor_ver) REFERENCES afv_ed_release(editor_id,editor_ver)
);
CREATE INDEX ix_ed_session_actor ON afv_ed_session(project_id,actor_id,state_code,expires_at);
CREATE TABLE afv_ed_proposal (
  project_id BIGINT NOT NULL,
  proposal_id VARCHAR(64) NOT NULL,
  doc_id VARCHAR(64) NOT NULL,
  rev INT NOT NULL,
  change_id VARCHAR(64) NOT NULL,
  server_diff_id VARCHAR(64) NOT NULL,
  effect_kind VARCHAR(40) NOT NULL,
  expected_targets LONGTEXT NOT NULL,
  change_digest CHAR(64) NOT NULL,
  author_id BIGINT NOT NULL,
  state_code VARCHAR(16) NOT NULL,
  state_ver INT NOT NULL,
  applied_command VARCHAR(100),
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (project_id,proposal_id),
  UNIQUE (project_id,applied_command),
  FOREIGN KEY (project_id,doc_id,rev) REFERENCES afv_ed_revision(project_id,doc_id,rev),
  FOREIGN KEY (project_id,change_id) REFERENCES afv_ed_object(project_id,object_id),
  FOREIGN KEY (project_id,server_diff_id) REFERENCES afv_ed_object(project_id,object_id),
  CHECK (state_code IN ('SUBMITTED','APPROVED','RETURNED','STALE','APPLIED','WITHDRAWN')),
  CHECK ((state_code='APPLIED' AND applied_command IS NOT NULL) OR (state_code<>'APPLIED' AND applied_command IS NULL))
);
CREATE INDEX ix_ed_inbox ON afv_ed_proposal(project_id,state_code,created_at);
CREATE TABLE afv_ed_decision (
  project_id BIGINT NOT NULL,
  proposal_id VARCHAR(64) NOT NULL,
  state_ver INT NOT NULL,
  actor_id BIGINT NOT NULL,
  decision_code VARCHAR(32) NOT NULL,
  signed_digest CHAR(64) NOT NULL,
  reason VARCHAR(2000) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (project_id,proposal_id,state_ver),
  FOREIGN KEY (project_id,proposal_id) REFERENCES afv_ed_proposal(project_id,proposal_id)
);
CREATE TABLE afv_ed_link (
  project_id BIGINT NOT NULL,
  doc_id VARCHAR(64) NOT NULL,
  rev INT NOT NULL,
  local_key VARCHAR(160) NOT NULL,
  use_kind VARCHAR(32) NOT NULL,
  target_kind VARCHAR(40) NOT NULL,
  target_id VARCHAR(100) NOT NULL,
  target_ver INT NOT NULL,
  PRIMARY KEY(project_id,doc_id,rev,local_key,use_kind,target_kind,target_id),
  FOREIGN KEY(project_id,doc_id,rev) REFERENCES afv_ed_revision(project_id,doc_id,rev)
);
CREATE INDEX ix_ed_link_target ON afv_ed_link(project_id,target_kind,target_id,target_ver);
CREATE TABLE afv_ed_pin (
  project_id BIGINT NOT NULL,
  owner_kind VARCHAR(32) NOT NULL,
  owner_id VARCHAR(100) NOT NULL,
  owner_ver INT NOT NULL,
  slot_key VARCHAR(128) NOT NULL,
  media_id CHAR(36),
  media_ver INT,
  object_id VARCHAR(64),
  sha256 CHAR(64) NOT NULL,
  PRIMARY KEY (project_id,owner_kind,owner_id,owner_ver,slot_key),
  FOREIGN KEY (project_id,object_id) REFERENCES afv_ed_object(project_id,object_id),
  CHECK ((object_id IS NULL AND media_id IS NOT NULL AND media_ver IS NOT NULL) OR
         (object_id IS NOT NULL AND media_id IS NULL AND media_ver IS NULL))
);
CREATE INDEX ix_ed_pin_media ON afv_ed_pin(media_id,project_id);
CREATE INDEX ix_ed_pin_object ON afv_ed_pin(project_id,object_id);
CREATE TABLE afv_ed_job (
  project_id BIGINT NOT NULL,
  job_id VARCHAR(64) NOT NULL,
  job_kind VARCHAR(32) NOT NULL,
  doc_id VARCHAR(64) NOT NULL,
  rev INT NOT NULL,
  actor_id BIGINT NOT NULL,
  input_json LONGTEXT NOT NULL,
  state_code VARCHAR(24) NOT NULL,
  state_rev BIGINT NOT NULL,
  lease_owner VARCHAR(96),
  lease_epoch BIGINT NOT NULL,
  lease_until DATETIME(6),
  next_run_at DATETIME(6) NOT NULL,
  result_id VARCHAR(64),
  error_code VARCHAR(80),
  PRIMARY KEY (project_id,job_id),
  FOREIGN KEY (project_id,doc_id,rev) REFERENCES afv_ed_revision(project_id,doc_id,rev),
  FOREIGN KEY (project_id,result_id) REFERENCES afv_ed_object(project_id,object_id)
);
CREATE INDEX ix_ed_job_queue ON afv_ed_job(state_code,next_run_at,lease_until);
CREATE TABLE afv_ed_request (
  project_id BIGINT NOT NULL,
  actor_scope CHAR(64) NOT NULL,
  request_id VARCHAR(100) NOT NULL,
  input_digest CHAR(64) NOT NULL,
  result_kind VARCHAR(40) NOT NULL,
  result_id VARCHAR(100) NOT NULL,
  result_version BIGINT NOT NULL,
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY(project_id,actor_scope,request_id)
);
CREATE TABLE afv_ed_stream (
  project_id BIGINT NOT NULL PRIMARY KEY,
  head_seq BIGINT NOT NULL
);
CREATE TABLE afv_ed_event (
  project_id BIGINT NOT NULL,
  seq_no BIGINT NOT NULL,
  event_id VARCHAR(64) NOT NULL,
  event_type VARCHAR(40) NOT NULL,
  subject_id VARCHAR(100) NOT NULL,
  subject_ver BIGINT NOT NULL,
  request_id VARCHAR(100) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (project_id,seq_no),
  UNIQUE (event_id)
);
