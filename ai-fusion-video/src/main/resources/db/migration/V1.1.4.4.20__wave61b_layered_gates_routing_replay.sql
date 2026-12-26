-- 旧行保留空值，历史计划须重编，历史审批不得据此补签
ALTER TABLE afv_shot_tier_routing_plan
    ADD COLUMN plan_version BIGINT NULL COMMENT '单镜路由计划版本',
    ADD COLUMN purpose VARCHAR(48) NULL COMMENT '产物用途',
    ADD COLUMN target_version INT NULL COMMENT '镜头修订号',
    ADD COLUMN frozen_quote_json JSON NULL COMMENT '冻结时长、单价和总算力',
    ADD COLUMN routing_digest CHAR(64) NULL COMMENT '路由计划依赖摘要';
ALTER TABLE afv_generation_submission
    ADD COLUMN purpose VARCHAR(48) NULL COMMENT '产物用途',
    ADD COLUMN routing_snapshot_json JSON NULL COMMENT '首次绑定的目标修订、模型、方言、参数及报价';
ALTER TABLE afv_media_resource
    ADD COLUMN purpose VARCHAR(48) NULL COMMENT '源产物用途';
ALTER TABLE afv_audio_generation_task
    ADD COLUMN purpose VARCHAR(48) NULL COMMENT '音频用途';
ALTER TABLE afv_prompt_shot_spec
    ADD COLUMN target_version INT NULL COMMENT '八槽校验对应的分镜修订号';
CREATE TABLE afv_model_default_policy (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '策略编号',
    project_id BIGINT NOT NULL COMMENT '项目编号',
    layer VARCHAR(12) NOT NULL COMMENT '默认层级或项目许可',
    subject_key VARCHAR(96) NOT NULL COMMENT '职责、用户或许可模型编号',
    modality VARCHAR(12) NOT NULL COMMENT '生成类型',
    model_id BIGINT NOT NULL COMMENT '模型编号',
    api_config_id BIGINT NOT NULL COMMENT '授权渠道编号',
    UNIQUE KEY uk_default_scope(project_id, layer, subject_key, modality)
) COMMENT='项目许可与分层默认模型';
ALTER TABLE afv_idempotency_ledger
    ADD COLUMN first_binding_json JSON NULL COMMENT '首次派发绑定的修订号、计划摘要和作业编号';
ALTER TABLE afv_media_binding
    ADD COLUMN purpose VARCHAR(48) NULL COMMENT '绑定时的源产物用途';
