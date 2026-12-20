package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.editor.EditorDocuments;
import com.stonewu.fusion.service.editor.EditorProposals;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.production.*;
import com.stonewu.fusion.service.production.ProductionProtocol.*;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
class McpProjectProduction {
    private final CanvasJson json;
    private final Validator validator;
    private final ProductionInbox inbox;
    private final ProductionPlans plans;
    private final ShotSelections selections;
    private final EditorProposals proposals;
    private final EditorDocuments documents;
    private final StudioAgents agents;

    // 以 OpenAPI 0.2.0 为基础，扩展分段预检。制作参数由 REST 与 MCP 共用的 DTO 校验。
    static Map<String, Object> schema(String name) {
        try (var input = new ClassPathResource("production/" + name + ".json").getInputStream()) {
            return new ObjectMapper().readValue(input, new TypeReference<>() {
            });
        } catch (IOException error) {
            throw new IllegalStateException("无法加载制作工具协议", error);
        }
    }

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args, String key) {
        var s = new Scope(grant.projectId(), grant.actor(), key, null, null);
        return switch (tool) {
            case PRODUCTION_SCENE -> {
                var version = new Version(args.required("sceneId").asText(), args.required("expectedVersion").intValue());
                var desk = json.object(inbox.list(s, version, args.path("page").asInt(1),
                        args.path("planPage").asInt(1)));
                for (var row : desk.required("takes")) {
                    ((ObjectNode) row).remove("index");
                }
                yield desk;
            }
            case PRODUCTION_CAPABILITIES -> json.object(plans.capabilities(s));
            case PRODUCTION_TAKE -> json.object(inbox.detail(s, args.required("takeId").textValue()));
            case EDITOR_CAMERA_LIST -> json.object(agents.list(s, args.required("documentId").asText(), grant.credentialId()));
            case EDITOR_CAMERA_SUGGEST -> json.object(agents.suggest(s, grant.credentialId(), args.required("pageId").asText(),
                    args.required("revision").intValue(), new StudioAgents.Camera(args.required("view").intValue(),
                            args.has("extras") ? args.get("extras").intValue() : null,
                            args.path("motion").textValue(), args.path("light").textValue())));
            case PRODUCTION_EXECUTE -> json.object(plans.execute(s, new Version(args.required("planId").asText(),
                    args.required("planVersion").intValue()), args.required("snapshotDigest").asText(), grant.credentialId()));
            case PRODUCTION_PLAN -> {
                var result = json.object(plans.plan(s, parse(args, "plan", PlanRequest.class)));
                result.remove("previewReceipt");
                yield result;
            }
            case PRODUCTION_PROPOSE -> json.object(selections.select(s, parse(args, "selection", Selection.class)));
            case EDITOR_DOCUMENT_LIST -> json.object(documents.shared(s, args.required("subjectKind").textValue(),
                    McpProjectValues.id(args, "subjectId"), args.path("cursor").textValue()));
            case EDITOR_DOCUMENT_GET -> json.object(documents.summary(s, args.required("documentId").textValue(),
                    args.required("revision").intValue()));
            case EDITOR_PROPOSAL_GET -> json.object(proposals.inspect(s, args.required("proposalId").textValue(), true));
            default -> throw denied();
        };
    }

    private <T> T parse(ObjectNode args, String field, Class<T> type) {
        var input = json.read(args.required(field).toString(), type);
        if (!validator.validate(input).isEmpty()) {
            throw invalid("请核对制作参数和数量上限");
        }
        return input;
    }
}
