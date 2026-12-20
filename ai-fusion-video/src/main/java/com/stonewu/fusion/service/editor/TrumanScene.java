package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

/** Toonflow trumanMap SceneDocument v1。只读取视口和编辑字段，其他数据保留在原始文件。 */
final class TrumanScene {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Set<String> FORMATS = Set.of("16:9", "9:16", "4:3", "2.39:1", "1.85:1");
    private static final Set<String> SHAPES = Set.of("box", "cuboid", "sphere", "cylinder", "cone", "frustum",
            "torus", "plane", "disc", "pyramid", "capsule", "person", "seatedPerson", "kneelingPerson",
            "riggedPerson", "backdrop");

    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(96).build());
    }

    private TrumanScene() {
    }

    static ObjectNode parse(byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0) {
                throw invalid("请使用 UTF-8 编码的场景或模型文件");
            }
        }
        try {
            var value = JSON.readValue(bytes, ObjectNode.class);
            if (value != null) {
                return value;
            }
        } catch (IOException error) {
            throw invalid("场景或模型文件格式错误，请核对原件");
        }
        throw invalid("场景或模型内容为空");
    }

    private static void require(boolean value) {
        if (!value) {
            throw invalid("请核对 Toonflow 场景中的物体、机位和画幅");
        }
    }

    private static boolean number(JsonNode value, double min, double max) {
        return value.isNumber() && value.asDouble() >= min && value.asDouble() <= max;
    }

    private static void vector(JsonNode value, boolean scale) {
        for (String axis : List.of("x", "y", "z")) {
            require(number(value.path(axis), scale ? 0.001 : -10000, scale ? 1000 : 10000));
        }
    }

    private static void identity(JsonNode item, Set<String> ids) {
        identifier(item.path("name"));
        require(ids.add(identifier(item.path("id"))));
    }

    private static String identifier(JsonNode value) {
        String id = value.textValue();
        require(id != null && !id.isBlank() && id.length() <= 160);
        return id.strip();
    }

    static void movement(JsonNode shot) {
        var path = shot.path("path");
        require(path.isMissingNode() || path.isArray() && path.size() >= 2 && path.size() <= 256);
        for (var point : path) {
            vector(point, false);
        }
        if (shot.has("aimEnd")) {
            vector(shot.get("aimEnd"), false);
        }
        if (shot.has("easing")) {
            String easing = shot.get("easing").asText();
            require("linear".equals(easing) || "smooth".equals(easing));
        }
        require(!shot.has("shake") || number(shot.get("shake"), 0, 1));
        require(!shot.has("shakeRate") || number(shot.get("shakeRate"), 0.25, 4));
        if (shot.has("note")) {
            String note = shot.get("note").textValue();
            require(note != null && !note.isBlank() && note.length() <= 500);
        }
        var keys = shot.path("keys");
        require(keys.isMissingNode() || keys.isArray() && keys.size() <= 64);
        for (var key : keys) {
            identifier(key.path("id"));
            require(number(key.path("at"), 0, 1) && number(key.path("focal"), 12, 200));
            for (String axis : List.of("pan", "tilt", "roll")) {
                require(number(key.path(axis), -1440, 1440));
            }
        }
    }

    static void framing(JsonNode frame) {
        var position = frame.path("position");
        var target = frame.path("target");
        vector(position, false);
        vector(target, false);
        double distance = 0;
        for (String axis : List.of("x", "y", "z")) {
            distance += Math.pow(position.get(axis).doubleValue() - target.get(axis).doubleValue(), 2);
        }
        require(distance > 1E-12 && number(frame.path("focalLength"), 12, 200)
                && (!frame.has("roll") || number(frame.path("roll"), -180, 180)));
    }

    private static String modelPath(JsonNode asset) {
        String path = asset.path("path").asText("");
        if (path.length() > 1024 || !path.startsWith("assets/") || !path.toLowerCase(Locale.ROOT).endsWith(".glb")
                || !Normalizer.isNormalized(path, Normalizer.Form.NFC)) {
            throw invalid("请使用 assets 目录下的本地 GLB 模型");
        }
        for (var part : path.split("/")) {
            if (part.isBlank() || part.endsWith(".") || part.endsWith(" ") || part.matches(".*[\\\\<>:\"|?*%\\p{Cntrl}].*")
                    || part.chars().anyMatch(Character::isISOControl)) {
                throw invalid("模型路径无效，请核对 assets 目录");
            }
        }
        return path;
    }

    static ObjectNode inspect(byte[] data) {
        var scene = parse(data);
        if (!scene.path("version").isInt() || scene.get("version").intValue() != 1) {
            throw invalid("仅支持 Toonflow 第 1 版场景");
        }
        var objects = scene.path("objects");
        var cameras = scene.path("cameras");
        var view = scene.path("view");
        vector(view.path("position"), false);
        vector(view.path("target"), false);
        require(!view.has("fov") || number(view.get("fov"), 10, 120));
        require(objects.isArray() && objects.size() <= 500 && scene.path("gridVisible").isBoolean()
                && (!scene.has("film") || scene.get("film").isObject())
                && (!scene.path("film").has("format") || FORMATS.contains(scene.at("/film/format").asText()))
                && (cameras.isMissingNode() || cameras.isArray() && cameras.size() <= 24));
        var lighting = scene.at("/weather/lighting");
        require(lighting.isMissingNode() || lighting.isObject());
        require(!lighting.has("ambientIntensity") || number(lighting.get("ambientIntensity"), 0, 3));
        require(!lighting.has("sunIntensity") || number(lighting.get("sunIntensity"), 0, 10));
        require(!lighting.has("sunAzimuth") || number(lighting.get("sunAzimuth"), 0, 360));
        require(!lighting.has("sunElevation") || number(lighting.get("sunElevation"), 0, 90));
        for (String color : List.of("sunColor", "ambientColor")) {
            require(!lighting.has(color) || lighting.get(color).asText().matches("#[a-fA-F0-9]{6}"));
        }
        Set<String> ids = new HashSet<>();
        var paths = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (var item : objects) {
            identity(item, ids);
            vector(item.path("position"), false);
            vector(item.path("rotation"), false);
            vector(item.path("scale"), true);
            require(item.path("color").asText().matches("#[a-fA-F0-9]{6}") && item.path("visible").isBoolean());
            var asset = item.path("asset");
            if (asset.has("url") || asset.has("kiln") || asset.has("model") || asset.has("recipe") || asset.has("blueprint")) {
                throw invalid("请先将在线模型或生成配方转换为独立的本地 GLB");
            }
            if (asset.path("kind").asText().equals("model")) {
                var path = modelPath(asset);
                require(!asset.has("normalize") || asset.get("normalize").isBoolean());
                String previous = paths.put(path, path);
                require(previous == null || previous.equals(path));
                if (asset.has("contentTransform")) {
                    vector(asset.at("/contentTransform/offset"), false);
                    require(number(asset.at("/contentTransform/scale"), 0.001, 1000));
                }
            } else {
                require(asset.path("kind").asText().equals("primitive") && !asset.has("path")
                        && SHAPES.contains(asset.path("shape").asText()));
            }
        }
        require(paths.size() <= 16);
        ids.clear();
        for (var camera : cameras) {
            identity(camera, ids);
            framing(camera.path("frame"));
            var shots = camera.path("shots");
            require(shots.isMissingNode() || shots.isArray() && shots.size() <= 64);
            double last = 0;
            Set<String> shotIds = new HashSet<>();
            for (var shot : shots) {
                require(shotIds.add(identifier(shot.path("id"))));
                framing(shot.path("frame"));
                movement(shot);
                require(number(shot.path("start"), Math.max(0, last - 0.000001), 86400)
                        && number(shot.path("end"), shot.get("start").asDouble() + 0.199999, 86400));
                last = shot.get("end").asDouble();
            }
        }
        return scene;
    }

    // 导入原件的机位和分段顺序不可替换。只在当前修订内关联正式镜号，不能反写原件。
    static void links(JsonNode scene, JsonNode links, JsonNode shots) {
        if (links.isMissingNode()) {
            return;
        }
        if (!links.isArray() || links.size() > shots.size()) {
            throw invalid("请核对机位与分镜的对应关系");
        }
        Map<String, Integer> durations = new HashMap<>();
        for (var shot : shots) {
            durations.put(shot.at("/shot/id").textValue(), shot.path("endMs").intValue() - shot.path("startMs").intValue());
        }
        Set<String> assigned = new HashSet<>();
        for (var link : links) {
            var camera = link.path("camera");
            var take = link.path("shot");
            var duration = durations.remove(link.path("shotId").textValue());
            if (link.size() != 3 || duration == null || !camera.isInt() || !take.isInt()
                    || !assigned.add(camera.intValue() + "/" + take.intValue())) {
                throw invalid("每个分镜与镜头段只能绑定一次");
            }
            var item = scene.path("cameras").path(camera.intValue()).path("shots").path(take.intValue());
            if (item.isMissingNode() || duration != Math.round(1000 * (item.get("end").doubleValue() - item.get("start").doubleValue()))) {
                throw invalid("请选择与分镜时长一致的镜头段");
            }
        }
    }

    static Map<String, String> changes(JsonNode scene, JsonNode edits) {
        if (!edits.isArray() || edits.size() > 1524) {
            throw invalid("请核对场景调整项");
        }
        Map<String, String> result = new HashMap<>();
        for (var edit : edits) {
            String axis = edit.path("axis").asText();
            boolean lens = axis.equals("focalLength");
            var items = scene.path(lens ? "cameras" : "objects");
            var index = edit.path("index");
            var value = edit.path("value");
            if (edit.size() != 3 || !Set.of("x", "y", "z", "focalLength").contains(axis)
                    || !index.isInt() || index.asInt() < 0 || index.asInt() >= items.size()
                    || !number(value, lens ? 12 : -10000, lens ? 200 : 10000)) {
                throw invalid("请核对物体位置与机位焦段");
            }
            String path = lens ? "/cameras/" + index + "/frame/focalLength" : "/objects/" + index + "/position/" + axis;
            if (result.put(path, value.asText()) != null) {
                throw invalid("同一位置或焦段不能重复设置");
            }
        }
        return result;
    }

    // 只替换原件中的目标数值，并在相应对象末尾加入新通道。保留其他字段原有精度和排版。
    static byte[] export(byte[] source, JsonNode pack) throws IOException {
        var scene = parse(source);
        var replacements = changes(scene, pack.path("edits"));
        Map<String, String> additions = new HashMap<>();
        TrumanMotion.apply(scene, pack.path("motion"), replacements, additions);
        if (replacements.isEmpty() && additions.isEmpty()) {
            return source;
        }
        try (var parser = JSON.createParser(source)) {
            var output = new ByteArrayOutputStream(source.length);
            int offset = 0;
            while (parser.nextToken() != null && (!replacements.isEmpty() || !additions.isEmpty())) {
                var token = parser.currentToken();
                boolean insertion = token == JsonToken.END_OBJECT;
                if (!insertion && !token.isNumeric() && token != JsonToken.START_ARRAY) {
                    continue;
                }
                var path = parser.getParsingContext().pathAsPointer().toString();
                String value = (insertion ? additions : replacements).remove(path);
                if (value == null) {
                    continue;
                }
                int start = Math.toIntExact(parser.currentTokenLocation().getByteOffset());
                output.write(source, offset, start - offset);
                output.writeBytes(value.getBytes(StandardCharsets.UTF_8));
                if (token == JsonToken.START_ARRAY) {
                    // 只可能是原来为空的关键帧列表。
                    parser.skipChildren();
                    offset = Math.toIntExact(parser.currentTokenLocation().getByteOffset()) + 1;
                } else {
                    offset = insertion ? start : start + parser.getTextLength();
                }
            }
            if (!replacements.isEmpty() || !additions.isEmpty()) {
                throw conflict("场景原件缺少要修改的运动通道");
            }
            output.write(source, offset, source.length - offset);
            return output.toByteArray();
        }
    }
}
