package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_target_lineage")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TargetLineageEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String upstreamKind;
    private Long upstreamId;
    private String downstreamKind;
    private Long downstreamId;
    private String relationType;
    private LocalDateTime createTime;
}
