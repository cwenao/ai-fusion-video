package com.stonewu.fusion.service.supervision;

import java.util.Set;
import java.util.Map;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ArtifactProvenance {
    private final MediaResourceMapper media;

    public void mark(String id, ArtifactPurpose purpose) {
        int changed = media.update(null, Wrappers.<MediaResourceEntity>lambdaUpdate()
                .eq(MediaResourceEntity::getId, id).isNull(MediaResourceEntity::getPurpose)
                .set(MediaResourceEntity::getPurpose, purpose.name()));
        if (changed == 0 && !purpose.name().equals(media.selectById(id).getPurpose())) {
            throw SupervisionException.invalid("不能更改已登记的素材用途");
        }
    }

    public String purpose(String id) {
        return media.selectById(id).getPurpose();
    }

    public void requireFinal(String source) {
        if (source == null || source.isBlank()) {
            return;
        }
        var row = media.selectById(MediaReference.managed(source) ? MediaReference.id(source) : source);
        if (row != null && row.getPurpose() != null
                && !ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name().equals(row.getPurpose())) {
            throw new SupervisionException(409, "ARTIFACT_PURPOSE_MISMATCH", "请选择正式开拍的成片素材", Map.of());
        }
    }

    public void verifyColumns(Map<String, Object> values) {
        for (var entry : values.entrySet()) {
            if (Set.of("video_url", "generated_video_url", "composed_video_url", "bgm_audio_url",
                    "bgm_sfx_audio_url").contains(entry.getKey()) && entry.getValue() instanceof String source) {
                requireFinal(source);
            }
        }
    }
}
