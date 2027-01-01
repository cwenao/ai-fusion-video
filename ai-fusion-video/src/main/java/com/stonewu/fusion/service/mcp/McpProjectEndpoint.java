package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.supervision.DirectorAuditLog;
import io.modelcontextprotocol.spec.McpSchema.*;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import reactor.core.publisher.Mono;
import java.util.Arrays;
import java.util.stream.Collectors;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse.JSONRPCError;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.*;
import io.modelcontextprotocol.util.DefaultMcpUriTemplateManager;
import com.stonewu.fusion.service.supervision.phase2b.ProjectReadModel;
import java.util.List;
import com.stonewu.fusion.security.McpProjectSecurity;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.Grant;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

@RestController
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectEndpoint {
    private static final String GRANT_KEY = "projectGrant";
    private static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";
    private final HttpServletStatelessServerTransport transport;
    private final McpStatelessSyncServer server;
    private final DirectorAuditLog audit;

    private static final Map<String, String> PROMPTS = Map.of(
            "fusion_prompt_kickoff", "读取当前批次快照、开拍缺口和账本，列出单集开工顺序、听审及预演待批项。",
            "fusion_prompt_retake_resume", "核对切代来源、已确认游标与血缘标脏范围，列出补拍目标和重新领取步骤。未知扣费交人工核账。",
            "fusion_prompt_self_heal_review", "汇总原缺陷与邻镜复验、模型分级、跨分支轮数和同码熔断，生成待人工裁决简报。");

    // SDK 的工具注册表为进程共享，按请求裁剪发现结果，绝不改写全局注册。
    private final class FilteredTransport implements McpStatelessServerTransport {
        @Override
        public void setMcpHandler(McpStatelessServerHandler handler) {
            transport.setMcpHandler(new McpStatelessServerHandler() {
                @Override
                public Mono<JSONRPCResponse> handleRequest(McpTransportContext context, JSONRPCRequest request) {
                    if ("resources/read".equals(request.method()) && (!(request.params() instanceof Map<?, ?> params)
                            || !(params.get("uri") instanceof String uri) || uri.isBlank())) {
                        recordCall((Grant) context.get(GRANT_KEY), null);
                        return Mono.just(new JSONRPCResponse(request.jsonrpc(), request.id(), null,
                                new JSONRPCError(-32602, "Invalid params", null)));
                    }
                    var result = handler.handleRequest(context, request);
                    if (!"tools/list".equals(request.method())) {
                        return result;
                    }
                    var facet = (McpFacet) context.get("facet");
                    var grant = (Grant) context.get(GRANT_KEY);
                    var names = Arrays.stream(McpProjectTool.values()).filter(t -> facet.allows(grant, t))
                            .map(McpProjectTool::toolName).collect(Collectors.toSet());
                    return result.map(response -> {
                        if (response.result() instanceof ListToolsResult list) {
                            var filtered = list.tools().stream().filter(t -> names.contains(t.name())).toList();
                            return new JSONRPCResponse(response.jsonrpc(), response.id(),
                                    new ListToolsResult(filtered, list.nextCursor(), list.meta()), null);
                        }
                        return response;
                    });
                }

                @Override
                public Mono<Void> handleNotification(McpTransportContext context, JSONRPCNotification notification) {
                    return handler.handleNotification(context, notification);
                }
            });
        }

        @Override
        public Mono<Void> closeGracefully() {
            return transport.closeGracefully();
        }
    }

    McpProjectEndpoint(McpProjectTools tools, McpProjectToolSchemas schemas, DirectorAuditLog audit) {
        this.audit = audit;
        var mapper = McpJsonDefaults.getMapper();
        transport = HttpServletStatelessServerTransport.builder().jsonMapper(mapper)
                .messageEndpoint(McpProjectSecurity.ENDPOINT)
                .contextExtractor(request -> {
                    var grant = McpProjectSecurity.grant(request);
                    return McpTransportContext.create(Map.of(GRANT_KEY, grant,
                            "facet", McpFacet.parse(request, tools.activeStages(grant)),
                            "compact", "compact".equals(request.getHeader("X-Fusion-Envelope"))));
                })
                .build();
        var specification = McpServer.sync(new FilteredTransport()).jsonMapper(mapper).serverInfo("fusion-project-mcp", "1.0.0")
                .uriTemplateManagerFactory(QueryTemplate::new)
                .capabilities(ServerCapabilities.builder().tools(false).resources(false, false).prompts(false).build())
                .requestTimeout(Duration.ofSeconds(30));
        specification.resourceTemplates(new SyncResourceTemplateSpecification(
                new ResourceTemplate(McpMediaTransferService.TEMPLATE, "media/chunks", "读取原件分块", "application/json", null),
                (context, request) -> read(tools, (Grant) context.get(GRANT_KEY), request.uri())));
        for (String path : ProjectReadModel.PATHS) {
            String template = "fusion://projects/{projectId}/" + path;
            specification.resourceTemplates(new SyncResourceTemplateSpecification(
                    new ResourceTemplate(template, path, "项目只读数据", "application/json", null),
                    (context, request) -> read(tools, (Grant) context.get(GRANT_KEY), request.uri())));
            specification.resources(new SyncResourceSpecification(
                    new Resource("fusion://current/" + path, path, "当前项目只读数据", "application/json", null),
                    (context, request) -> read(tools, (Grant) context.get(GRANT_KEY), request.uri())));
        }
        PROMPTS.forEach((name, text) -> specification.prompts(new SyncPromptSpecification(
                new Prompt(name, text, List.of()), (context, request) -> new GetPromptResult(text,
                List.of(new PromptMessage(Role.USER, new TextContent("仅作只读分析，不执行写入或审批。" + text)))))));
        for (var operation : McpProjectTool.values()) {
            var contract = Tool.builder().name(operation.toolName()).description(operation.description)
                    .inputSchema(mapper, schemas.contract(operation).wire())
                    .annotations(new ToolAnnotations(null, !operation.write, operation.canReplaceContent(), true, false, false))
                    .build();
            specification.toolCall(contract,
                    (context, request) -> {
                        var grant = (Grant) context.get(GRANT_KEY);
                        var args = request.arguments();
                        recordCall(grant, requestedProject(args));
                        return tools.call(operation, grant, args, (McpFacet) context.get("facet"),
                                Boolean.TRUE.equals(context.get("compact")));
                    });
        }
        server = specification.build();
    }

    private static Object requestedProject(Map<String, Object> arguments) {
        if (arguments == null) {
            return null;
        }
        Object id = arguments.get("projectId");
        return id == null ? arguments.get("project") : id;
    }

    private void recordCall(Grant grant, Object requested) {
        long project = grant.projectId();
        if (project == 0) {
            if (requested == null) {
                return;
            }
            String id = requested.toString();
            if (!id.matches("[1-9][0-9]{0,18}")
                    || id.length() == 19 && id.compareTo(Long.toString(Long.MAX_VALUE)) > 0) {
                return;
            }
            project = Long.parseLong(id);
        }
        audit.externalCall(project, grant.actor());
    }

    private ReadResourceResult read(McpProjectTools tools, Grant grant, String uri) {
        try {
            String[] path = uri.split("/", 5);
            recordCall(grant, path.length == 5 && "projects".equals(path[2]) ? path[3] : null);
            return tools.read(grant, uri);
        } catch (McpProjectFailure failure) {
            throw new McpError(new JSONRPCError(failure.getCode(), failure.getErrorCode(),
                    Map.of("message", failure.getMessage(), "details", failure.getDetails())));
        }
    }

    @RequestMapping(McpProjectSecurity.ENDPOINT)
    public void protocol(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        String protocolVersion = request.getHeader(PROTOCOL_VERSION_HEADER);
        if (HttpMethod.POST.matches(request.getMethod()) && protocolVersion != null
                && !transport.protocolVersions().contains(protocolVersion)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        transport.service((ServletRequest) request, response);
    }

    private static class QueryTemplate extends DefaultMcpUriTemplateManager {
        QueryTemplate(String template) {
            super(template);
        }

        @Override
        public boolean matches(String uri) {
            return uri != null && super.matches(uri.split("\\?", 2)[0]);
        }
    }

    @PreDestroy
    void close() {
        server.close();
    }
}
