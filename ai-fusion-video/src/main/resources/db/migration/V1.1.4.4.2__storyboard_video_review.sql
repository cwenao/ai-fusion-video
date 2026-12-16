ALTER TABLE afv_storyboard_item
    ADD COLUMN video_review_status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING'
        COMMENT '视频审核状态：待审核、审核中、审核通过',
    ADD COLUMN video_locked BOOLEAN NOT NULL DEFAULT FALSE COMMENT '视频是否锁定',
    ADD CONSTRAINT ck_shot_video_review_status CHECK (video_review_status IN ('PENDING', 'IN_REVIEW', 'APPROVED')),
    ADD CONSTRAINT ck_shot_video_locked CHECK (video_locked IN (0, 1));
