package com.stonewu.fusion.entity.editor;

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
@TableName("afv_ed_event")
public class EditorEvent {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String subjectId;
    private Long privateActor;
    private String eventKind;
    private Integer stateVer;
    private LocalDateTime createdAt;
}
