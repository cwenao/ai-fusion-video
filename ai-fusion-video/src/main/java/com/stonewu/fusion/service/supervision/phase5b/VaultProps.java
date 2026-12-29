package com.stonewu.fusion.service.supervision.phase5b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.UnaryOperator;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.denied;

@Component
@RequiredArgsConstructor
class VaultProps {
    private final AssetMapper assets;
    private final AssetItemMapper items;
    private final CanvasJson json;
    private final Phase2bOwnershipValidator ownership;
    private final ArtifactProvenance provenance;

    record Part(String type, String name, String image, String thumbnail, String properties,
                int sortOrder, int sourceType, String prompt) {
    }

    record Prop(String type, String name, String description, String cover, String properties,
                String tags, int sourceType, String prompt, List<Part> parts) {
    }

    List<Prop> capture(long project, String ids, boolean legacy) {
        if (ids == null) {
            return List.of();
        }
        var result = new ArrayList<Prop>();
        for (long id : Arrays.stream(json.read(ids, Long[].class)).distinct().toList()) {
            var asset = assets.selectOne(Wrappers.<Asset>lambdaQuery()
                    .eq(Asset::getProjectId, project).eq(Asset::getId, id));
            if (asset == null) {
                if (legacy) {
                    continue;
                }
                throw denied();
            }
            var parts = items.selectList(Wrappers.<AssetItem>lambdaQuery().eq(AssetItem::getAssetId, id)
                    .orderByAsc(AssetItem::getSortOrder, AssetItem::getId)).stream()
                    .map(part -> new Part(part.getItemType(), part.getName(), part.getImageUrl(), part.getThumbnailUrl(),
                            part.getProperties(), part.getSortOrder(), part.getSourceType(), part.getAiPrompt())).toList();
            result.add(new Prop(asset.getType(), asset.getName(), asset.getDescription(), asset.getCoverUrl(),
                    asset.getProperties(), asset.getTags(), asset.getSourceType(), asset.getAiPrompt(), parts));
        }
        return mapMedia(result, ref -> {
            if (MediaReference.managed(ref)) {
                ownership.validateOptionalMediaReference(project, MediaReference.id(ref), null);
                provenance.requireFinal(ref);
            }
            return ref;
        });
    }

    // 仅旧金库条目缺少 props 字段。新条目即便列表为空也以晋升时的快照为准。
    List<Prop> prepare(long project, VaultSnapshots.CharacterLook look, StudioMediaCopies.Batch copies) {
        var props = look.props() == null ? capture(project, look.variant().getPropAssetIdsJson(), true) : look.props();
        return mapMedia(props, ref -> MediaReference.managed(ref) ? MediaReference.of(copies.copy(ref)) : ref);
    }

    private List<Prop> mapMedia(List<Prop> props, UnaryOperator<String> media) {
        return props.stream().map(prop -> new Prop(prop.type(), prop.name(), prop.description(), media.apply(prop.cover()),
                properties(prop.properties(), media), prop.tags(), prop.sourceType(), prop.prompt(),
                prop.parts().stream().map(part -> new Part(part.type(), part.name(), media.apply(part.image()),
                        media.apply(part.thumbnail()), properties(part.properties(), media), part.sortOrder(),
                        part.sourceType(), part.prompt())).toList())).toList();
    }

    private String properties(String raw, UnaryOperator<String> media) {
        if (raw == null) {
            return null;
        }
        var properties = json.read(raw, ObjectNode.class);
        for (String key : List.of("sourceMediaUrl", "videoUrl", "audioUrl", "thumbnailUrl")) {
            if (properties.hasNonNull(key)) {
                properties.put(key, media.apply(properties.get(key).asText()));
            }
        }
        return json.write(properties);
    }

    String insert(long project, Phase5bOwnershipHelper.StudioOwner owner, long creator, List<Prop> props) {
        var ids = new ArrayList<Long>();
        for (var prop : props) {
            var asset = Asset.builder().projectId(project).userId(creator).ownerType(owner.ownerType())
                    .ownerId(owner.ownerId()).type(prop.type()).name(prop.name()).description(prop.description())
                    .coverUrl(prop.cover()).properties(prop.properties()).tags(prop.tags())
                    .sourceType(prop.sourceType()).aiPrompt(prop.prompt()).build();
            assets.insert(asset);
            ids.add(asset.getId());
            for (var part : prop.parts()) {
                items.insert(AssetItem.builder().assetId(asset.getId()).itemType(part.type()).name(part.name())
                        .imageUrl(part.image()).thumbnailUrl(part.thumbnail()).properties(part.properties())
                        .sortOrder(part.sortOrder()).sourceType(part.sourceType()).aiPrompt(part.prompt()).build());
            }
        }
        return json.write(ids);
    }
}
