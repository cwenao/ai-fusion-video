package com.stonewu.fusion.entity.supervision.kernel;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("afv_mcp_media_transfer")
public class McpMediaTransfer {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String principalKey;
    private String transferId;
    private String requestId;
    private String fileName;
    private String mimeType;
    private Long totalBytes;
    private String sha256;
    private LocalDateTime expiresAt;
    private String mediaResourceId;
}
