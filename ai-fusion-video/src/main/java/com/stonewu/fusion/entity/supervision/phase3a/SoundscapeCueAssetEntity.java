package com.stonewu.fusion.entity.supervision.phase3a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_soundscape_cue_asset")
public class SoundscapeCueAssetEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String cueCode;
    private String category;
    private String title;
    private String moodTagsJson;
    private Integer bpm;
    private Integer hitPointMs;
    private String audioMediaId;
    private Integer durationMs;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
