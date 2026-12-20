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
@TableName("afv_ed_revision")
public class EditorRevision {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String docId;
    private Integer rev;
    private String snapshotJson;
    private String payloadId;
    private Long authorId;
    private LocalDateTime createdAt;
}
