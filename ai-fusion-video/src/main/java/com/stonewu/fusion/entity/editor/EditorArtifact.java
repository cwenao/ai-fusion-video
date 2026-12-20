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
@TableName("afv_ed_artifact")
public class EditorArtifact {
    @TableId(type = IdType.INPUT)
    private String id;
    private Long projectId;
    private String docId;
    private Long authorId;
    private String purpose;
    private String mime;
    private Integer byteCount;
    private Integer partCount;
    private Integer durationMs;
    private Integer frameCount;
    private String digest;
    private Boolean ready;
    private LocalDateTime createdAt;
}
