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
@TableName("afv_ed_document")
public class EditorDocument {
    @TableId(type = IdType.INPUT)
    private String id;
    private Long projectId;
    private String editorId;
    private String editorVersion;
    private String subjectKind;
    private Long subjectId;
    private Integer subjectVersion;
    private Long authorId;
    private Integer headRev;
    private String originDoc;
    private Boolean privateDraft;
    private String timingMode;
    private Integer originRev;
    private LocalDateTime updatedAt;
}
