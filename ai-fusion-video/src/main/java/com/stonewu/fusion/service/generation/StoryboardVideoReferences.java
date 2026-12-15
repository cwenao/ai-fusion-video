package com.stonewu.fusion.service.generation;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService.VideoModelCapability;
import com.stonewu.fusion.service.generation.StoryboardVideoPrompt.Origin;
import com.stonewu.fusion.service.generation.StoryboardVideoPrompt.Picture;
import com.stonewu.fusion.service.project.ProjectArtStyleInfo;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import com.stonewu.fusion.service.storyboard.StoryboardAssetReferences;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class StoryboardVideoReferences {
    private final StoryboardAssetReferences assets;
    private final ProjectMapper projects;
    private final ProjectArtStyleInfo artStyles;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Inputs resolve(ResourceSnapshot shot, CanvasActor actor, VideoModelCapability model,
                           boolean exclusiveInputModes, String prompt) {
        var data = shot.data();
        String first = model.supportsFirstFrame() ? assets.mediaSource(data.path("firstFrameImageUrl").textValue()) : null;
        String last = first != null && model.supportsLastFrame()
                ? assets.mediaSource(data.path("lastFrameImageUrl").textValue()) : null;
        boolean include = model.supportsReferenceImages() && (first == null || !exclusiveInputModes);
        var pictures = include ? pictures(shot, actor, false) : List.<Picture>of();
        return new Inputs(prompt, first, last, orderedUrls(prompt, pictures, model.comfyuiH3References()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Draft draft(ResourceSnapshot shot, CanvasActor actor) {
        var prompt = shot.data().path("videoPrompt").textValue();
        var pictures = pictures(shot, actor, true);
        return new Draft(shot.data(), orderedUrls(prompt, pictures, false), orderedUrls(prompt, pictures, true));
    }

    private List<String> orderedUrls(String prompt, List<Picture> pictures, boolean h3) {
        // H3 画布示例先放场景，再按绑定顺序放人物。明确图号在此基础上优先占位。
        var base = h3 ? pictures.stream().sorted(Comparator.comparing(Picture::origin)).toList() : pictures;
        return StoryboardVideoPrompt.order(prompt, base).stream().map(Picture::url).toList();
    }

    private List<Picture> pictures(ResourceSnapshot shot, CanvasActor actor, boolean editing) {
        var data = shot.data();
        long projectId = shot.header().projectId();
        var bindings = assets.resolve(data, projectId, actor, new HashMap<>());
        var project = projects.selectById(projectId);
        if (project == null) {
            throw new BusinessException(404, "镜头所属项目已删除");
        }
        String styleImage = artStyles.describe(project).getStr("referenceImageUrl");
        List<Picture> pictures = new ArrayList<>();
        if (styleImage != null) {
            pictures.add(new Picture(styleImage, "画面风格", "画风", Origin.STYLE));
        }
        for (var item : bindings.ordered()) {
            long itemId = item.path("assetItemId").asLong();
            if (item.path("unavailable").asBoolean()) {
                throw new BusinessException(400, "镜头关联子资产 #" + itemId + " 已失效，请检查镜头绑定");
            }
            String source = item.path("imageUrl").textValue();
            if (editing) {
                String mode = item.path("properties").path("sourceGenerationMode").asText();
                String type = item.path("itemType").asText();
                if ("video".equals(mode) || "audio".equals(mode) || "generated_video".equals(type)
                        || "generated_audio".equals(type) || source == null || source.isBlank()) {
                    continue;
                }
                source = source.strip();
            } else {
                source = assets.mediaSource(source);
            }
            if (source == null) {
                throw new BusinessException(400, "镜头关联子资产 #" + itemId + " 没有可用参考图");
            }
            var origin = Origin.valueOf(item.path("assetType").textValue().toUpperCase(Locale.ROOT));
            pictures.add(new Picture(source, item.path("assetName").textValue(), item.path("name").textValue(), origin));
        }
        if (editing) {
            addShotImages(data, pictures);
        }
        return pictures;
    }

    private void addShotImages(ObjectNode data, List<Picture> pictures) {
        // 首尾帧单独展示。保留每个绑定的图位，仅对另行带入的镜头图按地址去重。
        Set<String> used = new HashSet<>();
        used.add(data.path("firstFrameImageUrl").textValue());
        used.add(data.path("lastFrameImageUrl").textValue());
        pictures.removeIf(picture -> used.contains(picture.url()));
        for (var picture : pictures) {
            used.add(picture.url());
        }
        for (String field : List.of("referenceImageUrl", "imageUrl")) {
            String url = data.path(field).textValue();
            if (url != null && !url.isBlank() && used.add(url.strip())) {
                pictures.add(new Picture(url.strip(), null, null, Origin.SHOT));
            }
        }
    }

    public record Draft(ObjectNode shot, List<String> referenceImages, List<String> h3ReferenceImages) {
    }

    public record Inputs(String prompt, String first, String last, List<String> references) {
    }
}
