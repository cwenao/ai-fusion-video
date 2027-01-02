package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.supervision.DirectorAuditLog;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.security.McpProjectSecurity;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.Grant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import java.util.List;

class McpProjectEndpointTests {
    private final ObjectMapper mapper = new ObjectMapper();
    private final McpProjectTools tools = mock(McpProjectTools.class);
    private final DirectorAuditLog audit = mock(DirectorAuditLog.class);
    private final McpProjectEndpoint endpoint = new McpProjectEndpoint(tools,
            new McpProjectToolSchemas(new CanvasMcpSchemas(), new CanvasJson(mapper)), audit);

    @AfterEach
    void closeEndpoint() {
        endpoint.close();
    }

    @Test
    void rejectsUnsupportedDiscoveryVersionAndAllowsTheSupportedHandshake() throws Exception {
        var discovery = request("""
                {"jsonrpc":"2.0","id":"discover-1","method":"server/discover","params":{"_meta":{
                    "io.modelcontextprotocol/protocolVersion":"2026-07-28",
                    "io.modelcontextprotocol/clientInfo":{"name":"test-client","version":"1.0"},
                    "io.modelcontextprotocol/clientCapabilities":{}
                }}}
                """);
        discovery.addHeader("MCP-Protocol-Version", "2026-07-28");
        discovery.addHeader("Mcp-Method", "server/discover");
        var rejected = send(discovery);
        assertThat(rejected.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(rejected.getContentAsByteArray()).isEmpty();

        var initialized = send(request("""
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{
                    "protocolVersion":"2025-06-18","capabilities":{},
                    "clientInfo":{"name":"test-client","version":"1.0"}
                }}
                """));
        assertThat(initialized.getStatus()).isEqualTo(HttpStatus.OK.value());
        var initialization = mapper.readTree(initialized.getContentAsByteArray()).path("result");
        assertThat(initialization.path("protocolVersion").asText()).isEqualTo("2025-06-18");
        assertThat(initialization.path("capabilities").has("resources")).isTrue();
        assertThat(initialization.path("capabilities").has("prompts")).isTrue();

        var ready = request("""
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                """);
        ready.addHeader("MCP-Protocol-Version", "2025-06-18");
        assertThat(send(ready).getStatus()).isEqualTo(HttpStatus.ACCEPTED.value());

        var list = request("""
                {"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
                """);
        list.addHeader("MCP-Protocol-Version", "2025-06-18");
        var listed = send(list);
        assertThat(listed.getStatus()).isEqualTo(HttpStatus.OK.value());
        var tools = mapper.readTree(listed.getContentAsByteArray()).at("/result/tools");
        assertThat(StreamSupport.stream(tools.spliterator(), false).map(tool -> tool.path("name").asText()))
                .contains("fusion_workspace_get", "fusion_editor_document_list", "fusion_editor_document_get",
                        "fusion_editor_proposal_get", "fusion_production_scene", "fusion_production_take");
    }

    @ParameterizedTest
    @ValueSource(strings = {"resources/list", "resources/templates/list"})
    void discoversFiveReadOnlyProjectResources(String method) throws Exception {
        var probe = request("""
                {"jsonrpc":"2.0","id":"resource-probe","method":"%s","params":{}}
                """.formatted(method));
        probe.addHeader("MCP-Protocol-Version", "2025-06-18");
        var response = send(probe);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        var body = mapper.readTree(response.getContentAsByteArray());
        assertThat(body.path("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(body.path("id").asText()).isEqualTo("resource-probe");
        assertThat(body.path("result").path(method.contains("templates") ? "resourceTemplates" : "resources").size())
                    .isEqualTo(method.contains("templates") ? 6 : 5);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 11})
    void countsFailedCallsAndResourceReadsForBothGrantScopes(long scope) throws Exception {
        long project = scope == 0 ? Long.MAX_VALUE : scope;
        var grant = new Grant("验收凭证", scope, new CanvasActor(8L, null), McpProjectCredentials.READ);
        when(tools.call(any(), eq(grant), anyMap(), any(), anyBoolean()))
                .thenReturn(CallToolResult.builder().isError(true).addTextContent("操作失败").build());
        when(tools.read(eq(grant), anyString())).thenReturn(new ReadResourceResult(List.of()));
        var call = request("""
                {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{
                 "name":"fusion_workspace_get","arguments":{"projectId":"%d"}}}
                """.formatted(project));
        call.setAttribute(McpProjectSecurity.class.getName() + ".grant", grant);
        assertThat(mapper.readTree(send(call).getContentAsByteArray()).at("/result/isError").asBoolean()).isTrue();
        var read = request("""
                {"jsonrpc":"2.0","id":2,"method":"resources/read","params":{"uri":"fusion://%s/runs/snapshots"}}
                """.formatted(scope == 0 ? "projects/" + project : "current"));
        read.setAttribute(McpProjectSecurity.class.getName() + ".grant", grant);
        assertThat(mapper.readTree(send(read).getContentAsByteArray()).has("result")).isTrue();
        when(tools.read(eq(grant), anyString())).thenThrow(McpProjectFailure.missing());
        var failed = request("""
                {"jsonrpc":"2.0","id":3,"method":"resources/read","params":{"uri":"fusion://projects/%d/runs/snapshots"}}
                """.formatted(project));
        failed.setAttribute(McpProjectSecurity.class.getName() + ".grant", grant);
        assertThat(mapper.readTree(send(failed).getContentAsByteArray()).has("error")).isTrue();
        verify(audit, times(3)).externalCall(project, grant.actor());
        verifyNoMoreInteractions(audit);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 11})
    void invalidResourceParamsPreserveRequestIdAndCountOnlyScopedFailures(long scope) throws Exception {
        var grant = new Grant("验收凭证", scope, new CanvasActor(8L, null), McpProjectCredentials.READ);
        var cases = List.of("", "null", "[]", "123", "{}", "{\"uri\":null}", "{\"uri\":123}",
                "{\"uri\":\"\"}", "{\"uri\":\"  \"}");
        for (var params : cases) {
            var read = request("""
                    {"jsonrpc":"2.0","id":"read-probe","method":"resources/read"%s}
                    """.formatted(params.isEmpty() ? "" : ",\"params\":" + params));
            read.setAttribute(McpProjectSecurity.class.getName() + ".grant", grant);
            var response = send(read);
            assertThat(response.getStatus()).as(params).isEqualTo(200);
            var body = mapper.readTree(response.getContentAsByteArray());
            assertThat(body.path("jsonrpc").asText()).isEqualTo("2.0");
            assertThat(body.path("id").asText()).isEqualTo("read-probe");
            assertThat(body.at("/error/code").asInt()).isEqualTo(-32602);
            assertThat(body.at("/error/message").asText()).isNotBlank();
            assertThat(body.toString()).doesNotContain("stackTrace");
        }
        verify(tools, never()).read(any(), any());
        verify(audit, times(scope == 0 ? 0 : cases.size())).externalCall(11L, grant.actor());
        verifyNoMoreInteractions(audit);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 11})
    void missingArgumentsDoNotInventProjectsOrLoseScopedFailures(long scope) throws Exception {
        var grant = new Grant("验收凭证", scope, new CanvasActor(8L, null), McpProjectCredentials.READ);
        when(tools.call(any(), eq(grant), any(), any(), anyBoolean()))
                .thenReturn(CallToolResult.builder().isError(true).addTextContent("参数错误").build());
        var cases = List.of("null", "{}", "{\"projectId\":null}", "{\"projectId\":\"\"}",
                "{\"projectId\":\"9223372036854775808\"}", "{\"projectId\":null,\"project\":\"11\"}");
        for (var args : cases) {
            var call = request("""
                    {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{
                     "name":"fusion_workspace_get","arguments":%s}}
                    """.formatted(args));
            call.setAttribute(McpProjectSecurity.class.getName() + ".grant", grant);
            var result = mapper.readTree(send(call).getContentAsByteArray());
            assertThat(result.at("/result/isError").asBoolean()).as(args).isTrue();
        }
        verify(audit, times(scope == 0 ? 1 : cases.size())).externalCall(11L, grant.actor());
        verifyNoMoreInteractions(audit);
    }

    private MockHttpServletRequest request(String body) {
        var request = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        request.setAttribute(McpProjectSecurity.class.getName() + ".grant",
                new Grant("验收凭证", 11L, new CanvasActor(8L, null), McpProjectCredentials.READ));
        request.addHeader(HttpHeaders.ACCEPT, "application/json, text/event-stream");
        request.setContentType("application/json; charset=UTF-8");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private MockHttpServletResponse send(MockHttpServletRequest request) throws Exception {
        var response = new MockHttpServletResponse();
        endpoint.protocol(request, response);
        return response;
    }
}
