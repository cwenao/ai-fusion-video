package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("afv_render_segment_cache")
public class RenderSegment {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long shotId;
    private String videoHash;
    private String audioHash;
    private String subtitleHash;
    private String renderProfileHash;
    private String mediaId;
    private String contentHash;
}
