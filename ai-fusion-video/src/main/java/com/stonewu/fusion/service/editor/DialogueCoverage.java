package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

/** 排镜只引用原分镜的对白窗。候选的时间交集由两条时间轴计算，禁止客户端指定正式绑定。 */
final class DialogueCoverage {
    private static final Set<String> BEATS = Set.of("open", "line", "reaction", "close", "rhythm");

    private DialogueCoverage() {
    }

    static void validate(JsonNode draft, String timing) {
        var plan = draft.get("coverage");
        var shots = draft.get("shots");
        var names = plan.path("names");
        var windows = plan.path("windows");
        var cuts = plan.path("cuts");
        boolean free = "free".equals(plan.path("mode").textValue());
        if (!draft.has("sourceWindows") || plan.size() != 4 || !names.isArray() || names.size() < 2 || names.size() > 6
                || !windows.isArray() || windows.size() != shots.size() || !cuts.isArray() || cuts.isEmpty()
                || (free ? !"free".equals(timing) || cuts.size() > 160
                         : !"locked".equals(plan.path("mode").textValue()) || cuts.size() != shots.size())) {
            throw invalid("请核对排镜模式、分镜数量与 2 至 6 位角色");
        }
        var actors = new HashSet<String>();
        for (var name : names) {
            if (!EditorPayloads.text(name, 20) || name.asText().isBlank()
                    || !name.asText().equals(name.asText().strip()) || name.asText().matches("(?s).*[：:【】\r\n].*")) {
                throw invalid("请填写不超过 20 字的角色名");
            }
            if (!actors.add(name.textValue())) {
                throw invalid("请填写不同的角色名");
            }
        }

        var lines = new ArrayList<Integer>();
        for (int i = 0; i < windows.size(); i++) {
            var window = windows.get(i);
            if (!EditorPayloads.text(window, 4000)) {
                throw invalid("请移除对白链接，每镜最多填写 4000 字");
            }
            if (window.asText().replace("\r\n", "").contains("\r")) {
                throw invalid("请核对对白换行");
            }
            for (String line : window.asText().split("\\r?\\n")) {
                if (!line.isBlank()) {
                    lines.add(i);
                }
            }
            if (lines.size() > 60) {
                throw invalid("对白排镜最多支持 60 行对白和动作");
            }
        }
        var ids = new HashSet<String>();
        int start = 0;
        int line = 0;
        for (int i = 0; i < cuts.size(); i++) {
            var cut = cuts.get(i);
            var camera = cut.path("camera");
            var end = cut.path("endMs");
            String id = cut.path("id").asText("");
            if (!cut.path("id").isTextual() || !ids.add(id) || !camera.isInt() || camera.intValue() < 0
                    || camera.intValue() > names.size() || !cut.path("startMs").isInt() || cut.get("startMs").intValue() != start
                    || !end.isInt() || end.intValue() <= start) {
                throw invalid("请核对排镜编号、机位和连续时码");
            }
            String kind = cut.path("kind").asText("");
            if (!free) {
                var shot = shots.get(i);
                if (cut.size() != 5 || !kind.equals("window") || !id.equals(shot.at("/shot/id").textValue())
                        || !end.equals(shot.get("endMs")) || !end.equals(draft.get("sourceWindows").get(i).get("endMs"))) {
                    throw invalid("锁时排镜须保留原镜头编号和起止时间");
                }
            } else {
                if (!candidate(id) || !BEATS.contains(kind) || end.intValue() % 10 != 0
                        || end.intValue() - start < 250 || end.intValue() - start > 12000) {
                    throw invalid("请核对自由排镜编号和时长");
                }
                boolean spoken = kind.equals("line");
                if (cut.size() != (spoken ? 7 : 5) || (lines.isEmpty() != kind.equals("rhythm"))) {
                    throw invalid("请核对候选镜头与对白的对应关系");
                }
                if (spoken) {
                    if (line >= lines.size() || !cut.path("line").isInt() || cut.get("line").intValue() != line
                            || !cut.path("window").isInt() || cut.get("window").intValue() != lines.get(line)) {
                        throw invalid("请按原顺序保留每行对白和动作");
                    }
                    line++;
                } else if (!lines.isEmpty() && !(i == 0 && kind.equals("open")
                        || i == cuts.size() - 1 && kind.equals("close")
                        || kind.equals("reaction") && i > 0 && i < cuts.size() - 1
                        && cuts.get(i - 1).path("kind").asText().equals("line")
                        && cuts.get(i + 1).path("kind").asText().equals("line"))) {
                    throw invalid("请检查开场、反应镜头和收尾的顺序");
                }
            }
            start = end.intValue();
        }
        if (free && (line != lines.size() || !lines.isEmpty() && (!cuts.get(0).path("kind").asText().equals("open")
                || !cuts.get(cuts.size() - 1).path("kind").asText().equals("close"))
                || lines.isEmpty() && start != shots.get(shots.size() - 1).get("endMs").intValue())) {
            throw invalid("请完整排布对白，无对白时须保留全场时长");
        }
    }

    private static boolean candidate(String id) {
        try {
            return UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException invalidId) {
            return false;
        }
    }
}
