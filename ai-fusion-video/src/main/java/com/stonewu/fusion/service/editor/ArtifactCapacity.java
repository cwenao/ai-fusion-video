package com.stonewu.fusion.service.editor;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.editor.EditorArtifact;
import com.stonewu.fusion.entity.editor.EditorPart;
import com.stonewu.fusion.mapper.editor.EditorArtifactMapper;
import com.stonewu.fusion.mapper.editor.EditorPartMapper;
import com.stonewu.fusion.mapper.editor.EditorArtifactMapper.Candidate;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.PROJECT;
import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;
import static com.stonewu.fusion.service.editor.EditorProtocol.now;

@Component
@RequiredArgsConstructor
public class ArtifactCapacity {
    private final EditorArtifactMapper artifacts;
    private final EditorPartMapper parts;
    private final ResourceReadRepository resources;

    @Value("${app.editor.project-bytes:5368709120}")
    private long limit;
    @Value("${app.editor.concurrent-uploads:128}")
    private int uploads;

    public record Usage(long bytes, int pending, long byteLimit, int uploadLimit) {
    }

    Usage usage(long project) {
        var row = artifacts.usage(project);
        return new Usage(row.bytes(), row.pending(), limit, uploads);
    }

    // 分片申请按完整声明长度占用额度，封存时不重复记账。项目锁也覆盖拉片和初始工程。
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(long project, int bytes, boolean staging) {
        var current = usage(project);
        if (current.bytes() > limit - bytes) {
            throw conflict("工程存储空间不足，请联系项目管理员");
        }
        if (staging && current.pending() >= uploads) {
            throw conflict("同时上传的文件过多，请稍后重试");
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int expire(long project, LocalDateTime cutoff) {
        resources.require(PROJECT, project, true);
        var rows = artifacts.selectList(Wrappers.<EditorArtifact>lambdaQuery().select(EditorArtifact::getId)
                .eq(EditorArtifact::getProjectId, project).eq(EditorArtifact::getReady, false)
                .lt(EditorArtifact::getCreatedAt, cutoff).orderByAsc(EditorArtifact::getCreatedAt).last("LIMIT 128"));
        return remove(project, rows.stream().map(EditorArtifact::getId).toList());
    }

    // 与提交、首次绑定、分支和授权使用相同项目锁，文件核对期间新增引用或工程换版均跳过。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int release(long project, LocalDateTime cutoff, Set<Candidate> checked) {
        resources.require(PROJECT, project, true);
        var ids = checked.stream().map(Candidate::id).toList();
        var current = artifacts.unbound(project, cutoff, now(), null, ids);
        return remove(project, current.stream().filter(checked::contains).map(Candidate::id).toList());
    }

    private int remove(long project, List<String> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        parts.delete(Wrappers.<EditorPart>lambdaQuery().eq(EditorPart::getProjectId, project).in(EditorPart::getObjectId, ids));
        return artifacts.deleteByIds(ids);
    }
}
