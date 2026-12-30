package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("afv_episode_budget_bucket")
public class EpisodeBudgetBucket {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer episodeNumber;
    private Integer allocatedUnits;
    private Integer consumedUnits;
}
