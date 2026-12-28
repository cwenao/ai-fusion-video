package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

final class McpSupervisionArguments {
    private static final List<String> ENVELOPE = List.of("projectId", "requestId", "holderId", "dispatchId",
            "overrideToken", "leaseTokens", "leaseToken");
    private static final ObjectMapper REQUESTS = JsonMapper.builder()
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT, DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    private McpSupervisionArguments() {
    }

    static void omitOptionalNulls(ObjectNode args, Map<String, Object> schema) {
        if (schema.get("properties") instanceof Map<?, ?> fields && schema.get("required") instanceof List<?> required) {
            args.properties().removeIf(entry -> entry.getValue().isNull() && fields.containsKey(entry.getKey())
                    && !required.contains(entry.getKey()));
        }
    }

    static List<String> proofs(ObjectNode args) {
        List<String> tokens = new ArrayList<>();
        if (args.hasNonNull("leaseToken")) {
            tokens.add(args.get("leaseToken").asText());
        }
        args.path("leaseTokens").forEach(token -> tokens.add(token.asText()));
        return List.copyOf(tokens);
    }

    static ObjectNode payload(ObjectNode args) {
        var body = args.deepCopy();
        body.remove(ENVELOPE);
        return body;
    }

    static ObjectNode write(IdempotencyLedgerService ledger, ProjectGrant grant, McpProjectTool tool,
                            ObjectNode args, Supplier<ObjectNode> action) {
        var fingerprint = payload(args);
        if (tool == McpProjectTool.WORKBENCH_COMMIT_STAGE) {
            fingerprint.remove(List.of("completedGateCodes", "passedGateCodes", "gateCodes"));
        }
        // 续期和自释没有目标编号，必须区分不同令牌对应的目标。
        if (tool == McpProjectTool.SEASON_DAG_NODE_COMPLETE || tool == McpProjectTool.SEASON_DAG_CLAIM_NEXT
                || tool == McpProjectTool.WORK_HANDOVER
                || tool == McpProjectTool.GOVERNANCE_LEASE_RENEW || tool == McpProjectTool.GOVERNANCE_LEASE_RELEASE) {
            fingerprint.set("leaseToken", args.get("leaseToken"));
        }
        var result = ledger.executeIdempotent(grant.projectId(), grant.actor().userId(), tool.toolName(),
                args.path("requestId").asText(), fingerprint,
                () -> new IdempotencyLedgerService.LedgerResult(null, action.get(), false));
        return result.receipt().deepCopy().put("replayed", result.replayed());
    }

    static <T> T decode(ObjectNode body, Class<T> type) {
        return REQUESTS.convertValue(body, type);
    }
}
