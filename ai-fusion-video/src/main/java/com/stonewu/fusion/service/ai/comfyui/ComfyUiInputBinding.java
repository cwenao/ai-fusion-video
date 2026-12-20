package com.stonewu.fusion.service.ai.comfyui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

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

    public String uploadNode(ObjectNode workflow) {
        return ComfyUiOptionalInputs.uploadTarget(workflow, this).nodeId();
    }

    boolean isH3Reference(JsonNode workflow) {
        return "referenceImages".equals(businessField)
                && "MiniMaxH3ReferenceToVideo".equals(workflow.path(nodeId).path("class_type").textValue());
    }
}
