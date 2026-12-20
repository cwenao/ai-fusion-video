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
@TableName("afv_ed_proposal")
public class EditorProposal {
    @TableId(type = IdType.INPUT)
    private String id;
    private Long projectId;
    private String docId;
    private Integer rev;
    private String changeId;
    private String digest;
    private Long authorId;
    private String stateCode;
    private Integer stateVer;
    private String diffJson;
    private String signedDigest;
    private String reason;
    private String commandId;
}
