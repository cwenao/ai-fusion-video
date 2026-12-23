-- 既有条目均来自个人项目，保留历史编号与归属。
ALTER TABLE afv_studio_ip_vault_item
    ADD COLUMN owner_type TINYINT NOT NULL DEFAULT 1 COMMENT '归属类型，1 个人，2 团队' AFTER id,
    MODIFY COLUMN owner_user_id BIGINT NOT NULL COMMENT '归属编号，个人用户或团队编号',
    ADD CONSTRAINT chk_vault_owner CHECK (owner_type IN (1, 2) AND owner_user_id > 0),
    DROP INDEX uk_vault_owner_code,
    DROP INDEX idx_vault_category,
    ADD UNIQUE KEY uk_vault_owner_code (owner_type, owner_user_id, vault_code),
    ADD KEY idx_vault_category (owner_type, owner_user_id, asset_category);

ALTER TABLE afv_studio_canon_lineage
    ADD COLUMN owner_type TINYINT NOT NULL DEFAULT 1 COMMENT '归属类型，1 个人，2 团队' AFTER id,
    MODIFY COLUMN owner_user_id BIGINT NOT NULL COMMENT '归属编号，个人用户或团队编号',
    ADD CONSTRAINT chk_lineage_owner CHECK (owner_type IN (1, 2) AND owner_user_id > 0),
    DROP INDEX idx_lineage_target_kind,
    ADD KEY idx_lineage_target_kind (owner_type, owner_user_id, target_project_id, lineage_kind);
