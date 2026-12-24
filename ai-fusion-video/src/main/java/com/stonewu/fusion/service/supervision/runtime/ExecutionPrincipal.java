package com.stonewu.fusion.service.supervision.runtime;

/** 仅由认证适配器构造，禁止作为请求 DTO。 */
public record ExecutionPrincipal(long userId, Long teamId, String credentialId) {
    public String key() {
        String actor = "u:" + userId + ":t:" + (teamId == null ? 0 : teamId);
        return credentialId == null ? "web:" + actor : "mcp:" + actor + ":c:" + credentialId;
    }
}
