package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_multimodal_recheck_history")
public class MultimodalRecheckHistory {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String targetKind;
    private Long targetId;
    private String mediaDigest;
    private Integer lineIdx;
    private String checkItem;
    private String evalVersion;
    private String funnelStage;
    private String modality;
    private String applicability;
    private String evidenceGrade;
    private String verdict;
    private String missingChecksJson;
    private String evidencePayloadJson;
    private LocalDateTime createdAt;
}
