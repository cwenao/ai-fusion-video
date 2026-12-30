ALTER TABLE afv_stage_keyframe_anchor_pair
    ADD COLUMN first_frame_media_id VARCHAR(128) NULL COMMENT '首帧托管素材',
    ADD COLUMN last_frame_media_id VARCHAR(128) NULL COMMENT '尾帧托管素材';

ALTER TABLE afv_model_capability_profile
    ADD COLUMN supported_seconds_json JSON NULL COMMENT '模型可购买的整秒集合';

ALTER TABLE afv_shot_tier_routing_plan
    ADD COLUMN target_frames INT NULL COMMENT '镜头目标帧数',
    ADD COLUMN target_fps INT NULL COMMENT '镜头目标帧率',
    ADD COLUMN purchased_seconds INT NULL COMMENT '本次购买秒数';

ALTER TABLE afv_audio_generation_task
    ADD COLUMN voice_cast_id BIGINT NULL COMMENT '镜头角色声线绑定',
    ADD COLUMN episode_id BIGINT NULL COMMENT '分镜所属集',
    ADD COLUMN retry_of VARCHAR(128) NULL COMMENT '重试原单',
    ADD COLUMN source_voice VARCHAR(100) NULL COMMENT '映射前声线';

ALTER TABLE afv_tts_failover_audition
    ADD COLUMN language_code VARCHAR(35) NULL COMMENT '试听语言',
    ADD COLUMN model_version VARCHAR(191) NULL COMMENT '试听模型版本',
    ADD COLUMN authorized_at DATETIME(6) NULL COMMENT '试听批准时间',
    ADD COLUMN audition_media_digest VARCHAR(128) NULL COMMENT '试听媒体内容摘要',
    ADD COLUMN voice_cast_id BIGINT NULL COMMENT '原角色声线绑定',
    ADD COLUMN source_voice VARCHAR(100) NULL COMMENT '原声线',
    ADD COLUMN target_voice VARCHAR(100) NULL COMMENT '已批准的等效声线',
    ADD INDEX idx_voice_approval (project_id, model_id, language_code, voice_digest, status, expires_at);

ALTER TABLE afv_charge_reservation
    ADD COLUMN provider_request_id VARCHAR(191) NULL COMMENT '云商原生请求号',
    ADD COLUMN raw_usage_json JSON NULL COMMENT '终态原生用量',
    ADD COLUMN currency VARCHAR(16) NULL COMMENT '计费币种或内部算力单位',
    ADD COLUMN rate_card_version VARCHAR(80) NULL COMMENT '下单费率版本',
    ADD COLUMN rate_card_snapshot_json JSON NULL COMMENT '不可变费率快照',
    ADD COLUMN billing_evidence_hash VARCHAR(128) NULL COMMENT '核账证据摘要',
    ADD COLUMN accrued_units INT NULL COMMENT '待核销应计金额',
    ADD UNIQUE KEY uq_provider_request (provider_code, provider_request_id),
    ADD INDEX idx_provider_window (provider_code, created_at);
