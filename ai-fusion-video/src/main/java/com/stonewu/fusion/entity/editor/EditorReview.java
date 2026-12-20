package com.stonewu.fusion.entity.editor;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_ed_review")
public class EditorReview {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long subjectId;
    private String stageCode;
    private Integer consecutive;
    private Integer stateVer;
}
