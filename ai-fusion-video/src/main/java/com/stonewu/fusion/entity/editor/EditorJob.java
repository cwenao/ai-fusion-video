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
@TableName("afv_ed_job")
public class EditorJob {
    @TableId(type = IdType.INPUT)
    private String id;
    private Long projectId;
    private String docId;
    private Integer inputRev;
    private Long actorId;
    private Long teamId;
    private Integer projectEpoch;
    private String stateCode;
    private Integer stateVer;
    private LocalDateTime leaseUntil;
    private Integer leaseEpoch;
    private String resultId;
    private LocalDateTime createdAt;
}
