package com.stonewu.fusion.entity.supervision.kernel;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

@Data
@TableName("afv_mcp_media_chunk")
public class McpMediaChunk {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String transferId;
    private Integer chunkIndex;
    private byte[] payload;
}
