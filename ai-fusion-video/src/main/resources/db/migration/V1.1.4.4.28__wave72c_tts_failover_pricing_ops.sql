ALTER TABLE afv_charge_reservation
    ADD COLUMN provider_code VARCHAR(64) NULL COMMENT '供应商渠道编码',
    ADD COLUMN spec_key VARCHAR(191) NULL COMMENT '模型与计量规格',
    ADD COLUMN pricing_quantity DECIMAL(18,6) NULL COMMENT '报价计量数量',
    ADD COLUMN base_unit_price DECIMAL(20,6) NULL COMMENT '下单时基础单价';

CREATE TABLE afv_provider_spec_pricing (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    provider_code VARCHAR(64) NOT NULL,
    modality VARCHAR(24) NOT NULL,
    spec_key VARCHAR(191) NOT NULL,
    base_unit_price DECIMAL(20,6) NOT NULL,
    calibrated_unit_price DECIMAL(20,6) NULL,
    effective_unit_price DECIMAL(20,6) NOT NULL,
    sample_count BIGINT NOT NULL DEFAULT 0,
    last_reconciled_at DATETIME(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE KEY uq_price (provider_code, modality, spec_key)
) COMMENT='渠道规格权威报价与实扣校准';

CREATE TABLE afv_tts_failover_audition (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    project_id BIGINT NOT NULL,
    shot_id BIGINT NOT NULL,
    primary_provider VARCHAR(64) NOT NULL,
    backup_provider VARCHAR(64) NOT NULL,
    model_id BIGINT NOT NULL,
    voice_digest VARCHAR(128) NOT NULL,
    audition_media_id VARCHAR(128) NOT NULL,
    authorized_by BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    KEY idx_audition (project_id, shot_id, model_id, status, expires_at)
) COMMENT='镜头对白备援试听授权';

CREATE TABLE afv_provider_callback_dedupe (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    provider_code VARCHAR(64) NOT NULL,
    callback_id VARCHAR(128) NOT NULL,
    submission_key VARCHAR(191) NOT NULL,
    payload_digest VARCHAR(128) NOT NULL,
    received_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_callback (provider_code, callback_id)
) COMMENT='供应商终态回调幂等记录';
