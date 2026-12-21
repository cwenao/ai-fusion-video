package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_aesthetic_memory")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AestheticMemoryEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String ruleType;
    private String title;
    private String content;
    private String defectTag;
    private String targetKind;
    private Long targetId;
    private String mediaUrl;
    private String source;
    private Integer hitCount;
    private Integer active;
    private Long createdBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
