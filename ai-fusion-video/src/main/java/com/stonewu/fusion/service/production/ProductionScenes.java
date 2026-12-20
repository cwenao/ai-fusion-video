package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.mapper.resource.ResourceReadMapper;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.storyboard.ShotVideoState;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionProtocol.*;

@Component
@RequiredArgsConstructor
public class ProductionScenes {
    private final ResourceReadRepository resources;
    private final ResourceReadMapper reader;
    private final CanvasJson json;

    public record Scene(Version scene, Version episode, String scriptRevisionId, List<Shot> shots,
                        Map<String, String> digests, List<String> actions) {
    }

    ObjectNode require(Scope scope, CanvasValueType type, Version version) {
        var row = resources.require(type, version.number(), false);
        if (!Objects.equals(row.projectId(), scope.project())) {
            throw denied();
        }
        if (row.version() != version.version()) {
            throw conflict("制作对象已变更，请重新核对版本");
        }
        return resources.data(row);
    }

    String content(ObjectNode row) {
        var data = row.deepCopy();
        data.remove(List.of("version", "status", "sortOrder", "updateTime", "createTime",
                "storyboardVersion", "episodeVersion", "sceneVersion", "autoShotNumber", "shotNumber", ShotVideoState.LOCKED, ShotVideoState.REVIEW));
        return json.hash(data);
    }

    public Scene snapshot(Scope scope, Version scene) {
        var data = require(scope, STORYBOARD_SCENE, scene);
        var episode = resources.require(STORYBOARD_EPISODE, data.required("episodeId").longValue(), false);
        if (!Objects.equals(episode.projectId(), scope.project())) {
            throw denied();
        }
        var children = resources.rows(reader.storyboardChildData(SHOT, STORYBOARD_SCENE, scene.number()));
        if (children.isEmpty() || children.size() > 500) {
            throw invalid("请选择包含 1 至 500 个镜头的场次");
        }
        var shots = new ArrayList<Shot>();
        var actions = new ArrayList<String>();
        var digests = new LinkedHashMap<String, String>();
        int start = 0;
        for (var child : children) {
            var id = child.required("id").asText();
            if (!child.path("duration").isNumber()) {
                throw invalid("请填写每个镜头的时长");
            }
            int length;
            try {
                length = child.path("duration").decimalValue().movePointRight(3).intValueExact();
            } catch (ArithmeticException e) {
                throw invalid("镜头时长须精确到毫秒");
            }
            if (length <= 0 || start > Integer.MAX_VALUE - length) {
                throw invalid("请检查镜头时长");
            }
            var ref = new Version(id, child.required("version").intValue());
            shots.add(new Shot(ref, start, start + length));
            actions.add(child.path("content").asText(""));
            digests.put(id, content(child));
            start += length;
        }
        var board = resources.data(resources.require(STORYBOARD, data.required("storyboardId").longValue(), false));
        var scriptId = board.path("scriptId");
        var dependencies = json.object(Map.of("scene", scene, "shots", digests));
        if (scriptId.isIntegralNumber() && scriptId.longValue() > 0) {
            var script = resources.require(SCRIPT, scriptId.longValue(), false);
            if (!Objects.equals(script.projectId(), scope.project())) {
                throw denied();
            }
            dependencies.put("scriptId", scriptId.asText()).put("version", script.version());
        }
        return new Scene(scene, new Version(data.required("episodeId").asText(), episode.version()),
                json.hash(dependencies), shots, digests, actions);
    }

    List<String> episodeShots(Scope s, Version episode) {
        require(s, STORYBOARD_EPISODE, episode);
        return resources.rows(reader.storyboardChildData(SHOT, STORYBOARD_EPISODE, episode.number())).stream()
                .map(shot -> shot.required("id").asText()).toList();
    }

    boolean stale(Scope scope, Scene original) {
        for (var shot : original.shots()) {
            var found = resources.find(SHOT, shot.shot().number(), false, false);
            if (found.isEmpty()) {
                return true;
            }
            var header = found.get();
            if (!Objects.equals(header.projectId(), scope.project())
                    || !content(resources.data(header)).equals(original.digests().get(shot.shot().id()))) {
                return true;
            }
        }
        return false;
    }
}
