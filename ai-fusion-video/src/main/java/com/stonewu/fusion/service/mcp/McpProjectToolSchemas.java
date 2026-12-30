package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.BusinessIntentLedger;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.networknt.schema.Schema;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static com.stonewu.fusion.service.resource.AssetFields.APPEARANCE_STATE;
import static com.stonewu.fusion.service.resource.AssetFields.MAX_CREATION_ITEMS;
import static com.stonewu.fusion.service.resource.AssetFields.MAX_VARIANT_LABEL_LENGTH;
import static com.stonewu.fusion.service.resource.AssetFields.TIMELINE;
import static com.stonewu.fusion.service.resource.model.ResourceBatchDeleteCommand.MAX_TARGETS;
import static com.stonewu.fusion.service.resource.model.ResourceBatchWriteCommand.MAX_ENTRIES;

@Component
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectToolSchemas {
    static final String REQUEST_PATTERN = "^[A-Za-z0-9._:-]{1,128}$";
    static final String MEDIA_PATTERN = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";
    private static final Map<String, Object> ID = pattern("^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> MEDIA_ID = pattern(MEDIA_PATTERN);
    private static final Map<String, Object> VERSION = integer(0, Integer.MAX_VALUE);
    private static final Map<String, Object> TEXT = Map.of("type", "string");
    private static final Map<String, Object> BOOLEAN = Map.of("type", "boolean");
    private static final Map<String, Object> ORDER = integer(0, 1_000_000);
    private static final Map<String, Object> STATUS = integer(0, 1);
    private static final Map<String, Object> IMAGE_PROMPT_TEXT = Map.of("type", "string", "maxLength", 5_000, "pattern", "\\S");
    private static final Map<String, Object> GENERATION_DIMENSION = Map.of("type", "string", "maxLength", 64,
            "pattern", "\\S");
    private static final Map<String, Object> VARIANT_LABEL = Map.of("type", "string", "maxLength", MAX_VARIANT_LABEL_LENGTH,
            "pattern", "\\S");
    private static final Map<String, Object> SHOT_CUSTOM_DATA = Map.of("type", "object", "maxProperties", 200,
            "propertyNames", Map.of("not", choice("videoPosterUrl")));
    private static final Map<String, Object> ASSET_TYPE = choice("character", "scene", "prop", "vehicle",
            "building", "costume", "effect", "material", "image");
    private static final Map<String, Object> TARGET = choice("shot", "asset", "assetItem");
    private static final Map<String, Object> SCRIPT_DETAIL = choice("script", "episode", "scene");
    private static final Map<String, Object> SCRIPT_CHILD = choice("episode", "scene");
    private static final Map<String, Object> BOARD_DETAIL = choice("storyboard", "episode", "scene", "shot");
    private static final Map<String, Object> BOARD_CHILD = choice("episode", "scene", "shot");
    private static final Map<String, Object> ASSET_KIND = choice("asset", "assetItem");
    private static final String CHILD_BATCH_PARENT_VERSION = "目标为子资产时必填，使用批次开始前的主资产版本";
    private static final Map<String, Object> RAW_CONTENT = described(BOOLEAN,
            "是否返回剧本原文 rawContent。分集默认返回，主档默认省略");
    private static final Map<String, Object> PROMPT = choice("firstFramePrompt", "lastFramePrompt", "videoPrompt",
            "aiPrompt", "imagePrompt");
    private static final Map<String, Object> SLOTS = choice("cover", "image", "thumbnail", "video", "audio",
            "referenceImage", "firstFrame", "lastFrame", "generatedImage", "generatedVideo", "videoPoster");
    private static final Map<String, Object> GOVERNANCE_TARGET_KIND = choice(
            "script", "scriptEpisode", "scriptScene", "asset", "assetItem",
            "storyboard", "storyboardEpisode", "storyboardScene", "shot");
    private static final Map<String, Object> GOVERNANCE_STATE = choice(
            "DRAFT", "IN_REVIEW", "PRECHECK_FAILED", "APPROVED", "LOCKED", "REJECTED", "DIRTY");
    private static final Map<String, Object> DECISION_TYPE = choice("MILESTONE_LOCK", "EXCEPTION_ESCALATION");
    private static final Map<String, Object> DECISION_CATEGORY = choice(
            "SYNOPSIS", "EPISODE_SCRIPT", "ASSET_LOOKDEV", "EPISODE_CUT",
            // === BEGIN PHASE 2A ===
            "ANIMATIC_PRE_VIZ",
            // === END PHASE 2A ===
            "REWORK_LIMIT", "LOCKED_OVERRIDE", "BUDGET_EXCEEDED");
    private static final Map<String, Object> SHORT_TOKEN = Map.of("type", "string", "minLength", 1, "maxLength", 128);

    private final Map<McpProjectTool, Contract> tools = new EnumMap<>(McpProjectTool.class);
    private final Map<CanvasValueType, Contract> create = new EnumMap<>(CanvasValueType.class);
    private final Map<CanvasValueType, Contract> patch = new EnumMap<>(CanvasValueType.class);
    private final Map<CanvasValueType, Set<String>> readFields = new EnumMap<>(CanvasValueType.class);
    private final CanvasMcpSchemas compiler;
    private final CanvasJson json;

    record Contract(Map<String, Object> definition, String wire, Schema validator) {
    }

    McpProjectToolSchemas(CanvasMcpSchemas compiler, CanvasJson json) {
        this.compiler = compiler;
        this.json = json;
        fields();
        for (var tool : McpProjectTool.values()) {
            var definition = new LinkedHashMap<>(tool(tool));
            if (tool.write) {
                var fields = new LinkedHashMap<String, Object>();
                ((Map<?, ?>) definition.get("properties")).forEach((name, field) -> fields.put(name.toString(), field));
                fields.putIfAbsent("holderId", SHORT_TOKEN);
                if (tool.retake != null || tool == McpProjectTool.ASSET_BATCH_CREATE || tool == McpProjectTool.ASSET_BATCH_DELETE) {
                    fields.putIfAbsent("leaseToken", SHORT_TOKEN);
                    fields.putIfAbsent("leaseTokens", array(SHORT_TOKEN, 0, 500));
                    fields.putIfAbsent("dispatchId", SHORT_TOKEN);
                    fields.putIfAbsent("overrideToken", SHORT_TOKEN);
                }
                if (fields.containsKey("overrideToken")) {
                    fields.put("overrideGrantId", Map.of("type", "string"));
                }
                if (McpWorkRoutes.submittable(tool) || BusinessIntentLedger.paid(tool.toolName())) {
                    fields.put("businessIntentKey", pattern(REQUEST_PATTERN));
                }
                definition.put("properties", fields);
            }
            tools.put(tool, compile(definition));
        }
    }

    Contract contract(McpProjectTool tool) {
        return tools.get(tool);
    }

    Set<String> readFields(CanvasValueType type) {
        return readFields.get(type);
    }

    void validateFields(CanvasValueType type, boolean creating, JsonNode value) {
        validate((creating ? create : patch).get(type).validator(), value, creating ? "fields" : "patch");
    }

    static void validate(Schema schema, JsonNode value, String field) {
        var errors = schema.validate(value);
        if (!errors.isEmpty()) {
            var first = errors.getFirst();
            throw McpProjectFailure.invalid(field, first.getMessage());
        }
    }

    private Contract compile(Map<String, Object> definition) {
        return new Contract(definition, json.write(definition), compiler.compile(json.object(definition)));
    }

    private void fields() {
        var dialogue = object(properties(
                "type", integer(1, 5), "content", TEXT, "character_name", nullable(TEXT),
                "parenthetical", nullable(TEXT), "character_asset_id", nullable(ID),
                "sortOrder", integer(0, 1_000_000)), "type", "content");
        var character = object(properties("name", nonBlank(), "description", nullable(TEXT),
                "importance", nullable(TEXT), "assetId", nullable(ID)), "name");
        var script = textFields("content", "storySynopsis", "summary", "genre", "targetAudience");
        script.put("durationEstimate", nullable(integer(0, 1_000_000)));
        script.put("charactersJson", nullable(array(character, 0, 10_000)));
        addFields(SCRIPT, script, false);

        var episode = textFields("title");
        episode.put("synopsis", described(nullable(TEXT), "本集剧情概述"));
        episode.put("rawContent", described(nullable(TEXT), "本集剧本原文，支持纯文本和 Markdown，保留空白和换行"));
        episode.put("episodeNumber", integer(1, 1_000_000));
        episode.put("durationEstimate", nullable(integer(0, 1_000_000)));
        addFields(SCRIPT_EPISODE, episode, true, "episodeNumber");
        var scene = sceneFields();
        scene.putAll(properties("sceneDescription", nullable(TEXT), "characters", nullable(array(TEXT, 0, 10_000)),
                "dialogues", nullable(array(dialogue, 0, 10_000)), "characterAssetIds", nullable(array(ID, 0, 10_000)),
                "sceneAssetId", nullable(ID), "propAssetIds", nullable(array(ID, 0, 10_000)), "status", STATUS));
        addOrderedChild(SCRIPT_SCENE, scene, "sceneHeading");

        var board = textFields("description");
        board.putAll(properties("customColumns", nullable(array(Map.of("type", "object"), 0, 200)), "status", STATUS));
        addFields(STORYBOARD, board, false);
        var boardEpisode = textFields("title", "synopsis");
        boardEpisode.putAll(properties("episodeNumber", integer(1, 1_000_000), "scriptEpisodeId", nullable(ID),
                "status", STATUS));
        addOrderedChild(STORYBOARD_EPISODE, boardEpisode, "episodeNumber");
        var boardScene = sceneFields();
        boardScene.put("status", STATUS);
        addOrderedChild(STORYBOARD_SCENE, boardScene, "sceneHeading");
        var shot = textFields("content", "shotType", "shotNumber", "sceneExpectation", "dialogue", "sound",
                "soundEffect", "music", "cameraMovement", "cameraAngle", "cameraEquipment", "focalLength",
                "transition", "remark", "firstFramePrompt", "lastFramePrompt", "videoPrompt");
        shot.putAll(properties("duration", nullable(Map.of("type", "number", "minimum", 0, "maximum", 86400)),
                "characterIds", array(ID, 0, 500), "sceneAssetItemId", nullable(ID), "propIds", array(ID, 0, 500),
                "aiGenerated", BOOLEAN, "status", STATUS));
        addOrderedChild(SHOT, shot, "content");

        addAssetFields(ASSET_ITEM, properties("name", nullable(TEXT), "itemType", pattern("^[a-z][a-z0-9_]{0,31}$")));
        var asset = properties("name", nonBlank(), "description", described(nullable(TEXT), "主资产设定"),
                "tags", nullable(array(Map.of("type", "string", "maxLength", 128), 0, 100)));
        addAssetFields(ASSET, asset, "type", "name");
    }

    private void addAssetFields(CanvasValueType type, Map<String, Object> asset, String... required) {
        var updates = new LinkedHashMap<>(asset);
        updates.put("propertyChanges", described(assetProperties(type, true), "仅修改提交的设定字段，null 删除单项；原件通过媒体工具绑定"));
        patch.put(type, compile(patchObject(updates)));
        asset.put("properties", described(assetProperties(type, false), "资产设定扩展字段"));
        if (type == ASSET) {
            asset.put("type", ASSET_TYPE);
        }
        var readable = new LinkedHashSet<>(asset.keySet());
        readable.remove("properties");
        readFields.put(type, Set.copyOf(readable));
        if (type == ASSET) {
            var children = array(create.get(ASSET_ITEM).definition(), 1, MAX_CREATION_ITEMS);
            asset.put("items", described(children, "按数组顺序创建子资产；第一项为基准表现。省略时创建一个默认子资产。"));
        }
        create.put(type, compile(object(asset, required)));
    }

    private void addOrderedChild(CanvasValueType type, Map<String, Object> fields, String required) {
        var input = new LinkedHashMap<>(fields);
        if (type == SHOT) {
            fields.put("videoReviewStatus", described(choice("PENDING", "IN_REVIEW", "APPROVED"),
                    "当前视频审核状态，依次为待审核、审核中、审核通过"));
            fields.put("videoLocked", described(BOOLEAN, "锁定后禁止补拍、剪辑、合成和替换。仅在明确要求时解锁"));
            fields.put("customDataChanges", described(SHOT_CUSTOM_DATA, "只更新提交的自定义字段，null 删除单项；封面独立绑定"));
            input.put("customData", nullable(SHOT_CUSTOM_DATA));
        }
        addFields(type, fields, false);
        input.put("sortOrder", ORDER);
        if (!required.equals("episodeNumber")) {
            input.put(required, nonBlank());
        }
        create.put(type, compile(object(input, required)));
    }

    private static Map<String, Object> assetProperties(CanvasValueType type, boolean patch) {
        var fields = properties("appearanceDescription", nullable(TEXT),
                "imagePrompt", patch ? nullable(IMAGE_PROMPT_TEXT) : IMAGE_PROMPT_TEXT);
        if (type == ASSET_ITEM) {
            var label = patch ? nullable(VARIANT_LABEL) : VARIANT_LABEL;
            fields.put(TIMELINE, described(label, "时间线或叙事阶段，例如：十年前、主线第 8 集"));
            fields.put(APPEARANCE_STATE, described(label, "此时的外观状态，例如：受伤、换装、维修后"));
        }
        return Map.of("type", "object", "maxProperties", 200, "propertyNames", Map.of("not", choice(
                        "sourceMediaUrl", "sourceGenerationMode", "videoUrl", "audioUrl", "thumbnailUrl")),
                "properties", fields);
    }

    private Map<String, Object> sceneFields() {
        return textFields("sceneHeading", "sceneNumber", "location", "timeOfDay", "intExt");
    }

    private void addFields(CanvasValueType type, Map<String, Object> fields, boolean creatable, String... required) {
        readFields.put(type, Set.copyOf(fields.keySet()));
        patch.put(type, compile(patchObject(fields)));
        if (creatable) {
            var input = new LinkedHashMap<>(fields);
            for (String key : required) {
                if (key.equals("sceneHeading") || key.equals("content")) {
                    input.put(key, nonBlank());
                }
            }
            create.put(type, compile(object(input, required)));
        }
    }

    private Map<String, Object> tool(McpProjectTool tool) {
        if (tool.retake != null) {
            return tool.retake.schema();
        }
        if (tool == McpProjectTool.PROJECT_CREATE) {
            return object(properties("name", Map.of("type", "string", "maxLength", 100, "pattern", "\\S"),
                    "requestId", pattern(REQUEST_PATTERN)), "name", "requestId");
        }
        Map<String, Object> params = properties("projectId", ID);
        if (tool == McpProjectTool.SEASON_SUBMIT || tool == McpProjectTool.SEASON_CHANGES) {
            params.put("project", ID);
            Map<String, Object> definition;
            if (tool == McpProjectTool.SEASON_SUBMIT) {
                params.putAll(properties("scriptRef", ID, "policyRef", SHORT_TOKEN, "cap", integer(1, Integer.MAX_VALUE),
                        "deadline", SHORT_TOKEN, "idempotencyKey", pattern(REQUEST_PATTERN),
                        "mode", choice("check", "run"), "planHash", pattern("^[0-9a-f]{64}$")));
                definition = new LinkedHashMap<>(object(params, "mode", "scriptRef", "policyRef", "cap", "deadline",
                        "idempotencyKey"));
                definition.put("if", Map.of("properties", Map.of("mode", choice("run"))));
                definition.put("then", Map.of("required", List.of("planHash")));
            } else {
                params.putAll(properties("runId", ID, "cursor", Map.of("type", "integer", "minimum", 0,
                        "maximum", Long.MAX_VALUE), "limit", integer(1, 100), "wait", integer(0, 15)));
                definition = new LinkedHashMap<>(object(params, "runId", "cursor"));
            }
            definition.put("anyOf", List.of(Map.of("required", List.of("projectId")), Map.of("required", List.of("project"))));
            return definition;
        }
        var required = new ArrayList<>(List.of("projectId"));
        if (tool.write) {
            params.put("requestId", pattern(REQUEST_PATTERN));
            required.add("requestId");
            if (tool != McpProjectTool.PRODUCTION_PLAN && tool != McpProjectTool.PRODUCTION_EXECUTE
                    && tool != McpProjectTool.PRODUCTION_PROPOSE && tool != McpProjectTool.EDITOR_CAMERA_SUGGEST) {
                params.put("leaseTokens", array(SHORT_TOKEN, 0, 500));
                params.put("leaseToken", SHORT_TOKEN);
            }
        }
        // === BEGIN PHASE 2B ===
        if (McpProjectPhase2bSchemas.handles(tool)) {
            return McpProjectPhase2bSchemas.buildSchema(tool, params, required);
        }
        // === END PHASE 2B ===
        // === BEGIN PHASE 3B ===
        if (McpProjectPhase3bSchemas.handles(tool)) {
            return McpProjectPhase3bSchemas.buildSchema(tool, params, required);
        }
        // === END PHASE 3B ===
        // === BEGIN PHASE 4A ===
        if (McpProjectPhase4aSchemas.handles(tool)) {
            return McpProjectPhase4aSchemas.buildSchema(tool, params, required);
        }
        // === END PHASE 4A ===
        // === BEGIN PHASE 4B ===
        if (McpProjectPhase4bSchemas.handles(tool)) {
            return McpProjectPhase4bSchemas.buildSchema(tool, params, required);
        }
        // === END PHASE 4B ===
        // BEGIN PHASE 5A
        if (McpProjectPhase5aSchemas.handles(tool)) {
            return McpProjectPhase5aSchemas.buildSchema(tool, params, required);
        }
        // END PHASE 5A
        // BEGIN PHASE 5B
        if (McpProjectPhase5bSchemas.handles(tool)) {
            return McpProjectPhase5bSchemas.buildSchema(tool, params, required);
        }
        // END PHASE 5B
        switch (tool) {
            case PRODUCTION_SCENE -> {
                required(params, required, "sceneId", ID);
                required(params, required, "expectedVersion", VERSION);
                params.put("page", integer(1, 10000));
                params.put("planPage", integer(1, 10000));
            }
            case PRODUCTION_PLAN -> required(params, required, "plan", McpProjectProduction.schema("PlanRequest"));
            case PRODUCTION_PROPOSE -> required(params, required, "selection", McpProjectProduction.schema("Selection"));
            case PRODUCTION_TAKE -> required(params, required, "takeId", MEDIA_ID);
            case EDITOR_DOCUMENT_LIST -> {
                required(params, required, "subjectKind", choice("storyboardScene", "shot", "scriptScene", "assetItem"));
                required(params, required, "subjectId", ID);
                params.put("cursor", MEDIA_ID);
            }
            case PRODUCTION_EXECUTE -> {
                required(params, required, "planId", MEDIA_ID);
                required(params, required, "planVersion", integer(1, Integer.MAX_VALUE));
                required(params, required, "snapshotDigest", pattern("^[a-f0-9]{64}$"));
            }
            case EDITOR_CAMERA_LIST -> required(params, required, "documentId", MEDIA_ID);
            case EDITOR_CAMERA_SUGGEST -> {
                required(params, required, "pageId", MEDIA_ID);
                required(params, required, "revision", VERSION);
                required(params, required, "view", integer(0, 11));
                params.put("extras", integer(0, 8));
                params.put("motion", choice("TURN", "WAVE", "WALK"));
                params.put("light", choice("WARM", "COOL"));
            }
            case EDITOR_DOCUMENT_GET -> {
                required(params, required, "documentId", MEDIA_ID);
                required(params, required, "revision", VERSION);
            }
            case EDITOR_PROPOSAL_GET -> required(params, required, "proposalId", MEDIA_ID);
            case WORKSPACE_GET, PRODUCTION_CAPABILITIES -> {
            }
            case WORKSPACE_INITIALIZE -> required(params, required, "expectedVersion", VERSION);
            case SCRIPT_LIST -> {
                list(params, required, SCRIPT_CHILD);
                required(params, required, "parentId", ID);
                params.put("includeRawContent", described(BOOLEAN, "是否返回分集剧本原文 rawContent，默认 true"));
            }
            case SCRIPT_GET -> {
                get(params, required, SCRIPT_DETAIL);
                params.put("includeRawContent", RAW_CONTENT);
            }
            case SCRIPT_BATCH_GET -> {
                batchGet(params, required, SCRIPT_DETAIL);
                params.put("includeRawContent", RAW_CONTENT);
            }
            case SCRIPT_CREATE -> create(params, required, SCRIPT_CHILD, true,
                    forms(create, SCRIPT_EPISODE, SCRIPT_SCENE));
            case SCRIPT_BATCH_CREATE -> batchCreate(params, required, SCRIPT_CHILD, true,
                    forms(create, SCRIPT_EPISODE, SCRIPT_SCENE));
            case SCRIPT_UPDATE -> update(params, required, SCRIPT_DETAIL,
                    forms(patch, SCRIPT, SCRIPT_EPISODE, SCRIPT_SCENE));
            case SCRIPT_BATCH_UPDATE -> batchUpdate(params, required, SCRIPT_DETAIL,
                    forms(patch, SCRIPT, SCRIPT_EPISODE, SCRIPT_SCENE));
            case SCRIPT_DELETE -> delete(params, required, choice("scene"));
            case SCRIPT_BATCH_DELETE -> batchDelete(params, required, choice("scene"));
            case SCRIPT_REORDER_SCENES -> reorder(params, required);
            case STORYBOARD_LIST -> {
                list(params, required, BOARD_CHILD);
                required(params, required, "parentKind", choice("storyboard", "episode", "scene"));
                required(params, required, "parentId", ID);
            }
            case STORYBOARD_GET -> get(params, required, BOARD_DETAIL);
            case STORYBOARD_BATCH_GET -> batchGet(params, required, BOARD_DETAIL);
            case STORYBOARD_CREATE -> create(params, required, BOARD_CHILD, true,
                    forms(create, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT));
            case STORYBOARD_BATCH_CREATE -> batchCreate(params, required, BOARD_CHILD, true,
                    forms(create, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT));
            case STORYBOARD_UPDATE -> update(params, required, BOARD_DETAIL,
                    forms(patch, STORYBOARD, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT));
            case STORYBOARD_BATCH_UPDATE -> batchUpdate(params, required, BOARD_DETAIL,
                    forms(patch, STORYBOARD, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT));
            case STORYBOARD_REORDER -> {
                required(params, required, "parentKind", choice("storyboard", "episode", "scene"));
                reorder(params, required);
            }
            case STORYBOARD_DELETE -> delete(params, required, choice("scene", "shot"));
            case STORYBOARD_BATCH_DELETE -> batchDelete(params, required, choice("scene", "shot"));
            case STORYBOARD_APPEND_SHOTS -> {
                required(params, required, "sceneId", ID);
                required(params, required, "expectedParentVersion", VERSION);
                required(params, required, "shots", array(create.get(SHOT).definition(), 1, 20));
            }
            case STORYBOARD_VIDEO_GENERATE, STORYBOARD_VIDEO_BATCH_GENERATE -> {
                required(params, required, "sceneId", described(ID, "分镜场次 ID"));
                params.put("productionRunId", ID);
                params.put("runEpoch", Map.of("type", "integer", "minimum", 1));
                generationTargets(params, required, tool == McpProjectTool.STORYBOARD_VIDEO_GENERATE, "shotId", "shotIds");
            }
            case STORYBOARD_VIDEO_GET, STORYBOARD_VIDEO_HISTORY -> {
                required(params, required, "sceneId", described(ID, "分镜场次 ID"));
                required(params, required, "shotId", ID);
            }
            case STORYBOARD_VIDEO_BATCH_GET -> {
                required(params, required, "sceneId", described(ID, "分镜场次 ID"));
                params.put("shotIds", described(batchIds(ID), "指定镜头时按输入顺序返回。省略时按场次顺序分页"));
                params.putAll(properties("page", integer(1, Integer.MAX_VALUE), "pageSize", integer(1, 50)));
                var schema = new LinkedHashMap<>(object(params, required.toArray(String[]::new)));
                schema.put("if", Map.of("required", List.of("shotIds")));
                schema.put("then", Map.of("properties", Map.of("page", false, "pageSize", false)));
                return schema;
            }
            case PROMPT_GET, PROMPT_SET -> {
                target(params, required);
                required(params, required, "slot", PROMPT);
                if (tool.write) {
                    required(params, required, "text", nullable(TEXT));
                }
            }
            case PROMPT_BATCH_GET -> {
                required(params, required, "targetKind", TARGET);
                required(params, required, "slot", PROMPT);
                required(params, required, "targetIds", batchIds(ID));
            }
            case PROMPT_BATCH_SET -> {
                required(params, required, "targetKind", TARGET);
                required(params, required, "slot", PROMPT);
                batchTargets(params, required, "targetId", "text", nullable(TEXT), CHILD_BATCH_PARENT_VERSION);
            }
            case ASSET_LIST -> {
                list(params, required, ASSET_KIND);
                params.putAll(properties("parentId", ID, "assetType", ASSET_TYPE, "keyword",
                        Map.of("type", "string", "maxLength", 200)));
            }
            case ASSET_GET -> get(params, required, ASSET_KIND);
            case ASSET_BATCH_GET -> batchGet(params, required, ASSET_KIND);
            case ASSET_CREATE -> create(params, required, ASSET_KIND, false,
                    forms(create, ASSET, ASSET_ITEM));
            case TOOL_CATALOG -> params.putAll(textFields("role", "stage", "keyword"));
            case WORK_CLAIM, WORK_SUBMIT, WORK_SUBSCRIBE -> {
                required(params, required, "tool", SHORT_TOKEN);
                required(params, required, "arguments", Map.of("type", "object"));
                if (tool == McpProjectTool.WORK_SUBMIT) {
                    params.put("businessIntentKey", pattern(REQUEST_PATTERN));
                }
            }
            case WORK_HANDOVER -> {
                params.put("action", choice("CREATE", "ACCEPT", "GET", "CANCEL"));
                params.put("runId", ID);
                params.put("runEpoch", integer(1, Integer.MAX_VALUE));
                params.put("summary", Map.of("type", "string", "maxLength", 2048, "pattern", "\\S"));
                params.put("summaryDigest", pattern("^[0-9a-f]{64}$"));
                params.put("taskRef", SHORT_TOKEN);
                params.put("handoverCode", MEDIA_ID);
                params.put("fromRole", SHORT_TOKEN);
                params.put("toPrincipalKey", SHORT_TOKEN);
                params.put("toRole", choice("SCRIPT", "ART", "STORYBOARD", "QC", "EDIT", "PRODUCER", "PROMPTER"));
                params.put("dagNodeId", ID);
                params.put("attempt", integer(1, Integer.MAX_VALUE));
                params.put("leaseEpoch", integer(1, Integer.MAX_VALUE));
                params.put("evidenceVersion", VERSION);
                params.put("ttlSeconds", integer(1, 86400));
            }
            case NARRATIVE_GATE_COMMIT -> {
                required(params, required, "episodeNumber", integer(1, Integer.MAX_VALUE));
                required(params, required, "episodeId", ID);
                required(params, required, "expectedVersion", VERSION);
            }
            case TABLE_READ_REQUEST, ANIMATIC_REQUEST -> {
                required(params, required, "runId", ID);
                required(params, required, tool == McpProjectTool.TABLE_READ_REQUEST ? "episodeId" : "manifestId", ID);
                required(params, required, "expectedVersion", VERSION);
            }
            case SELF_HEAL -> {
                required(params, required, "runId", ID);
                required(params, required, "runEpoch", integer(1, Integer.MAX_VALUE));
                required(params, required, "shotId", ID);
                required(params, required, "expectedVersion", VERSION);
                required(params, required, "faultCode", SHORT_TOKEN);
                required(params, required, "timecodeStartMs", integer(0, 90000));
                required(params, required, "timecodeEndMs", integer(1, 90000));
                var ratio = Map.of("type", "number", "minimum", 0, "maximum", 1);
                required(params, required, "region", object(properties("x", ratio, "y", ratio, "w", ratio, "h", ratio),
                        "x", "y", "w", "h"));
                params.put("audioShiftMs", integer(-1000, 1000));
                required(params, required, "modelTiers", array(SHORT_TOKEN, 1, 8));
                required(params, required, "holderId", SHORT_TOKEN);
                required(params, required, "leaseToken", SHORT_TOKEN);
            }
            case ASSET_BATCH_CREATE -> {
                batchCreate(params, required, ASSET_KIND, false, forms(create, ASSET, ASSET_ITEM));
                return assetParentSchema(params, required);
            }
            case ASSET_UPDATE -> {
                update(params, required, ASSET_KIND, forms(patch, ASSET, ASSET_ITEM));
                params.put("expectedParentVersion", VERSION);
            }
            case ASSET_BATCH_UPDATE -> {
                required(params, required, "kind", ASSET_KIND);
                params.put("expectedParentVersion", described(VERSION,
                        "kind 为 assetItem 且各目标的父版本相同时，可统一填写批次开始前的 parentVersion，各目标省略同名字段"));
                batchTargets(params, required, "id", "patch", forms(patch, ASSET, ASSET_ITEM),
                        "kind 为 assetItem 且未填写顶层 expectedParentVersion 时，每项必填其批次开始前的 parentVersion");
            }
            case ASSET_BATCH_DELETE -> {
                batchDelete(params, required, ASSET_KIND);
                params.putAll(properties("parentId", described(ID, "删除子资产时填写所属主资产 ID"),
                        "expectedParentVersion", described(VERSION, "删除子资产时填写主资产当前版本")));
                return assetParentSchema(params, required);
            }
            case STORYBOARD_FRAME_GENERATE, DIALOGUE_TTS_SUBMIT -> {
                required(params, required, "shotId", ID);
                required(params, required, "expectedVersion", VERSION);
                required(params, required, "productionRunId", ID);
                required(params, required, "runEpoch", Map.of("type", "integer", "minimum", 1));
                if (tool == McpProjectTool.STORYBOARD_FRAME_GENERATE) {
                    required(params, required, "imageModelId", ID);
                    required(params, required, "frameType", choice("first", "last"));
                    required(params, required, "purpose", choice("ANIMATIC_GUIDE_FRAME", "FORMAL_PRINCIPAL_SHOOT"));
                } else {
                    required(params, required, "audioModelId", ID);
                    required(params, required, "purpose", choice("TABLE_READ_VOICE_SAMPLE", "FORMAL_PRINCIPAL_SHOOT"));
                    params.put("voice", Map.of("type", "string", "maxLength", 100));
                }
            }
            case ASSET_IMAGE_GENERATE, ASSET_IMAGE_BATCH_GENERATE -> {
                params.put("productionRunId", ID);
                params.put("runEpoch", Map.of("type", "integer", "minimum", 1));
                generationTargets(params, required, tool == McpProjectTool.ASSET_IMAGE_GENERATE, "assetItemId", "assetItemIds");
                required(params, required, "imageModelId", described(ID, "已启用的生图模型 ID"));
                params.putAll(properties("aspectRatio", GENERATION_DIMENSION, "resolution", GENERATION_DIMENSION));
            }
            case GENERATION_GET -> {
                params.put("runId", pattern(ProjectGenerationScope.RUN_ID_PATTERN));
                params.put("jobId", MEDIA_ID);
                var read = new LinkedHashMap<>(object(params, "projectId"));
                read.put("oneOf", List.of(Map.of("required", List.of("runId")), Map.of("required", List.of("jobId"))));
                return read;
            }
            case MEDIA_TRANSFER -> {
                required(params, required, "action", choice("UPLOAD_INIT", "UPLOAD_CHUNK", "UPLOAD_COMPLETE"));
                params.put("totalBytes", integer(1, McpMediaTransferService.LIMIT));
                params.put("sha256", pattern("^[0-9a-f]{64}$"));
                params.put("fileName", Map.of("type", "string", "maxLength", 255));
                params.put("mimeType", Map.of("type", "string", "maxLength", 128));
                params.put("transferId", MEDIA_ID);
                params.put("chunkIndex", integer(0, 506));
                params.put("data", Map.of("type", "string", "maxLength", 262144));
            }
            case MEDIA_GET -> {
                required(params, required, "mediaResourceId", MEDIA_ID);
                params.put("chunkIndex", integer(0, 506));
            }
            case MEDIA_BATCH_GET -> required(params, required, "mediaResourceIds", batchIds(MEDIA_ID));
            case MEDIA_BIND -> {
                target(params, required);
                required(params, required, "bindings", bindings());
            }
            case MEDIA_BATCH_BIND -> {
                required(params, required, "targetKind", TARGET);
                batchTargets(params, required, "targetId", "bindings", bindings(), CHILD_BATCH_PARENT_VERSION);
            }
            case GOVERNANCE_STATE_GET -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
            }
            case GOVERNANCE_STATE_TRANSITION -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
                required(params, required, "expectedVersion", VERSION);
                required(params, required, "targetState", GOVERNANCE_STATE);
                params.put("reason", Map.of("type", "string", "maxLength", 500));
            }
            case GOVERNANCE_LEASE_ACQUIRE -> {
                var target = object(properties("targetKind", GOVERNANCE_TARGET_KIND, "targetId", ID),
                        "targetKind", "targetId");
                required(params, required, "targets", array(target, 1, MAX_ENTRIES));
                required(params, required, "holderId", SHORT_TOKEN);
                params.put("dispatchId", SHORT_TOKEN);
                params.put("ttlSeconds", integer(10, 3600));
                params.put("purpose", Map.of("type", "string", "maxLength", 255));
            }
            case GOVERNANCE_LEASE_RENEW -> {
                required(params, required, "leaseToken", SHORT_TOKEN);
                required(params, required, "holderId", SHORT_TOKEN);
                params.put("ttlSeconds", integer(10, 3600));
            }
            case GOVERNANCE_LEASE_RELEASE -> {
                required(params, required, "leaseToken", SHORT_TOKEN);
                required(params, required, "holderId", SHORT_TOKEN);
            }
            case GOVERNANCE_LEASE_LIST -> {
                params.put("targetKind", GOVERNANCE_TARGET_KIND);
                params.put("targetId", ID);
            }
            case GOVERNANCE_GATE_CHECK -> {
                params.put("episodeId", ID);
                params.put("requireMediaReady", BOOLEAN);
            }
            case MEDIA_PRECHECK_RUN -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
                params.put("mediaResourceId", MEDIA_ID);
                params.put("mediaUrl", TEXT);
                params.put("expectedDurationSec", Map.of("type", "number", "minimum", 0.1, "maximum", 86400));
                params.put("expectedDialogue", TEXT);
                params.put("recognizedSubtitleText", TEXT);
                params.put("expectAudio", BOOLEAN);
            }
            case MEDIA_PRECHECK_GET -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
            }
            case DECISION_SUBMIT -> {
                params.put("action", choice("freezeDelivery", "REQUEST_REVIEW", "APPROVE_AND_LOCK",
                        "REJECT_WITH_INSTRUCTIONS", "PAUSE", "RESUME"));
                params.put("scopeIds", array(object(properties("id", ID, "targetVersion", VERSION,
                        "expectedVersion", VERSION, "dependencyDigest", pattern("^[a-f0-9]{64}$")),
                        "id", "targetVersion", "dependencyDigest"), 1, 50));
                params.put("episodeId", ID);
                params.put("runId", ID);
                required(params, required, "decisionType", DECISION_TYPE);
                required(params, required, "category", DECISION_CATEGORY);
                required(params, required, "title", Map.of("type", "string", "minLength", 1, "maxLength", 255));
                params.put("summary", TEXT);
                params.put("targetKind", GOVERNANCE_TARGET_KIND);
                params.put("targetId", ID);
                params.put("targetIds", batchIds(ID));
                params.put("evidence", Map.of("type", "object"));
                params.put("requesterRole", SHORT_TOKEN);
                params.put("requestedBudgetUnits", integer(1, 1_000_000));
                params.put("enforceGateCheck", BOOLEAN);
            }
            case DECISION_LIST -> {
                params.put("status", choice("ALL", "PENDING", "APPROVED_LOCKED", "REJECTED",
                        "OVERRIDE_GRANTED", "BUDGET_APPROVED", "CANCELLED"));
                params.put("decisionType", choice("ALL", "MILESTONE_LOCK", "EXCEPTION_ESCALATION"));
            }
            case DECISION_GET -> required(params, required, "decisionId", ID);
            case LINEAGE_SYNC -> {
                var edge = object(properties(
                        "upstreamKind", GOVERNANCE_TARGET_KIND,
                        "upstreamId", ID,
                        "downstreamKind", GOVERNANCE_TARGET_KIND,
                        "downstreamId", ID,
                        "relationType", SHORT_TOKEN), "upstreamKind", "upstreamId", "downstreamKind", "downstreamId");
                params.put("edges", array(edge, 1, 100));
            }
            case LINEAGE_MANIFEST_GET, AESTHETIC_CONTEXT_GET, OBSERVABILITY_FUNNEL_GET -> {
            }
            // === BEGIN PHASE 2A ===
            case BIBLE_VARIANT_UPSERT, BIBLE_SCENE_RIG_UPSERT, CONTEXT_PACK_GET,
                 SHOT_PLAN_VALIDATE, VIDEO_PROMPT_COMPILE, VIDEO_PROMPT_COMPLETENESS_GATE,
                 VLM_CRITIC_EVALUATE, VLM_CRITIC_GET,
                 VOICE_CAST_UPSERT, DIALOGUE_AUDIO_BIND, ANIMATIC_RENDER,
                 TIMELINE_MANIFEST_UPSERT, TIMELINE_HOT_SWAP_SHOT, TIMELINE_RENDER_ROUGH_CUT,
                 TIMELINE_RESOLVE_TIMECODE -> McpProjectPhase2aSchemas.populate(tool, params, required);
            // === END PHASE 2A ===
            // === BEGIN PHASE 3A ===
            case NARRATIVE_CONTRACT_UPSERT, NARRATIVE_BEAT_UPSERT, FORESHADOW_LEDGER_UPSERT,
                 EPISTEMIC_STATE_UPSERT, NARRATIVE_GATE_EVALUATE,
                 STAGE_BLOCKING_UPSERT, STAGE_BLOCKING_VALIDATE_SCENE, STAGE_KEYFRAME_PAIR_COMPOSE,
                 STAGE_BLOCKING_GET,
                 PERFORMANCE_DIALOGUE_ROUTE, PERFORMANCE_LIPSYNC_VERIFY,
                 SOUNDSCAPE_CUE_REGISTER, SOUNDSCAPE_CUE_SEARCH,
                 SOUNDSCAPE_MIX_PLAN_UPSERT, EPISODE_MASTER_RENDER ->
                    McpProjectPhase3aSchemas.populate(tool, params, required);
            // === END PHASE 3A ===
        }
        if (tool == McpProjectTool.PROMPT_SET || tool == McpProjectTool.MEDIA_BIND) {
            required(params, required, "expectedVersion", VERSION);
            params.put("expectedParentVersion", VERSION);
        }
        if (tool.write && tool != McpProjectTool.PRODUCTION_PLAN && tool != McpProjectTool.PRODUCTION_EXECUTE
                && tool != McpProjectTool.PRODUCTION_PROPOSE && tool != McpProjectTool.EDITOR_CAMERA_SUGGEST) {
            params.putIfAbsent("holderId", SHORT_TOKEN);
            params.putIfAbsent("dispatchId", SHORT_TOKEN);
            params.putIfAbsent("overrideToken", SHORT_TOKEN);
        }
        if (tool == McpProjectTool.DECISION_SUBMIT) {
            var schema = new LinkedHashMap<>(object(params, "projectId", "requestId"));
            schema.put("anyOf", List.of(Map.of("required", required), Map.of("required", List.of("scopeIds")),
                    Map.of("required", List.of("action", "episodeId"))));
            return schema;
        }
        return object(params, required.toArray(String[]::new));
    }

    private static void list(Map<String, Object> params, List<String> required, Map<String, Object> kind) {
        required(params, required, "kind", kind);
        params.putAll(properties("page", integer(1, Integer.MAX_VALUE), "pageSize", integer(1, 50)));
    }

    private static void generationTargets(Map<String, Object> params, List<String> required, boolean single,
                                          String id, String ids) {
        required(params, required, single ? id : ids, single ? ID : batchIds(ID));
        params.putAll(properties("orchestrationModelId", described(ID, "编排模型 ID，省略时使用系统默认对话模型"),
                "reviewModelId", described(ID, "生成后的 AI 审查模型 ID，按需提供"),
                "regenerate", described(BOOLEAN, "允许替换已有成品，默认 false")));
    }

    private static Map<String, Object> described(Map<String, Object> schema, String description) {
        var result = new LinkedHashMap<>(schema);
        result.put("description", description);
        return result;
    }

    private static void get(Map<String, Object> params, List<String> required, Map<String, Object> kind) {
        required(params, required, "kind", kind);
        required(params, required, "id", ID);
    }

    private static void batchGet(Map<String, Object> params, List<String> required, Map<String, Object> kind) {
        required(params, required, "kind", kind);
        required(params, required, "ids", batchIds(ID));
    }

    private static Map<String, Object> batchIds(Map<String, Object> id) {
        var schema = new LinkedHashMap<>(array(id, 1, MAX_ENTRIES));
        schema.put("uniqueItems", true);
        return schema;
    }

    private static Map<String, Object> bindings() {
        return array(object(properties("slot", SLOTS, "mediaResourceId",
                described(nullable(MEDIA_ID), "托管媒体 ID，传 null 清空槽位")), "slot", "mediaResourceId"), 1, 8);
    }

    private static void create(Map<String, Object> params, List<String> required, Map<String, Object> kind,
                               boolean parentRequired, Map<String, Object> fields) {
        required(params, required, "kind", kind);
        required(params, required, "fields", fields);
        creationParent(params, required, parentRequired);
    }

    private static void batchCreate(Map<String, Object> params, List<String> required, Map<String, Object> kind,
                                    boolean parentRequired, Map<String, Object> fields) {
        required(params, required, "kind", kind);
        required(params, required, "items", described(array(fields, 1, MAX_ENTRIES),
                "每项使用单条新增的 fields 结构，按数组顺序执行，任一项失败则全部回滚"));
        creationParent(params, required, parentRequired);
    }

    private static void creationParent(Map<String, Object> params, List<String> required, boolean parentRequired) {
        params.putAll(properties("parentId", ID, "expectedParentVersion", VERSION));
        if (parentRequired) {
            required.addAll(List.of("parentId", "expectedParentVersion"));
        }
    }

    private static Map<String, Object> assetParentSchema(Map<String, Object> params, List<String> required) {
        var schema = new LinkedHashMap<>(object(params, required.toArray(String[]::new)));
        schema.put("if", Map.of("properties", Map.of("kind", choice("assetItem"))));
        schema.put("then", Map.of("required", List.of("parentId", "expectedParentVersion")));
        schema.put("else", Map.of("properties", Map.of("parentId", false, "expectedParentVersion", false)));
        return schema;
    }

    private static void update(Map<String, Object> params, List<String> required, Map<String, Object> kind,
                               Map<String, Object> fields) {
        get(params, required, kind);
        required(params, required, "expectedVersion", VERSION);
        required(params, required, "patch", fields);
    }

    private static void batchUpdate(Map<String, Object> params, List<String> required, Map<String, Object> kind,
                                    Map<String, Object> fields) {
        required(params, required, "kind", kind);
        batchTargets(params, required, "id", "patch", fields, null);
    }

    private static void batchTargets(Map<String, Object> params, List<String> required, String idField,
                                     String dataField, Map<String, Object> data, String parentVersionDescription) {
        var fields = properties(idField, ID, "expectedVersion", VERSION, dataField, data);
        if (parentVersionDescription != null) {
            fields.put("expectedParentVersion", described(VERSION, parentVersionDescription));
        }
        var target = object(fields, idField, "expectedVersion", dataField);
        required(params, required, "targets", described(array(target, 1, MAX_ENTRIES),
                "同类目标的 ID、当前版本和写入内容，ID 不可重复，任一项失败则全部回滚"));
    }

    private static void delete(Map<String, Object> params, List<String> required, Map<String, Object> kind) {
        get(params, required, kind);
        required(params, required, "expectedVersion", VERSION);
    }

    private static void batchDelete(Map<String, Object> params, List<String> required, Map<String, Object> kind) {
        required(params, required, "kind", kind);
        var target = object(properties("id", ID, "expectedVersion", VERSION), "id", "expectedVersion");
        required(params, required, "targets", described(array(target, 1, MAX_TARGETS),
                "同一类型的明确 ID 与版本，ID 不可重复，任一目标失败则全部回滚"));
    }

    private static void reorder(Map<String, Object> params, List<String> required) {
        required(params, required, "parentId", ID);
        required(params, required, "expectedParentVersion", VERSION);
        required(params, required, "childIds", array(ID, 0, 5_000));
    }

    private static void target(Map<String, Object> params, List<String> required) {
        required(params, required, "targetKind", TARGET);
        required(params, required, "targetId", ID);
    }

    private static void required(Map<String, Object> params, List<String> required, String name, Object schema) {
        params.put(name, schema);
        required.add(name);
    }

    private static Map<String, Object> forms(Map<CanvasValueType, Contract> source, CanvasValueType... types) {
        return Map.of("type", "object", "anyOf", Arrays.stream(types).map(type -> source.get(type).definition()).toList());
    }

    private static Map<String, Object> patchObject(Map<String, Object> properties) {
        var schema = new LinkedHashMap<>(object(properties));
        schema.put("minProperties", 1);
        return schema;
    }

    private static Map<String, Object> object(Map<String, Object> properties, String... required) {
        return Map.of("type", "object", "properties", Map.copyOf(properties), "required", List.of(required),
                "additionalProperties", false);
    }

    private static Map<String, Object> nullable(Map<String, Object> schema) {
        return Map.of("anyOf", List.of(schema, Map.of("type", "null")));
    }

    private static Map<String, Object> array(Map<String, Object> items, int min, int max) {
        return Map.of("type", "array", "items", items, "minItems", min, "maxItems", max);
    }

    private static Map<String, Object> choice(String... values) {
        return Map.of("type", "string", "enum", List.of(values));
    }

    private static Map<String, Object> pattern(String value) {
        return Map.of("type", "string", "pattern", value);
    }

    private static Map<String, Object> nonBlank() {
        return pattern("\\S");
    }

    private static Map<String, Object> integer(int min, int max) {
        return Map.of("type", "integer", "minimum", min, "maximum", max);
    }

    private static Map<String, Object> textFields(String... names) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (String name : names) {
            fields.put(name, nullable(TEXT));
        }
        return fields;
    }

    private static Map<String, Object> properties(Object... pairs) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            fields.put((String) pairs[index], pairs[index + 1]);
        }
        return fields;
    }
}
