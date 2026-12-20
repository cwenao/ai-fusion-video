ALTER TABLE afv_ed_document
    ADD COLUMN private_draft BOOLEAN NOT NULL DEFAULT FALSE COMMENT '是否为作者个人草稿',
    ADD COLUMN timing_mode VARCHAR(12) NOT NULL DEFAULT 'locked' COMMENT '锁时或自由试排',
    ADD CONSTRAINT ck_editor_draft_origin CHECK (NOT private_draft OR origin_doc IS NOT NULL),
    ADD CONSTRAINT ck_editor_timing CHECK (timing_mode = 'locked' OR
        (timing_mode = 'free' AND editor_id = 'fusion.previs' AND origin_doc IS NOT NULL));

ALTER TABLE afv_ed_event
    ADD COLUMN private_actor BIGINT NULL COMMENT '仅此作者可见，空值表示项目可见';
