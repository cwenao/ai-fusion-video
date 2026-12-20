package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.mapper.resource.ResourceReadMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaAccessPolicy;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.production.Artwork;
import com.stonewu.fusion.service.storyboard.ShotVideoState;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class EditorPayloads {
    private final EditorAccess access;
    private final WritingRevisions writing;
    private final ResourceReadRepository resources;
    private final ResourceReadMapper reader;
    private final MediaResourceRepository media;
    private final MediaAccessPolicy mediaAccess;
    private final CanvasJson json;
    private final ObjectMapper strict = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public record Seed(List<Ref> refs, List<Source> sources, ObjectNode content) {
    }

    public Seed seed(Scope s, Ref ref) {
        var subject = access.subject(s, ref);
        if (ref.kind().equals("scriptScene")) {
            return new Seed(List.of(ref), List.of(), writing.seed(subject));
        }
        if (ref.kind().equals("assetItem")) {
            String url = subject.path("imageUrl").textValue();
            if (!MediaReference.managed(url)) {
                throw invalid("请先绑定托管图片");
            }
            var file = media.get(MediaReference.id(url), false).resource();
            mediaAccess.ready(file, s.actor());
            var asset = resources.require(ASSET, subject.required("assetId").longValue(), false);
            if (!Objects.equals(file.projectId(), s.project()) || !Objects.equals(asset.projectId(), s.project())) {
                throw denied();
            }
            var facts = file.content();
            if (!Set.of("image/png", "image/jpeg").contains(facts.mimeType())
                    || facts.width() > 4096 || facts.height() > 4096) {
                throw invalid("请选择边长不超过 4096 像素的 PNG 或 JPEG 图片");
            }
            var parent = new Ref("asset", Long.toString(asset.resourceId()), asset.version());
            var crop = Map.of("x", 0, "y", 0, "w", facts.width(), "h", facts.height());
            var draft = json.object(Map.of("schema", 1, "width", facts.width(), "height", facts.height(),
                    "crop", crop, "layers", List.of()));
            return new Seed(List.of(ref, parent), List.of(new Source(file.id(), file.version(), facts.contentHash())), draft);
        }
        if (ref.kind().equals("shot")) {
            String video = subject.path(ShotVideoState.videoField(subject)).textValue();
            if (!MediaReference.managed(video)) {
                throw conflict("请先为镜头绑定托管视频");
            }
            var source = media.get(MediaReference.id(video), false).resource();
            mediaAccess.ready(source, s.actor());
            if (!Objects.equals(source.projectId(), s.project())) {
                throw denied();
            }
            return new Seed(List.of(ref), List.of(new Source(source.id(), source.version(), source.content().contentHash())),
                    json.object(Map.of("schema", 1, "marks", List.of())));
        }
        var items = resources.rows(reader.storyboardChildData(SHOT, STORYBOARD_SCENE, ref.number()));
        if (items.isEmpty() || items.size() > 499) {
            throw invalid("请选择含 1 至 499 个镜头的场次");
        }
        var refs = new ArrayList<Ref>();
        refs.add(ref);
        var content = json.object(Map.of("schema", 1));
        var shots = content.putArray("shots");
        var positions = content.putObject("positions");
        var windows = content.putArray("sourceWindows");
        int start = 0;
        for (var item : items) {
            var shot = new Ref("shot", item.required("id").asText(), item.required("version").intValue());
            if (item.path("storyboardId").longValue() != subject.required("storyboardId").longValue()) {
                throw denied();
            }
            refs.add(shot);
            int length = item.path("duration").decimalValue().movePointRight(3).intValueExact();
            if (length < 1 || start > Integer.MAX_VALUE - length) {
                throw invalid("请先完善镜头时长");
            }
            var row = shots.addObject();
            row.set("shot", json.object(shot));
            row.put("startMs", start).put("endMs", start + length).put("action", item.path("content").asText(""))
                    .put("cameraId", "cam_" + shot.id()).put("screenDirection", "neutral");
            positions.putObject(shot.id()).put("x", 0).put("z", 0).put("yaw", 0);
            windows.addObject().put("endMs", start + length).put("dialogue", item.path("dialogue").asText(""));
            start += length;
        }
        return new Seed(refs, List.of(), content);
    }

    public void checkSource(Scope s, Source source) {
        var resource = media.get(source.mediaId(), true).resource();
        mediaAccess.ready(resource, s.actor());
        if (!Objects.equals(resource.projectId(), s.project()) || resource.version() != source.version()
                || !source.sha256().equals(resource.content().contentHash())) {
            throw conflict("原片已更新，请核对素材版本");
        }
    }

    public void png(byte[] bytes) {
        var data = ByteBuffer.wrap(bytes);
        if (bytes.length < 33 || data.getLong() != 0x89504e470d0a1a0aL || data.getInt(12) != 0x49484452
                || data.getInt(16) < 1 || data.getInt(16) > 4096 || data.getInt(20) < 1 || data.getInt(20) > 4096) {
            throw invalid("请上传边长不超过 4096 像素的 PNG 图片");
        }
        try {
            if (ImageIO.read(new ByteArrayInputStream(bytes)) == null) {
                throw invalid("无法读取图片");
            }
        } catch (IOException error) {
            throw invalid("图片已损坏");
        }
    }

    public ObjectNode parse(byte[] bytes) {
        try {
            var node = strict.readValue(bytes, ObjectNode.class);
            if (node == null || !node.path("schema").equals(strict.getNodeFactory().numberNode(1))) {
                throw invalid("工程格式版本不受支持");
            }
            return node;
        } catch (IOException error) {
            throw invalid("工程文件格式无效");
        }
    }

    public void validate(ObjectNode draft, ObjectNode base, Snapshot snapshot, String timing) {
        if (snapshot.subject().kind().equals("scriptScene")) {
            writing.validate(draft, base);
            return;
        }
        if (snapshot.subject().kind().equals("assetItem")) {
            Artwork.validate(draft, base);
            return;
        }
        if (snapshot.subject().kind().equals("shot")) {
            var marks = draft.path("marks");
            if (draft.size() != 2 || !marks.isArray() || marks.size() > 500) {
                throw invalid("请核对拉片标记");
            }
            var duration = media.get(snapshot.media().getFirst().mediaId(), false).resource().content().durationMs();
            int last = -1;
            for (var mark : marks) {
                var time = mark.path("timeMs");
                if (mark.size() != 2 || !time.isInt() || time.intValue() <= last || duration == null
                        || time.intValue() >= duration || !text(mark.path("note"), 500)) {
                    throw invalid("请按原片时间顺序标记，避免重复或越界");
                }
                last = time.intValue();
            }
            return;
        }
        validatePrevis(draft, base, snapshot.baseRefs(), timing);
    }

    void validatePrevis(ObjectNode draft, ObjectNode base, List<Ref> refs, String timing) {
        var shots = draft.path("shots");
        var positions = draft.path("positions");
        if (!draft.path("sourceWindows").equals(base.path("sourceWindows"))) {
            throw invalid("请保留原分镜的对白和时间窗口");
        }
        int fields = 3 + (draft.has("truman") ? 1 : 0) + (draft.has("sourceWindows") ? 1 : 0)
                + (draft.has("coverage") ? 1 : 0);
        if (draft.size() != fields || !shots.isArray() || shots.size() != base.path("shots").size()
                || !positions.isObject() || positions.size() != shots.size()) {
            throw invalid("镜头数量与场次不符");
        }
        for (int i = 0; i < shots.size(); i++) {
            var shot = shots.path(i);
            var original = base.path("shots").path(i);
            if (!shot.isObject() || !text(shot.path("action"), 10000)) {
                throw invalid("请核对镜头动作");
            }
            var normalized = ((ObjectNode) shot).deepCopy().put("action", original.path("action").textValue());
            if (timing.equals("free")) {
                int start = i == 0 ? 0 : shots.path(i - 1).get("endMs").intValue();
                var end = shot.path("endMs");
                if (!shot.path("startMs").isInt() || shot.get("startMs").intValue() != start || !end.isInt()
                        || end.intValue() <= start || end.intValue() - start > 86400000 || end.intValue() % 10 != 0) {
                    throw invalid("自由试排须从零连续排布，每镜时长须为正且精确到百分之一秒");
                }
                normalized.set("startMs", original.get("startMs"));
                normalized.set("endMs", original.get("endMs"));
            }
            if (!normalized.equals(original)) {
                throw invalid("不能改变镜头、机位编号或锁时工程的计划时码");
            }
            var point = positions.path(refs.get(i + 1).id());
            var staging = point.get("staging");
            if (staging != null && (staging.size() != 2 + (staging.has("motion") ? 1 : 0) + (staging.has("light") ? 1 : 0)
                    || staging.has("motion") && !Set.of("WAVE", "TURN", "WALK").contains(staging.get("motion").asText())
                    || staging.has("light") && !Set.of("WARM", "COOL").contains(staging.get("light").asText())
                    || !staging.path("view").isInt()
                    || staging.path("view").intValue() < 0 || staging.path("view").intValue() > 11
                    || !staging.path("extras").isInt() || staging.path("extras").intValue() < 0
                    || staging.path("extras").intValue() > 8)) {
                throw invalid("请核对机位和群演人数");
            }
            if (point.size() != (staging == null ? 3 : 4) || !within(point.path("x"), 10) || !within(point.path("z"), 10)
                    || !within(point.path("yaw"), 180)) {
                throw invalid("人物位置或朝向超出场地范围");
            }
        }
        if (draft.has("coverage")) {
            DialogueCoverage.validate(draft, timing);
        }
    }

    private boolean within(JsonNode node, int limit) {
        return node.isNumber() && Math.abs(node.doubleValue()) <= limit;
    }

    public static boolean text(JsonNode node, int limit) {
        return node.isTextual() && node.textValue().length() <= limit
                && !node.textValue().matches("(?is).*(https?://|file:|data:|blob:|media://).*");
    }
}
