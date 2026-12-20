ALTER TABLE afv_ed_artifact
    ADD COLUMN duration_ms INT NULL COMMENT '动作参考视频的实测时长（毫秒）',
    ADD COLUMN frame_count INT NULL COMMENT '动作参考视频的解码帧数';
