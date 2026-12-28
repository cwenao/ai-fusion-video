package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.system.Role;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.entity.system.UserRole;
import com.stonewu.fusion.mapper.system.RoleMapper;
import com.stonewu.fusion.mapper.system.UserRoleMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import org.junit.jupiter.api.BeforeEach;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

abstract class Wave71aSupport extends SupervisionPhase5IntegrationSupport {
    User owner;
    Fixture f;
    long run;
    String token;

    @BeforeEach
    void prepareProject() {
        owner = user();
        f = fixture(owner, 1);
        token = issue(McpProjectCredentials.READ_WRITE);
        run = labelContext.getBean(ProductionRunRuntimeService.class).createOrGetRun(f.project(),
                new ProductionRunRuntimeService.CreateOrGetRunRequest("work", "E01", "d", "r"), owner.getId()).id();
    }

    String issue(String scope) {
        return mcpCredentials.issue(String.valueOf(f.project()), new CanvasActor(owner.getId(), null),
                "项目凭证", scope, 3600).token();
    }

    String admin() {
        var admin = labelContext.getBean(RoleMapper.class).selectOne(Wrappers.<Role>lambdaQuery()
                .eq(Role::getCode, "admin"));
        var membership = new UserRole();
        membership.setUserId(owner.getId());
        membership.setRoleId(admin.getId());
        labelContext.getBean(UserRoleMapper.class).insert(membership);
        return jwt(owner);
    }

    JsonNode call(String tool, Map<String, ?> fields) throws Exception {
        return invoke(token, tool, fields);
    }

    JsonNode invoke(String credential, String tool, Map<String, ?> fields) throws Exception {
        var args = new HashMap<String, Object>(fields);
        args.put("projectId", Long.toString(f.project()));
        return callMcpRpc(credential, "tools/call", Map.of("name", "fusion_" + tool, "arguments", args))
                .required("structuredContent");
    }

    String claim(String kind, long id) throws Exception {
        var response = call("work_claim", Map.of("tool", "fusion_governance_lease_acquire",
                "requestId", UUID.randomUUID().toString(), "holderId", "worker",
                "arguments", Map.of("targets", List.of(Map.of("targetKind", kind, "targetId", Long.toString(id))))));
        assertThat(response.path("ok").asBoolean()).isTrue();
        return response.at("/data/leases/0/leaseToken").asText();
    }
}
