CREATE TABLE afv_business_intent_ledger (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '意图编号',
    project_id BIGINT NOT NULL COMMENT '所属项目',
    business_intent_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '跨入口业务意图号',
    principal_key VARCHAR(191) NOT NULL COMMENT '首次提交身份',
    param_digest CHAR(64) NOT NULL COMMENT '规范化逐项目标参数摘要',
    request_digest CHAR(64) NOT NULL COMMENT '原始入口及请求编号摘要',
    status VARCHAR(24) NOT NULL COMMENT '执行状态',
    receipt_json JSON NULL COMMENT '受理回执',
    created_at DATETIME(6) NOT NULL COMMENT '创建时间',
    updated_at DATETIME(6) NOT NULL COMMENT '最近更新时间',
    UNIQUE KEY uk_intent_project (project_id, business_intent_key)
) ENGINE=InnoDB COMMENT='跨入口生产意图与受理回执';

ALTER TABLE afv_charge_reservation
    ADD COLUMN covered_targets_json JSON NULL COMMENT '整场作业涉及的逐镜互斥目标',
    ADD COLUMN amount_upper_bound_proven TINYINT NULL COMMENT '预占是否可证明覆盖实扣上限',
    ADD COLUMN late_charge_exceeded TINYINT NULL COMMENT '核账后资金池超限',
    ADD COLUMN prepaid_run VARCHAR(160) NULL COMMENT '此次转用的入口运行号',
    ADD COLUMN prepaid_units INT NULL COMMENT '已转用的入口额度';

CREATE TABLE afv_charge_reconciliation (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '核账审计编号',
    project_id BIGINT NOT NULL COMMENT '所属项目',
    reservation_id BIGINT NOT NULL COMMENT '原预占流水',
    actor_id BIGINT NOT NULL COMMENT '管理员编号',
    audit_json JSON NOT NULL COMMENT '核账前状态、账单、证据、备注及预算结论',
    created_at DATETIME(6) NOT NULL COMMENT '核账时间',
    UNIQUE KEY uk_reconciled_charge (reservation_id)
) ENGINE=InnoDB COMMENT='管理员核销审计记录';

ALTER TABLE afv_decision_inbox
    ADD COLUMN review_run_id BIGINT NULL COMMENT '听审或预演待签所绑定的生产批次';
