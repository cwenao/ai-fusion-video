package com.stonewu.fusion.service.ai.comfyui;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * One platform input mapped to a concrete ComfyUI node input.
 */
public record ComfyUiInputBinding(
        String businessField,
        String nodeId,
        String inputName,
        String valueType,
        Integer index,
        boolean optional) {

    public ComfyUiInputBinding(String businessField, String nodeId, String inputName,
                               String valueType, Integer index) {
        this(businessField, nodeId, inputName, valueType, index, false);
    }

    boolean isH3Reference(JsonNode workflow) {
        return "referenceImages".equals(businessField)
                && "MiniMaxH3ReferenceToVideo".equals(workflow.path(nodeId).path("class_type").textValue());
    }
}
