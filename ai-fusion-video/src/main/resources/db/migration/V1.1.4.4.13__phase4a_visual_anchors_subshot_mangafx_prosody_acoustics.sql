-- Phase 4A: 多视角定妆锚点矩阵与机位感知参考图装配、亚镜头时空冻结微创(L1.5)与漫剧原生分格动效合成、可执行对白表演谱与声学空间一致性引擎
-- 严格遵守 Phase 4A/4B 并行隔离契约：固定版本 V1.1.4.4.13，独占 8 张新表

CREATE TABLE afv_visual_anchor_matrix (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    target_kind varchar(32) NOT NULL COMMENT '目标类型：CHARACTER_VARIANT/PROP',
    target_id bigint NOT NULL COMMENT '目标编号（角色变体ID或道具资产ID）',
    front_media_id varchar(64) NULL COMMENT '正视图托管媒体编号',
    side_3q_media_id varchar(64) NULL COMMENT '3/4侧视图托管媒体编号',
    back_media_id varchar(64) NULL COMMENT '背视图托管媒体编号',
    expression_grid_media_id varchar(64) NULL COMMENT '表情九宫格托管媒体编号',
    prop_detail_media_id varchar(64) NULL COMMENT '道具细节图托管媒体编号',
    height_cm decimal(6,2) NULL COMMENT '角色身高厘米',
    body_ratio_tag varchar(48) NULL COMMENT '头身比标签',
    completeness_score int NOT NULL DEFAULT 0 COMMENT '定妆完备度评分 0-100',
    gate_passed tinyint NOT NULL DEFAULT 0 COMMENT '完备度门禁是否通过：1通过 0未通过',
    locked_version int NOT NULL DEFAULT 0 COMMENT '当前锁定版本号',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_visual_anchor_target (project_id, target_kind, target_id),
    KEY idx_visual_anchor_project (project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='多视角定妆锚点矩阵';

CREATE TABLE afv_scale_lineup_board (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    board_code varchar(64) NOT NULL COMMENT '比例板唯一编码',
    title varchar(255) NOT NULL COMMENT '比例板标题',
    member_specs_json longtext NOT NULL COMMENT '参与角色身高比例配置 JSON',
    rendered_lineup_media_id varchar(64) NULL COMMENT '合成身高比例尺PNG托管媒体编号',
    locked tinyint NOT NULL DEFAULT 0 COMMENT '是否已锁定：1锁定 0未锁定',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_scale_lineup_board (project_id, board_code),
    KEY idx_scale_lineup_project (project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色身高比例尺合成板';

CREATE TABLE afv_shot_reference_pack (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    shot_id bigint NOT NULL COMMENT '所属分镜镜头编号',
    camera_azimuth_deg decimal(6,2) NOT NULL DEFAULT 0.00 COMMENT '机位方位角（度）',
    shot_scale_code varchar(24) NOT NULL DEFAULT 'MS' COMMENT '景别编码（ECU/CU/MCU/MS/FS/WS）',
    max_slot_budget int NOT NULL DEFAULT 4 COMMENT '参考图最大槽位预算',
    selected_slot_bindings_json longtext NOT NULL COMMENT '机位优选槽位绑定 JSON',
    photobashed_head_plate_media_id varchar(64) NULL COMMENT '首帧实拍级合成锚定板托管媒体编号',
    photobashed_tail_plate_media_id varchar(64) NULL COMMENT '尾帧实拍级合成锚定板托管媒体编号',
    anti_bleed_layout_json longtext NULL COMMENT '防串脸分区布局与坐标 JSON',
    readiness_passed tinyint NOT NULL DEFAULT 0 COMMENT '参考包就绪状态：1通过 0未通过',
    diagnosis_text text NULL COMMENT '槽位缺失与装配诊断说明',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_shot_ref_pack (project_id, shot_id),
    KEY idx_shot_ref_pack_project (project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='机位感知镜头参考图装配包';

CREATE TABLE afv_subshot_surgery_plan (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    shot_id bigint NOT NULL COMMENT '所属分镜镜头编号',
    source_video_media_id varchar(64) NOT NULL COMMENT '源视频托管媒体编号',
    keep_ranges_json longtext NOT NULL COMMENT '黄金保留毫秒区间列表 JSON',
    defect_ranges_json longtext NOT NULL COMMENT '瑕疵切除或替换毫秒区间列表 JSON',
    surgery_strategy varchar(32) NOT NULL COMMENT '手术策略：TAIL_BRIDGE_GEN/MID_IMPACT_MASK_BRIDGE/SPEED_RAMP_TRIM',
    extracted_bridge_anchor_media_id varchar(64) NULL COMMENT '保留段末帧续接锚点PNG托管媒体编号',
    bridge_clip_media_id varchar(64) NULL COMMENT '续接桥接视频托管媒体编号',
    spliced_output_media_id varchar(64) NULL COMMENT '无缝拼接成片托管媒体编号',
    saved_compute_pct decimal(6,2) NOT NULL DEFAULT 0.00 COMMENT '节省重生成算力百分比',
    status varchar(32) NOT NULL DEFAULT 'PLANNED' COMMENT '状态：PLANNED/ANCHOR_EXTRACTED/SPLICED/APPLIED',
    diagnosis_note text NULL COMMENT '区间探测与缝合诊断备注',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_subshot_surgery_project_shot (project_id, shot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='L1.5亚镜头时空冻结微创手术计划';

CREATE TABLE afv_manga_fx_layer_spec (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    shot_id bigint NOT NULL COMMENT '所属分镜镜头编号',
    panel_layout varchar(32) NOT NULL DEFAULT 'FULL' COMMENT '分格布局：FULL/DUAL_DIAGONAL_CLASH/TRIPLE_STEP_ZOOM/INSET_REACTION_PIP',
    speedline_style varchar(32) NOT NULL DEFAULT 'NONE' COMMENT '速度线风格：NONE/RADIAL_FOCUS/DIRECTIONAL_RUSH',
    impact_flash_frames_json text NULL COMMENT '黑白打击闪帧区间 JSON',
    camera_shake_curve_json text NULL COMMENT '受击震屏曲线参数 JSON',
    onomatopoeia_items_json longtext NULL COMMENT '漫剧拟声花字列表 JSON',
    mood_lut_preset varchar(40) NOT NULL DEFAULT 'NONE' COMMENT '情绪调色预设：NONE/MEMORY_DESAT_COOL/AWAKEN_CRIMSON_CONTRAST/DREAM_SOFT_BLOOM',
    partner_media_ids_json text NULL COMMENT '多格合成关联托管媒体列表 JSON',
    rendered_fx_media_id varchar(64) NULL COMMENT '动效合成输出视频托管媒体编号',
    applied_to_timeline tinyint NOT NULL DEFAULT 0 COMMENT '是否已回写绑定镜头/时间线：1是 0否',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_manga_fx_shot (project_id, shot_id),
    KEY idx_manga_fx_project (project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='声明式漫剧原生分格与动效合成层配置';

CREATE TABLE afv_vocal_acting_score (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_id bigint NOT NULL COMMENT '所属分集编号',
    shot_id bigint NOT NULL COMMENT '所属分镜镜头编号',
    line_index int NOT NULL DEFAULT 0 COMMENT '镜头内台词序号',
    speaker_character_id bigint NULL COMMENT '说话角色主资产编号',
    dialogue_text text NOT NULL COMMENT '台词文本',
    emotion_tag varchar(40) NOT NULL COMMENT '情绪标签',
    arousal_level decimal(4,3) NOT NULL DEFAULT 0.500 COMMENT '情绪唤醒度 0-1',
    pace_multiplier decimal(4,3) NOT NULL DEFAULT 1.000 COMMENT '语速倍率 0.75-1.35',
    beat_pauses_json text NULL COMMENT '气口与停顿节点 JSON',
    emphasis_tokens_json text NULL COMMENT '重音关键词列表 JSON',
    non_verbal_cue varchar(32) NOT NULL DEFAULT 'NONE' COMMENT '非语言副歌：NONE/COLD_LAUGH/GASP/HIT_GRUNT/SIGH',
    turn_taking_mode varchar(32) NOT NULL DEFAULT 'SEQUENTIAL' COMMENT '接力模式：SEQUENTIAL/OVERLAP_INTERRUPT/TENSION_SILENCE',
    transition_offset_ms int NOT NULL DEFAULT 0 COMMENT '句间衔接偏移毫秒（负值为抢白叠音）',
    source_audio_media_id varchar(64) NULL COMMENT '原始配音托管媒体编号',
    processed_audio_media_id varchar(64) NULL COMMENT '声学处理后托管音频编号',
    measured_rms_db decimal(6,2) NULL COMMENT '实测RMS响度dBFS',
    measured_dynamic_range_db decimal(6,2) NULL COMMENT '实测Peak-to-RMS动态范围dB',
    prosody_gate_passed tinyint NOT NULL DEFAULT 0 COMMENT '音画情绪能量门禁：1通过 0未通过',
    mismatch_diagnosis text NULL COMMENT '情绪错位诊断与调参处方',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_vocal_acting_shot_line (project_id, shot_id, line_index),
    KEY idx_vocal_acting_project_ep (project_id, episode_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='可执行对白表演谱';

CREATE TABLE afv_scene_acoustic_rig (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    scene_id bigint NOT NULL COMMENT '所属场次编号',
    space_preset varchar(32) NOT NULL DEFAULT 'DRY_STUDIO' COMMENT '声学空间预设',
    reverb_wet_ratio decimal(4,3) NOT NULL DEFAULT 0.000 COMMENT '混响干湿比 0-1',
    highpass_hz int NOT NULL DEFAULT 80 COMMENT '高通滤波频率Hz',
    lowpass_hz int NOT NULL DEFAULT 16000 COMMENT '低通滤波频率Hz',
    distance_attenuation_db decimal(5,2) NOT NULL DEFAULT 0.00 COMMENT '距离衰减dB',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_scene_acoustic_rig (project_id, scene_id),
    KEY idx_scene_acoustic_project (project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='场次声学空间配置';

CREATE TABLE afv_table_read_session (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '主键编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    episode_id bigint NOT NULL COMMENT '所属分集编号',
    rendered_audio_media_id varchar(64) NULL COMMENT '整集Table Read混音音轨托管媒体编号',
    rendered_video_media_id varchar(64) NULL COMMENT '可选轻量预览MP4托管媒体编号',
    total_duration_ms int NOT NULL DEFAULT 0 COMMENT '总时长毫秒',
    line_count int NOT NULL DEFAULT 0 COMMENT '对白条目数',
    overlap_interrupt_count int NOT NULL DEFAULT 0 COMMENT '抢白叠音接力数',
    emotion_mismatch_count int NOT NULL DEFAULT 0 COMMENT '情绪能量错位数',
    gate_passed tinyint NOT NULL DEFAULT 0 COMMENT '整体节奏与情绪门禁：1通过 0未通过',
    human_approved tinyint NOT NULL DEFAULT 0 COMMENT '人类总导演审批锁定：1已锁定 0未锁定',
    approved_by bigint NULL COMMENT '审批人编号',
    approved_note text NULL COMMENT '审批意见',
    approved_at datetime NULL COMMENT '审批时间',
    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_table_read_episode (project_id, episode_id),
    KEY idx_table_read_project (project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='整集对白围读Table Read会话';
