package com.stonewu.fusion.service.resource.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SHOT;

public record ResourceMutation(ObjectNode result, List<ResourceChange> changes, ObjectNode previousValues) {
    public ResourceMutation {
        changes = List.copyOf(changes);
    }

    /** 同一批命令可能多次写入同一镜头，取事务第一次修改前的值。 */
    public Map<Long, JsonNode> previousShots() {
        Map<Long, JsonNode> shots = new HashMap<>();
        collectShots(previousValues, shots);
        return shots;
    }

    private void collectShots(JsonNode previous, Map<Long, JsonNode> shots) {
        for (var operation : previous.path("operations")) {
            collectShots(operation, shots);
        }
        for (var entry : previous.path("resources")) {
            var header = entry.path("header");
            if (header.path("resourceType").asText().equals(SHOT.code())) {
                shots.putIfAbsent(header.required("resourceId").longValue(), entry.required("data"));
            }
        }
    }
}
