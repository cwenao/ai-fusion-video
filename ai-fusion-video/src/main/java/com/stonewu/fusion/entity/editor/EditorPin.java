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
@TableName("afv_ed_pin")
public class EditorPin {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String docId;
    private Integer rev;
    private Integer slotNo;
    private String mediaId;
    private Integer mediaVersion;
    private String digest;
}
