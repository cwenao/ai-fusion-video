package com.stonewu.fusion.service.storyboard.retake;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public enum RetakeOperation {
    INSPECT(false), STATUS(false), OPTIONS(false), PLAN(false),
    OPEN(true), MARK(true), BIND(true), MEASURE(true), GENERATE(true), PREVIEW(true), UNDO(true), CANCEL(true),
    APPLY(true), RESTORE(true);

    public final boolean write;

    RetakeOperation(boolean write) {
        this.write = write;
    }

    private static final Map<String, Object> ID = pattern("^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> UUID = pattern("^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$");
    private static final Map<String, Object> NUMBER = Map.of("type", "integer", "minimum", 0, "maximum", Integer.MAX_VALUE);
    private static final Map<String, Object> RANGE = object(Map.of("start", NUMBER, "end", NUMBER));
    static final int MAX_PARTS = 257;
    private static final Map<String, Object> EDIT = object(Map.of("candidateId", UUID, "target", RANGE, "inFrame", NUMBER));

    public Map<String, Object> schema() {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("projectId", ID);
        fields.put("sceneId", ID);
        fields.put("shotId", ID);
        if (write) {
            fields.put("requestId", pattern("^[A-Za-z0-9._:-]{1,128}$"));
        }
        if (this != INSPECT && this != OPEN && this != RESTORE) {
            fields.put("draftId", UUID);
            if (this != STATUS) {
                fields.put("draftVersion", NUMBER);
            }
        }
        if (this == OPEN || this == APPLY || this == RESTORE) {
            fields.put("expectedVersion", NUMBER);
            fields.put("baseId", UUID);
            fields.put("baseVersion", NUMBER);
        }
        if (this == OPEN) {
            fields.put("work", RANGE);
        }
        if (this == OPEN || this == MARK) {
            fields.put("cuts", array(NUMBER, 256));
        }
        if (this == MEASURE) {
            fields.put("candidateId", UUID);
        }
        if (this == BIND) {
            fields.put("mediaId", UUID);
            fields.put("mediaVersion", NUMBER);
            fields.put("target", RANGE);
            fields.put("inFrame", NUMBER);
        }
        if (this == OPTIONS || this == PLAN || this == GENERATE) {
            fields.put("modelId", ID);
        }
        if (this == PLAN || this == GENERATE) {
            fields.put("resolution", nullableText());
            fields.put("ratio", nullableText());
            fields.put("workflowVersionId", Map.of("anyOf", List.of(ID, Map.of("type", "null"))));
        }
        if (this == GENERATE) {
            fields.put("confirmation", pattern("^[0-9a-f]{64}$"));
        }
        if (this == PREVIEW) {
            fields.put("edits", array(EDIT, MAX_PARTS));
        }
        if (this == UNDO) {
            fields.put("target", RANGE);
        }
        if (this == CANCEL) {
            fields.put("taskId", UUID);
        }
        if (this == APPLY) {
            fields.put("previewId", UUID);
        }
        if (this == RESTORE) {
            fields.put("historyVersion", NUMBER);
        }
        if (this == PLAN || this == GENERATE) {
            var segment = new LinkedHashMap<String, Object>();
            segment.put("target", RANGE);
            segment.put("prompt", Map.of("type", "string", "maxLength", 16000, "pattern", "\\S"));
            segment.put("references", array(NUMBER, 64));
            segment.put("guides", Map.of("type", "string", "enum", List.of("both", "before", "after", "none")));
            segment.put("mode", Map.of("type", "string", "enum", List.of("references", "frames")));
            segment.put("seed", Map.of("type", List.of("integer", "null"), "minimum", -1, "maximum", Integer.MAX_VALUE));
            // 单选区和多选区只允许使用其中一种，避免误把部分待确认的区间丢掉。
            var required = List.copyOf(fields.keySet());
            fields.putAll(segment);
            fields.put("segments", Map.of("type", "array", "items", object(segment),
                    "minItems", 1, "maxItems", MAX_PARTS));
            var singleFields = segment.keySet().stream().map(name -> Map.of("required", List.of(name))).toList();
            return Map.of("type", "object", "properties", fields, "required", required, "additionalProperties", false,
                    "oneOf", List.of(
                            Map.of("required", List.copyOf(segment.keySet()), "not", Map.of("required", List.of("segments"))),
                            Map.of("required", List.of("segments"), "not", Map.of("anyOf", singleFields))));
        }
        return object(fields);
    }

    private static Map<String, Object> pattern(String pattern) {
        return Map.of("type", "string", "pattern", pattern);
    }

    private static Map<String, Object> nullableText() {
        return Map.of("type", List.of("string", "null"), "minLength", 1, "maxLength", 64);
    }

    private static Map<String, Object> array(Object item, int max) {
        return Map.of("type", "array", "items", item, "maxItems", max);
    }

    private static Map<String, Object> object(Map<String, Object> fields) {
        return Map.of("type", "object", "properties", fields, "required", List.copyOf(fields.keySet()),
                "additionalProperties", false);
    }
}
