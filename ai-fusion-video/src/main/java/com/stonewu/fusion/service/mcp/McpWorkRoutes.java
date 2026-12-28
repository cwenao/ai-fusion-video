package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import static com.stonewu.fusion.service.mcp.McpProjectTool.*;

final class McpWorkRoutes {
    private static final Set<McpProjectTool> SUBMIT = Set.of(SCRIPT_CREATE, SCRIPT_BATCH_CREATE, SCRIPT_UPDATE,
            SCRIPT_BATCH_UPDATE, ASSET_CREATE, ASSET_BATCH_CREATE, ASSET_UPDATE, ASSET_BATCH_UPDATE,
            STORYBOARD_CREATE, STORYBOARD_BATCH_CREATE, STORYBOARD_UPDATE, STORYBOARD_BATCH_UPDATE,
            STORYBOARD_APPEND_SHOTS, STORYBOARD_FRAME_GENERATE, STORYBOARD_VIDEO_GENERATE,
            STORYBOARD_VIDEO_BATCH_GENERATE, ASSET_IMAGE_GENERATE, ASSET_IMAGE_BATCH_GENERATE,
            DIALOGUE_TTS_SUBMIT, NARRATIVE_GATE_COMMIT, TABLE_READ_REQUEST, ANIMATIC_REQUEST,
            SELF_HEAL, TABLE_READ_RENDER, ANIMATIC_RENDER, WORKBENCH_COMMIT_STAGE);
    private static final List<String> HEADER = List.of("projectId", "requestId", "holderId", "leaseToken",
            "leaseTokens", "dispatchId", "overrideToken", "businessIntentKey");

    static boolean submittable(McpProjectTool tool) {
        return SUBMIT.contains(tool);
    }

    static McpProjectTool resolve(McpProjectTool entry, ObjectNode args) {
        var target = Arrays.stream(values()).filter(t -> t.toolName().equals(args.path("tool").asText()))
                .findFirst().orElseThrow(McpProjectFailure::denied);
        boolean allowed = switch (entry) {
            case WORK_CLAIM -> target == GOVERNANCE_LEASE_ACQUIRE || target == WORKBENCH_CHECKOUT
                    || target == SEASON_DAG_CLAIM_NEXT || target == GOVERNANCE_LEASE_RENEW;
            case WORK_SUBMIT -> submittable(target);
            case WORK_SUBSCRIBE -> target == EVENT_SUBSCRIPTION_UPSERT || target == EVENT_OUTBOX_PULL
                    || target == EVENT_CURSOR_ACK;
            default -> false;
        };
        if (!allowed) {
            throw McpProjectFailure.denied();
        }
        return target;
    }

    static ObjectNode arguments(McpProjectTool target, ObjectNode args) {
        var body = (ObjectNode) args.get("arguments");
        for (var key : HEADER) {
            if (body.has(key)) {
                throw McpProjectFailure.invalid(key, "请在统一入口顶层传入请求标识和租约");
            }
            if (args.has(key) && (target.write || "projectId".equals(key))) {
                body.set(key, args.get(key));
            }
        }
        return body;
    }
}
