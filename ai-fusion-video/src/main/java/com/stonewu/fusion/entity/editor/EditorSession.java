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
@TableName("afv_ed_session")
public class EditorSession {
    @TableId(type = IdType.INPUT)
    private String id;
    private Long projectId;
    private String docId;
    private Long actorId;
    private Long teamId;
    private String modeCode;
    private Integer epoch;
    private LocalDateTime expiresAt;
    private Boolean closed;
}
