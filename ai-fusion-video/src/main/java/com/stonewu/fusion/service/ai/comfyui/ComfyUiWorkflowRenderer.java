package com.stonewu.fusion.service.ai.comfyui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.ComfyUiWorkflowVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;

/**
 * Applies explicit platform bindings to a deep copy of an immutable workflow version.
 */
@Component
@RequiredArgsConstructor
public class ComfyUiWorkflowRenderer {

    private final ObjectMapper objectMapper;
    private final ComfyUiWorkflowDocumentService documentService;

    public ObjectNode render(int modelType,
                             ComfyUiWorkflowVersion version,
                             Map<String, Object> values) {
        if (version == null) {
            throw new BusinessException(400, "ComfyUI 工作流版本不能为空");
        }
        ObjectNode workflow = documentService.parseApiWorkflow(version.getApiWorkflowJson()).deepCopy();
        List<ComfyUiInputBinding> bindings = documentService.parseInputBindings(
                modelType, version.getApiWorkflowJson(), version.getInputBindingsJson());
        var normalized = dimensionValues(workflow, bindings, values);
        validateRequiredMedia(bindings, normalized);
        List<ComfyUiInputBinding> omitted = bindings.stream()
                .filter(binding -> binding.optional() && ComfyUiOptionalInputs.isMissing(binding, normalized)).toList();
        if (!omitted.isEmpty()) {
            ObjectNode original = workflow.deepCopy();
            var plan = ComfyUiOptionalInputs.plan(original, omitted);
            ComfyUiOptionalInputs.apply(workflow, plan, documentService.parseOutputBindings(
                    modelType, version.getApiWorkflowJson(), version.getOutputBindingsJson()));
            ComfyUiOptionalInputs.requirePreservedBindings(workflow, plan, bindings, omitted);
        }
        Map<String, JsonNode> writtenInputs = new HashMap<>();
        for (ComfyUiInputBinding binding : bindings) {
            if (omitted.contains(binding)) {
                continue;
            }
            if (!normalized.containsKey(binding.businessField())) {
                continue;
            }
            Object rawValue = normalized.get(binding.businessField());
            if (rawValue == null) {
                continue;
            }
            Object selectedValue = selectIndexedValue(rawValue, binding);
            JsonNode renderedValue = convertValue(selectedValue, binding);
            var target = ComfyUiOptionalInputs.uploadTarget(workflow, binding);
            String targetNodeId = target.nodeId();
            String targetInputName = target.inputName();
            ObjectNode nodeInputs = (ObjectNode) workflow.path(targetNodeId).path("inputs");
            String targetKey = targetNodeId + "." + targetInputName;
            JsonNode previous = writtenInputs.putIfAbsent(targetKey, renderedValue);
            if (previous != null && !previous.equals(renderedValue)) {
                throw new BusinessException(400, "多个媒体绑定不能覆盖同一个加载输入: " + targetKey);
            }
            nodeInputs.set(targetInputName, renderedValue);
        }
        return workflow;
    }

    public void validateDimensions(int modelType, ComfyUiWorkflowVersion version, Map<String, Object> values) {
        ObjectNode workflow = documentService.parseApiWorkflow(version.getApiWorkflowJson());
        var bindings = documentService.parseInputBindings(modelType,
                version.getApiWorkflowJson(), version.getInputBindingsJson());
        dimensionValues(workflow, bindings, values);
        validateRequiredMedia(bindings, values);
    }

    private void validateMediaCoverage(List<ComfyUiInputBinding> bindings, Map<String, Object> values) {
        for (String field : List.of("referenceImages", "firstFrame", "lastFrame",
                "referenceVideos", "referenceAudios")) {
            Object raw = values.get(field);
            if (raw == null) {
                continue;
            }
            int count = raw instanceof List<?> items ? items.size() : 1;
            Set<Integer> covered = new HashSet<>();
            boolean wholeList = false;
            for (ComfyUiInputBinding binding : bindings) {
                if (!field.equals(binding.businessField())) {
                    continue;
                }
                if (binding.index() == null) {
                    if ("string_list".equals(binding.valueType())) {
                        wholeList = true;
                    } else {
                        covered.add(0);
                    }
                } else {
                    if (binding.index() >= count) {
                        if (binding.optional()) {
                            continue;
                        }
                        throw new BusinessException(400, "工作流输入 " + field + " 缺少索引 " + binding.index());
                    }
                    covered.add(binding.index());
                }
            }
            if (wholeList) {
                continue;
            }
            for (int index = 0; index < count; index++) {
                if (!covered.contains(index)) {
                    throw new BusinessException(400, "ComfyUI 工作流输入 " + field + " 的索引 " + index
                            + "（第 " + (index + 1) + " 项）未绑定，不能忽略素材；请扩展工作流绑定或减少输入");
                }
            }
        }
    }

    private void validateRequiredMedia(List<ComfyUiInputBinding> bindings, Map<String, Object> values) {
        validateMediaCoverage(bindings, values);
        for (var binding : bindings) {
            if (!binding.optional() && binding.index() != null && isUploadedMedia(binding.valueType())
                    && (values == null || values.get(binding.businessField()) == null)) {
                throw new BusinessException(400, "工作流输入 " + binding.businessField() + " 缺少索引 " + binding.index());
            }
        }
    }

    private Map<String, Object> dimensionValues(ObjectNode workflow, List<ComfyUiInputBinding> bindings,
                                                Map<String, Object> supplied) {
        var values = ComfyUiResolutionSelector.renderValues(workflow, bindings, supplied);
        for (var binding : bindings) {
            if (("width".equals(binding.businessField()) || "height".equals(binding.businessField()))
                    && values.get(binding.businessField()) != null
                    && ComfyUiOptionalInputs.isLink(workflow.path(binding.nodeId()).path("inputs").path(binding.inputName()))) {
                throw new BusinessException(400, "图片宽高绑定不能覆盖工作流连线，请绑定选择器的比例和百万像素参数: "
                        + binding.nodeId() + "." + binding.inputName());
            }
        }
        return values;
    }

    private static boolean isUploadedMedia(String valueType) {
        return "uploaded_image".equals(valueType)
                || "uploaded_video".equals(valueType)
                || "uploaded_audio".equals(valueType);
    }

    private Object selectIndexedValue(Object rawValue, ComfyUiInputBinding binding) {
        if (binding.index() == null) {
            if (rawValue instanceof List<?> values
                    && binding.valueType().startsWith("uploaded_")
                    && values.size() == 1) {
                return values.getFirst();
            }
            return rawValue;
        }
        if (!(rawValue instanceof List<?> values) || binding.index() >= values.size()) {
            throw new BusinessException(400,
                    "工作流输入 " + binding.businessField() + " 缺少索引 " + binding.index());
        }
        return values.get(binding.index());
    }

    private JsonNode convertValue(Object value, ComfyUiInputBinding binding) {
        try {
            return switch (binding.valueType()) {
                case "string", "uploaded_image", "uploaded_video", "uploaded_audio" ->
                        objectMapper.getNodeFactory().textNode(requireText(value, binding));
                case "integer" -> objectMapper.getNodeFactory().numberNode(toLong(value, binding));
                case "number" -> objectMapper.getNodeFactory().numberNode(toDouble(value, binding));
                case "boolean" -> objectMapper.getNodeFactory().booleanNode(toBoolean(value, binding));
                case "string_list" -> stringList(value, binding);
                default -> throw new BusinessException(400,
                        "不支持的 ComfyUI 输入绑定类型: " + binding.valueType());
            };
        } catch (NumberFormatException e) {
            throw new BusinessException(400,
                    "工作流输入 " + binding.businessField() + " 不是有效数字");
        }
    }

    private String requireText(Object value, ComfyUiInputBinding binding) {
        String text = value == null ? "" : value.toString();
        if (text.isBlank()) {
            throw new BusinessException(400, "工作流输入不能为空: " + binding.businessField());
        }
        return text;
    }

    private long toLong(Object value, ComfyUiInputBinding binding) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(requireText(value, binding));
    }

    private double toDouble(Object value, ComfyUiInputBinding binding) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return Double.parseDouble(requireText(value, binding));
    }

    private boolean toBoolean(Object value, ComfyUiInputBinding binding) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        String text = requireText(value, binding);
        if (!"true".equalsIgnoreCase(text) && !"false".equalsIgnoreCase(text)) {
            throw new BusinessException(400,
                    "工作流输入 " + binding.businessField() + " 不是有效布尔值");
        }
        return Boolean.parseBoolean(text);
    }

    private ArrayNode stringList(Object value, ComfyUiInputBinding binding) {
        if (!(value instanceof List<?> values)) {
            throw new BusinessException(400,
                    "工作流输入 " + binding.businessField() + " 必须是列表");
        }
        ArrayNode result = objectMapper.createArrayNode();
        for (Object item : values) {
            if (item == null || item.toString().isBlank()) {
                throw new BusinessException(400,
                        "工作流输入 " + binding.businessField() + " 包含空值");
            }
            result.add(item.toString());
        }
        return result;
    }
}
