ALTER TABLE afv_project ADD COLUMN health_review_required tinyint NULL COMMENT '命中功效文本后持续要求大健康合规复签';

ALTER TABLE afv_media_resource
    ADD COLUMN motion_detected tinyint NULL COMMENT '解码采样确认画面非纯色且有运动',
    ADD COLUMN audible tinyint NULL COMMENT '解码确认音轨非静音';

ALTER TABLE afv_mastered_episode_job
    MODIFY COLUMN mastered_video_media_id varchar(64) NULL COMMENT '完成后登记的托管母版编号',
    ADD COLUMN status varchar(32) NULL COMMENT '母版渲染状态',
    ADD COLUMN error_message varchar(128) NULL COMMENT '渲染失败原因代码',
    ADD COLUMN request_json longtext NULL COMMENT '可恢复渲染参数与签署摘要',
    ADD COLUMN lease_until datetime(6) NULL COMMENT '渲染租约截止时间',
    ADD COLUMN render_attempt_id char(36) NULL COMMENT '渲染执行编号',
    ADD INDEX idx_master_recover (status, lease_until);

ALTER TABLE afv_timeline_render_job
    ADD COLUMN request_json longtext NULL COMMENT '可恢复渲染参数与清单版本',
    ADD COLUMN lease_until datetime(6) NULL COMMENT '渲染租约截止时间',
    ADD COLUMN render_attempt_id char(36) NULL COMMENT '渲染执行编号',
    ADD INDEX idx_timeline_recover (status, lease_until);

CREATE TABLE afv_render_segment_cache (
    id bigint NOT NULL AUTO_INCREMENT COMMENT '缓存编号',
    project_id bigint NOT NULL COMMENT '所属项目编号',
    shot_id bigint NOT NULL COMMENT '镜头编号',
    video_hash char(64) NOT NULL COMMENT '原视频摘要',
    audio_hash char(64) NOT NULL COMMENT '原音轨摘要',
    subtitle_hash char(64) NOT NULL COMMENT '字幕与样式摘要',
    render_profile_hash char(64) NOT NULL COMMENT '渲染规格与帧数摘要',
    media_id varchar(64) NOT NULL COMMENT '标准段托管媒体编号',
    content_hash char(64) NOT NULL COMMENT '标准段文件摘要',
    PRIMARY KEY (id),
    UNIQUE KEY uk_render_segment (shot_id, video_hash, audio_hash, subtitle_hash, render_profile_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='镜头级标准化中间段缓存';
