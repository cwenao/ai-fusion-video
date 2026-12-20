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
@TableName("afv_ed_part")
public class EditorPart {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String objectId;
    private Integer partNo;
    private String digest;
    private Integer byteCount;
}
