package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_screening_room_note")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScreeningRoomNoteEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private String screeningMediaId;
    private Long episodeTimecodeMs;
    private Long resolvedShotId;
    private Long shotRelativeMs;
    private String regionBoxJson;
    private String actionType;
    private String directorComment;
    private Long repairPrescriptionId;
    private Long tasteAnchorId;
    private LocalDateTime createdAt;
}
