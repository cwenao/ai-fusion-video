package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.mcp.McpProjectCredentials.Grant;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.stonewu.fusion.service.mcp.McpProjectTool.*;
import static com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService.STAGE_CURATED_TOOLS;

record McpFacet(String profile, String role, String stage, List<String> active) {
    private static final Set<McpProjectTool> GUIDE = Set.of(WORK_CLAIM, WORK_SUBMIT, WORK_SUBSCRIBE,
            WORK_HANDOVER, TOOL_CATALOG, WORKSPACE_GET, GENERATION_GET, DECISION_LIST);
    private static final Set<McpProjectTool> COMMON = Set.of(GOVERNANCE_LEASE_RENEW,
            GOVERNANCE_LEASE_RELEASE, WORKBENCH_COMMIT_STAGE, WORKBENCH_CHECKOUT, SEASON_DAG_NODE_COMPLETE,
            MEDIA_GET);
    private static final Set<String> UPLOAD_STAGES = Set.of("ASSET_ANCHOR", "VIDEO_PROMPT", "MASTER_RELEASE");
    private static final Set<McpProjectTool> DELEGATES = Set.of(GOVERNANCE_LEASE_ACQUIRE, WORKBENCH_CHECKOUT,
            EVENT_OUTBOX_PULL, EVENT_CURSOR_ACK, EVENT_SUBSCRIPTION_UPSERT, SEASON_DAG_CLAIM_NEXT, GOVERNANCE_LEASE_RENEW);
    private static final Map<String, String> ROLES = Map.of("WRITER", "SCRIPT", "ARTIST", "ASSET_ANCHOR",
            "STORYBOARD", "SHOT_PLAN", "PROMPTER", "VIDEO_PROMPT", "PRODUCER", "VIDEO_SUBMIT",
            "REPAIR", "SURGICAL_REPAIR", "EDITOR", "MASTER_RELEASE",
            "ART", "ASSET_ANCHOR", "QC", "SURGICAL_REPAIR", "EDIT", "MASTER_RELEASE");

    static McpFacet parse(HttpServletRequest request, List<String> sessions) {
        var header = norm(request.getHeader("X-Fusion-Profile"));
        var query = norm(request.getParameter("profile"));
        String profile = header.isEmpty() ? query : header;
        if (!query.isEmpty() && !profile.equals(query)) {
            profile = "INVALID";
        }
        return new McpFacet(profile, norm(request.getParameter("role")), norm(request.getParameter("stage")), sessions);
    }

    McpFacet withActiveStages(List<String> sessions) {
        return new McpFacet(profile, role, stage, sessions);
    }

    static String norm(String value) {
        return value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
    }

    boolean allows(Grant grant, McpProjectTool tool) {
        if (tool == ATTENTION_TRIAGE_DECIDE || tool == EXECUTIVE_BRIEF_CHOOSE_OPTION
                || tool.write && !grant.canWrite() || tool == PROJECT_CREATE && grant.projectId() != 0) {
            return false;
        }
        boolean visible = switch (profile) {
            case "" -> true;
            case "BOOTSTRAP" -> GUIDE.contains(tool);
            case "ORCHESTRATOR" -> GUIDE.contains(tool) || tool == SEASON_SUBMIT || tool == SEASON_CHANGES;
            case "MEDIA" -> tool == MEDIA_GET || tool == MEDIA_TRANSFER || tool == MEDIA_BATCH_GET;
            default -> stageAllows(profile, tool);
        };
        boolean permitted = switch (role) {
            case "", "ORCHESTRATOR", "DIRECTOR", "WORKER" -> true;
            case "READER", "REVIEWER" -> !tool.write;
            default -> stageAllows(ROLES.getOrDefault(role, role), tool);
        };
        return visible && permitted && stageAllows(stage, tool)
                && active.stream().allMatch(code -> stageAllows(code, tool));
    }

    private static boolean stageAllows(String code, McpProjectTool tool) {
        return code.isEmpty() || STAGE_CURATED_TOOLS.containsKey(code)
                && (GUIDE.contains(tool) || COMMON.contains(tool) || tool == MEDIA_TRANSFER && UPLOAD_STAGES.contains(code)
                || "MASTER_RELEASE".equals(code) && tool == CRITIQUE_RULE_QUERY
                || "VIDEO_PROMPT".equals(code) && (tool == AESTHETIC_CONTEXT_GET || tool == TASTE_CALIBRATION_PACK_GET)
                || STAGE_CURATED_TOOLS.get(code).contains(tool.toolName()));
    }

    void require(Grant grant, McpProjectTool tool, String checkout) {
        require(grant, tool, checkout, false);
    }

    void require(Grant grant, McpProjectTool tool, String checkout, boolean routed) {
        boolean permitted = allows(grant, tool);
        if (routed && DELEGATES.contains(tool)) {
            var entry = tool == WORKBENCH_CHECKOUT || tool == GOVERNANCE_LEASE_ACQUIRE
                    || tool == SEASON_DAG_CLAIM_NEXT || tool == GOVERNANCE_LEASE_RENEW ? WORK_CLAIM : WORK_SUBSCRIBE;
            permitted = allows(grant, entry);
        }
        if ((tool == WORK_HANDOVER || tool == GENERATION_GET) && !active.isEmpty()
                && active.stream().anyMatch(code -> !canCheckout(code))) {
            throw McpProjectFailure.denied();
        }
        if (!permitted || tool == WORKBENCH_CHECKOUT && !canCheckout(checkout)) {
            throw McpProjectFailure.denied();
        }
    }

    private boolean canCheckout(String checkout) {
        return STAGE_CURATED_TOOLS.containsKey(checkout) && (stage.isEmpty() || stage.equals(checkout))
                && (!STAGE_CURATED_TOOLS.containsKey(profile) || profile.equals(checkout))
                && (!ROLES.containsKey(role) || ROLES.get(role).equals(checkout))
                && (!STAGE_CURATED_TOOLS.containsKey(role) || role.equals(checkout))
                && active.stream().allMatch(checkout::equals);
    }

    McpFacet routed(McpProjectTool tool) {
        if (DELEGATES.contains(tool)) {
            return this;
        }
        return Set.of("BOOTSTRAP", "ORCHESTRATOR").contains(profile)
                ? new McpFacet("", role, stage, active) : this;
    }
}
