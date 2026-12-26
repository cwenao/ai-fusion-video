package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.run.media.CanvasMediaInput;
import java.util.Set;
import java.util.Map;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ArtifactProvenance {
    private final MediaResourceMapper media;

    /** 绑定记录忠实保留旧行的空用途。作为晋级或复制依据时必须使用严格读取。 */
    public String recordedPurpose(String id) {
        var row = media.selectById(id);
        if (row == null || !"READY".equals(row.getState())) {
            throw SupervisionException.notFound("素材不存在或已不可用");
        }
        return row.getPurpose();
    }

    public String purpose(String id) {
        String purpose = recordedPurpose(id);
        if (purpose == null) {
            throw new SupervisionException(409, "ARTIFACT_PURPOSE_UNKNOWN", "素材用途未核实，请重新登记来源", Map.of());
        }
        return purpose;
    }

    /** 非晋级派生必须原样继承已知用途，不能把未知素材当成原件。 */
    public ArtifactPurpose inheritedPurpose(String id) {
        try {
            return ArtifactPurpose.valueOf(purpose(id));
        } catch (IllegalArgumentException invalid) {
            throw SupervisionException.invalid("素材用途无效，请重新核查来源");
        }
    }

    public void requireFinal(String source) {
        if (source == null || source.isBlank()) {
            return;
        }
        String id = MediaReference.managed(source) ? MediaReference.id(source) : source;
        sourcePurpose(id);
    }

    public ArtifactPurpose sourcePurpose(String id) {
        var purpose = inheritedPurpose(id);
        if (purpose != ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT && purpose != ArtifactPurpose.ORIGINAL_SOURCE) {
            throw new SupervisionException(409, "ARTIFACT_PURPOSE_MISMATCH", "请选择正式开拍的成片素材", Map.of());
        }
        return purpose;
    }

    // 画布的分集端口保存的是镜头快照，必须展开后逐镜检查。个人画布产物不能直接用于项目成片。
    public ArtifactPurpose canvasOutput(Long project, CanvasMediaInput input, CanvasJson json) {
        if (project == null) {
            return ArtifactPurpose.STANDALONE;
        }
        switch (input.operation()) {
            case IMAGE_TRANSFORM, FRAME_EXTRACT -> {
                return ArtifactPurpose.PRE_PRODUCTION_GUIDE;
            }
            case VIDEO_COMPOSE -> input.clips(json).forEach(clip -> requireFinal(clip.mediaId()));
            case AUDIO_MIX, MUSIC_GENERATION, SFX_GENERATION ->
                    input.inputs().all().forEach(value -> requireFinal(value.mediaId()));
            default -> throw SupervisionException.invalid("画布操作不能生成成片");
        }
        return ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT;
    }

    public void verifyReference(String source) {
        if (source != null && (MediaReference.managed(source.strip())
                || source.strip().matches("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}"))) {
            requireFinal(source.strip());
        }
    }

    public void verifyColumns(Map<String, Object> values) {
        for (var entry : values.entrySet()) {
            if (Set.of("video_url", "generated_video_url", "composed_video_url", "bgm_audio_url",
                    "bgm_sfx_audio_url").contains(entry.getKey()) && entry.getValue() instanceof String source) {
                verifyReference(source);
            }
        }
    }
}
