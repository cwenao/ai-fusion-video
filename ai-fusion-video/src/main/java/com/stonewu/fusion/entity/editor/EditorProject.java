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
@TableName("afv_ed_project")
public class EditorProject {
    @TableId(type = IdType.INPUT)
    private Long projectId;
    private String modeCode;
    private Integer epoch;
    private String releases;
    private Long actorId;
}
