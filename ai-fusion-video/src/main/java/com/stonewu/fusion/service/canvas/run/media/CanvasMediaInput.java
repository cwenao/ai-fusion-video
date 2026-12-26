package com.stonewu.fusion.service.canvas.run.media;

import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.run.CanvasRunData.Value;

import com.stonewu.fusion.service.canvas.run.CanvasRunException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.model.CanvasNodeKind;
import com.stonewu.fusion.service.canvas.run.CanvasRunData.Ports;

import java.util.ArrayList;
import java.util.List;

public record CanvasMediaInput(int schemaVersion, String nodeRunId, CanvasNodeKind operation,
                               ObjectNode config, Ports inputs, ObjectNode environment) {
    public List<Value> clips(CanvasJson json) {
        List<Value> clips = inputs.at("videos");
        if (!inputs.at("episode").isEmpty()) {
            var frozen = inputs.at("episode").getFirst().data().path("_canvasVideos");
            if (!frozen.isArray() || frozen.isEmpty()) {
                throw CanvasRunException.invalid("此分镜集缺少已登记的视频快照，请检查每个镜头的视频");
            }
            clips = new ArrayList<>();
            for (var value : frozen) {
                clips.add(json.read(value.toString(), Value.class));
            }
        }
        if (clips.isEmpty() || clips.size() > 1000) {
            throw CanvasRunException.invalid("合成视频数量必须为 1 至 1000");
        }
        return clips;
    }
}
