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
@TableName("afv_ed_receipt")
public class EditorReceipt {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long actorId;
    private Long teamId;
    private String requestKey;
    private String actionName;
    private String requestHash;
    private String requestJson;
    private String resultJson;
    private LocalDateTime createdAt;
}
