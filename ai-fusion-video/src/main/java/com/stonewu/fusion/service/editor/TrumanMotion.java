package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.*;
import java.util.regex.Pattern;

import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

/** SceneDocument v1 的运动通道。修订只能修改约定的值，不能重排轨道、改动时间窗或引入资源。 */
final class TrumanMotion {
    private static final String INDEX = "(?:0|[1-9][0-9]{0,2})";
    private static final String CAMERA = "/cameras/" + INDEX;
    private static final String SHOT = CAMERA + "/shots/" + INDEX;
    private static final String VIEW = CAMERA + "(?:/shots/" + INDEX + ")?";
    private static final String TRACK = "/life/tracks/(" + INDEX + ")";
    private static final String CLIP = TRACK + "/clips/(" + INDEX + ")";
    private static final String BONE = "(?:hips|spine|chest|neck|head|headTip|(?:left|right)"
            + "(?:Clavicle|UpperArm|ForeArm|Hand|Fingers|Thigh|Shin|Foot|Toe))";
    private static final String POSE = TRACK + "/(clips|events)/(" + INDEX + ")/motion/keyframes/" + INDEX;
    private static final Pattern NEW_CHANNEL = Pattern.compile(SHOT + "/(path|keys)");
    private static final Pattern WALK = Pattern.compile(TRACK + "/points/" + INDEX + "/[012]");
    private static final Pattern MOVE = Pattern.compile(CLIP + "/points/" + INDEX + "/[012]");
    private static final Pattern PROP = Pattern.compile(CLIP + "/keyframes/" + INDEX + "/(scale|position|rotation)/[012]");
    private static final Pattern BODY = Pattern.compile(POSE + "/(hipsOffset|rotations/" + BONE + ")/[012]");
    private static final Pattern KEY_TIME = Pattern.compile(SHOT + "/keys/" + INDEX + "/at");

    private record Range(Pattern channel, double low, double high, boolean optional) {
        Range(String pattern, double low, double high, boolean optional) {
            this(Pattern.compile(pattern), low, high, optional);
        }
    }

    private static final List<Range> CHANNELS = List.of(
            new Range(VIEW + "/frame/(position|target)/[xyz]", -10000, 10000, false),
            new Range(VIEW + "/frame/roll", -180, 180, true),
            new Range(SHOT + "/frame/focalLength", 12, 200, false),
            new Range(SHOT + "/(path/" + INDEX + "|aimEnd)/[xyz]", -10000, 10000, false),
            new Range(SHOT + "/keys/" + INDEX + "/focal", 12, 200, false),
            new Range(SHOT + "/keys/" + INDEX + "/(pan|tilt|roll)", -1440, 1440, false),
            new Range(SHOT + "/shake", 0, 1, true),
            new Range(SHOT + "/shakeRate", 0.25, 4, true),
            new Range(VIEW + "/track/point/[xyz]", -10000, 10000, false),
            new Range(VIEW + "/track/smooth", 0, 3, true),
            new Range(VIEW + "/track/deadzone", 0, 30, true),
            new Range(VIEW + "/track/limit", 5, 180, true),
            new Range(VIEW + "/track/stabilize", 0, 1, true),
            new Range("/weather/lighting/sunIntensity", 0, 10, true),
            new Range("/weather/lighting/ambientIntensity", 0, 3, true),
            new Range("/weather/lighting/sunAzimuth", 0, 360, true),
            new Range("/weather/lighting/sunElevation", 0, 90, true));

    private TrumanMotion() {
    }

    private static void check(boolean valid) {
        if (!valid) {
            throw invalid("请核对机位、灯光和动作关键帧的调整范围");
        }
    }

    private static void newChannel(JsonNode original, JsonNode value, boolean path) {
        check(original.isMissingNode() || !path && original.isArray() && original.isEmpty());
        check(value.isArray() && value.size() >= 2 && value.size() <= (path ? 256 : 64));
        Set<String> ids = new HashSet<>();
        double last = -1;
        for (var item : value) {
            check(item.isObject() && item.size() == (path ? 3 : 6));
            if (!path) {
                check(item.path("id").isTextual() && ids.add(item.path("id").textValue().strip())
                        && item.path("at").asDouble() > last);
                last = item.path("at").asDouble();
            }
        }
        // 长度、数值和字段类型与导入时用同一份规则。
        ObjectNode shot = JsonNodeFactory.instance.objectNode();
        shot.set(path ? "path" : "keys", value);
        TrumanScene.movement(shot);
    }

    private static void numeric(JsonNode scene, String name, JsonNode before, JsonNode value, Set<String> keyTimes) {
        check(value.isNumber() && Double.isFinite(value.doubleValue()));
        double n = value.doubleValue();
        for (var range : CHANNELS) {
            if (range.channel().matcher(name).matches()) {
                check((before.isNumber() || range.optional() && before.isMissingNode())
                        && n >= range.low() && n <= range.high());
                return;
            }
        }
        check(before.isNumber());
        if (KEY_TIME.matcher(name).matches()) {
            check(n >= 0 && n <= 1);
            keyTimes.add(name.substring(0, name.indexOf("/keys/")) + "/keys");
            return;
        }
        var walk = WALK.matcher(name);
        var move = MOVE.matcher(name);
        var prop = PROP.matcher(name);
        var body = BODY.matcher(name);
        if (walk.matches()) {
            var track = scene.at("/life/tracks/" + walk.group(1));
            check(!track.has("clips") && !track.has("controller") && Math.abs(n) <= 10000);
        } else if (move.matches()) {
            check("move".equals(scene.at(name.substring(0, name.indexOf("/points/")) + "/kind").textValue())
                    && Math.abs(n) <= 10000);
        } else if (prop.matches()) {
            check("transform".equals(scene.at(name.substring(0, name.indexOf("/keyframes/")) + "/kind").textValue()));
            check(prop.group(3).equals("scale") ? n > 0 && n <= 1000 : Math.abs(n) <= 10000);
        } else if (body.matches()) {
            check(body.group(2).equals("events") || "pose".equals(
                    scene.at(name.substring(0, name.indexOf("/motion/")) + "/kind").textValue()));
            check(body.group(4).equals("hipsOffset") ? n >= (name.endsWith("/1") ? -0.75 : -1) && n <= 1
                    : Math.abs(n) <= 180);
        } else {
            throw invalid("此场景字段不能调整");
        }
    }

    private static double distance(JsonNode p, JsonNode q) {
        double x = p.path(0).asDouble() - q.path(0).asDouble();
        double y = p.path(1).asDouble() - q.path(1).asDouble();
        double z = p.path(2).asDouble() - q.path(2).asDouble();
        return Math.hypot(Math.hypot(x, y), z);
    }

    // 旧逐点轨道用相同首尾点表示闭环。与 rehearsal.points 一致，瞬移和零时长段没有 move 触发源。
    private static int stops(JsonNode points) {
        check(points.isArray() && !points.isEmpty() && points.size() <= 64);
        int count = points.size();
        return count > 2 && distance(points.get(0), points.get(count - 1)) <= 0.001 ? count - 1 : count;
    }

    private static void checkRoutes(JsonNode scene, Map<String, Integer> routes) {
        if (routes.isEmpty()) {
            return;
        }
        Map<String, Set<String>> used = new HashMap<>();
        var tracks = scene.at("/life/tracks");
        check(tracks.isArray() && tracks.size() <= 240);
        for (var track : tracks) {
            for (var clip : track.path("clips")) {
                if (clip.has("trigger")) {
                    String id = clip.at("/trigger/trackId").asText().strip();
                    used.computeIfAbsent(id, ignored -> new HashSet<>()).add(clip.at("/trigger/clipId").asText().strip());
                }
            }
        }
        for (var entry : routes.entrySet()) {
            var track = tracks.get(Integer.parseInt(entry.getKey()));
            var points = track.path("points");
            if (stops(points) != entry.getValue()) {
                throw invalid("走位调整不能改变路线的闭合状态");
            }
            var triggers = used.get(track.path("id").asText().strip());
            if (triggers == null) {
                continue;
            }
            double speed = track.path("speed").asDouble("road".equals(track.path("mode").textValue())
                    ? 5.5 : track.path("parkour").asBoolean() ? 5 : 1.35);
            for (int i = 1; i < entry.getValue(); i++) {
                if (!triggers.contains("move" + i)) {
                    continue;
                }
                double length = distance(points.get(i - 1), points.get(i));
                double seconds = track.path("segmentSeconds").path(i - 1).asDouble();
                if (length <= 0.001 || (seconds > 0 ? seconds : length / speed) <= 0.001) {
                    throw invalid("该段走位关联了道具动作，请拉开两个锚点");
                }
            }
        }
    }

    // 在一次性解析的原件树上检查组合结果。导出只改对应字节，避免序列化其他通道。
    static void apply(JsonNode scene, JsonNode motion, Map<String, String> replacements, Map<String, String> additions) {
        if (motion.isMissingNode()) {
            return;
        }
        check(motion.isObject() && motion.size() <= 2048);
        Map<String, Integer> routes = new HashMap<>();
        Set<String> frames = new HashSet<>();
        Set<String> keyTimes = new HashSet<>();
        for (var entry : motion.properties()) {
            String name = entry.getKey();
            JsonNode value = entry.getValue();
            check(name.length() <= 128 && name.startsWith("/"));
            var pointer = JsonPointer.compile(name);
            var parent = scene.at(pointer.head());
            var before = scene.at(pointer);
            var walk = WALK.matcher(name);
            if (walk.matches()) {
                routes.computeIfAbsent(walk.group(1), id -> stops(scene.at("/life/tracks/" + id + "/points")));
            }
            var channel = NEW_CHANNEL.matcher(name);
            if (channel.matches()) {
                newChannel(before, value, channel.group(1).equals("path"));
            } else {
                numeric(scene, name, before, value, keyTimes);
            }
            check(parent.isObject() || parent.isArray() && !before.isMissingNode());
            if (name.contains("/frame/")) {
                frames.add(name.substring(0, name.indexOf("/frame/")) + "/frame");
            }
            if (before.isMissingNode()) {
                String prefix = pointer.head().toString();
                String delimiter = parent.isEmpty() && !additions.containsKey(prefix) ? "" : ",";
                additions.merge(prefix, delimiter + "\"" + pointer.last().getMatchingProperty() + "\":" + value, String::concat);
            } else {
                replacements.put(name, value.toString());
            }
        }
        // 先完整核对原件上的路径，不能同时写入新数组和其中的某个元素。
        for (var entry : motion.properties()) {
            var pointer = JsonPointer.compile(entry.getKey());
            var parent = scene.at(pointer.head());
            if (parent instanceof ArrayNode array) {
                array.set(pointer.last().getMatchingIndex(), entry.getValue());
            } else {
                ((ObjectNode) parent).set(pointer.last().getMatchingProperty(), entry.getValue());
            }
        }
        checkRoutes(scene, routes);
        for (String frame : frames) {
            TrumanScene.framing(scene.at(frame));
        }
        for (String path : keyTimes) {
            var times = new HashSet<Double>();
            for (var key : scene.at(path)) {
                if (!times.add(key.path("at").doubleValue() + 0.0)) {
                    throw invalid("同一镜头的关键帧时间不能重合");
                }
            }
        }
    }
}
