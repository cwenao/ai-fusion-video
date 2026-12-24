import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import vm from "node:vm";
import ts from "typescript";

function load(relative) {
  const file = new URL(relative, import.meta.url);
  const compiled = ts.transpileModule(fs.readFileSync(file, "utf8"), {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
  }).outputText;
  const loaded = { exports: {} };
  vm.runInThisContext(`(function(module,exports){${compiled}\n})`)(loaded, loaded.exports);
  return loaded.exports;
}

const { apiConfigIssue, aiModelIssue, skillFormIssue, mcpFormIssue, parseMcpLines, httpAddressIssue } =
  load("../lib/settings/form-validation.ts");
const { changedSettings, emptyConfigs } =
  load("../app/(dashboard)/settings/general/_components/general-settings-types.ts");
const cloudFields = [{ key: "apiKey", label: "API 密钥", required: true }];

test("保存其他通用设置不会覆盖另一位管理员刚修改的本地 Agent 开关", () => {
  const enabled = { ...emptyConfigs, local_agent_enabled: true, mail_password: "unchanged" };
  assert.deepEqual(changedSettings({ ...enabled, mail_ssl: true }, enabled), { mail_ssl: "true" });
  const disabled = { ...enabled, local_agent_enabled: false };
  assert.deepEqual(changedSettings(disabled, enabled), { local_agent_enabled: "false" });
  assert.deepEqual(changedSettings(enabled, disabled), { local_agent_enabled: "true" });
});

test("API config requires a key unless an explicit keyless local endpoint is supplied", () => {
  const config = { name: "Local", platform: "openai_compatible" };
  assert.equal(apiConfigIssue(config, cloudFields, false)?.field, "api-field-apiKey");
  assert.equal(apiConfigIssue(config, cloudFields, true)?.field, "api-field-apiUrl");
  assert.equal(apiConfigIssue({ ...config, apiUrl: "http://localhost:18096" }, cloudFields, true), null);
  assert.equal(apiConfigIssue({ ...config, platform: "gemini" }, cloudFields, true)?.field, "api-field-apiKey");
});

test("API addresses reject malformed, non HTTP and embedded credentials while Vertex regions remain valid", () => {
  for (const value of ["example.com", "file:///tmp/model", "https://user:secret@example.com"]) {
    assert.ok(httpAddressIssue(value, "服务地址"));
  }
  assert.equal(httpAddressIssue("https://example.com/v1", "服务地址"), null);
  assert.equal(apiConfigIssue({ name: "Vertex", platform: "vertex_ai", appId: "project", apiUrl: "us-central1" }, [{ key: "appId", label: "项目 ID", required: true }], false), null);
  assert.equal(apiConfigIssue({ name: "Vertex Key", platform: "vertex_ai_api_key", apiKey: "fixture", apiUrl: "global" }, cloudFields, false), null);
  assert.equal(apiConfigIssue({ name: "Vertex Key", platform: "vertex_ai_api_key", appSecret: "stored-json" }, cloudFields, false)?.field, "api-field-apiKey");
});

test("API proxy validates port and credentials only when enabled", () => {
  const config = { name: "Proxy", platform: "ollama", proxyType: "http", proxyHost: "localhost" };
  for (const proxyPort of [undefined, 0, 1.5, 65536]) {
    assert.equal(apiConfigIssue({ ...config, proxyPort }, [], false)?.field, "api-proxy-port");
  }
  assert.equal(apiConfigIssue({ ...config, proxyPort: 7890, proxyPassword: "secret" }, [], false)?.field, "api-proxy-user");
  assert.equal(apiConfigIssue({ ...config, proxyPort: 7890 }, [], false), null);
  assert.equal(apiConfigIssue({ ...config, proxyType: "none" }, [], false), null);
});

test("AI model validation reports missing fields, protocol gaps, ComfyUI conflicts, and invalid dirty JSON", () => {
  const valid = {
    name: "Claude Sonnet",
    code: "claude-sonnet-4-5",
    apiConfigId: 1,
    protocolConfigured: true,
    requiresComfyUiWorkflow: false,
    comfyUiCapabilityValid: true,
    modelTypeLabel: "文字生成",
  };
  assert.equal(aiModelIssue(valid), null);
  assert.equal(aiModelIssue({ ...valid, name: "  " })?.field, "model-name");
  assert.equal(aiModelIssue({ ...valid, code: "" })?.field, "model-code");
  assert.equal(aiModelIssue({ ...valid, apiConfigId: undefined })?.field, "model-api");
  assert.equal(aiModelIssue({ ...valid, protocolConfigured: false })?.field, "model-protocol");
  assert.equal(
    aiModelIssue({ ...valid, requiresComfyUiWorkflow: true, comfyuiWorkflowId: undefined })?.field,
    "comfyui-workflow",
  );
  assert.equal(
    aiModelIssue({ ...valid, requiresComfyUiWorkflow: true, comfyuiWorkflowId: 7, comfyUiCapabilityValid: false })?.field,
    "comfyui-workflow",
  );
  assert.equal(
    aiModelIssue({ ...valid, rawJsonDirty: true, rawJsonDraft: "{bad" })?.field,
    "model-raw-json",
  );
  assert.equal(
    aiModelIssue({ ...valid, rawJsonDirty: true, rawJsonDraft: "[1,2]" })?.field,
    "model-raw-json",
  );
  assert.equal(
    aiModelIssue({ ...valid, rawJsonDirty: true, rawJsonDraft: '{"temperature":0.6}' }),
    null,
  );
});

test("Skill names and code point limits agree with the server including existing legacy names", () => {
  const skill = { name: "scene-review", displayName: "连续性检查", description: "检查镜头", content: "# 工作步骤" };
  assert.equal(skillFormIssue(skill), null);
  for (const name of ["Scene-Review", "scene--review", "scene_review", "-review", "review-"]) {
    assert.equal(skillFormIssue({ ...skill, name })?.field, "skill-name");
  }
  assert.equal(skillFormIssue({ ...skill, name: "old_skill" }, "old_skill"), null);
  assert.equal(skillFormIssue({ ...skill, displayName: "😀".repeat(64) }), null);
  assert.equal(skillFormIssue({ ...skill, displayName: "😀".repeat(65) })?.field, "skill-display-name");
  assert.equal(skillFormIssue({ ...skill, description: "文".repeat(1025) })?.field, "skill-description");
});

test("MCP line parsing preserves colons, rejects duplicates and never echoes secret values in errors", () => {
  assert.deepEqual(parseMcpLines("Authorization: Bearer test\nurl: https://example.com\n\n"), { Authorization: "Bearer test", url: "https://example.com" });
  assert.throws(() => parseMcpLines("invalid-secret-value"), error => !error.message.includes("invalid-secret-value") && error.message.includes("第 1 行"));
  assert.throws(() => parseMcpLines("tenant: one\ntenant: two"), /第 2 行/);
  assert.equal(Object.getPrototypeOf(parseMcpLines("__proto__: value")), Object.prototype);
});

test("MCP reports the first invalid field without submitting remote configuration", () => {
  const form = { name: "test", url: "https://example.com/mcp", headers: "", queryParams: "", timeoutSeconds: "120", initializationTimeoutSeconds: "30" };
  assert.equal(mcpFormIssue(form), null);
  assert.equal(mcpFormIssue({ ...form, name: "" })?.field, "mcp-name");
  assert.equal(mcpFormIssue({ ...form, url: "mcp.example.com" })?.field, "mcp-url");
  assert.equal(mcpFormIssue({ ...form, headers: "secret" })?.field, "mcp-headers");
  assert.equal(mcpFormIssue({ ...form, timeoutSeconds: "601" })?.field, "mcp-timeout");
  assert.equal(mcpFormIssue({ ...form, initializationTimeoutSeconds: "0" })?.field, "mcp-init-timeout");
});

test("Renaming a storage config does not submit unchanged empty location or credential fields", () => {
  const source = fs.readFileSync(new URL("../lib/settings/storage-form.ts", import.meta.url), "utf8");
  const code = ts.transpileModule(source, { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS } }).outputText;
  const storage = { exports: {} };
  vm.runInThisContext(`(function(module,exports){${code}\n})`)(storage, storage.exports);
  const original = { id: 1, name: "旧名称", type: "local", basePath: "/data", endpoint: "", bucketName: "", region: "", secretKey: "" };
  assert.deepEqual(storage.exports.storageUpdatePayload({ ...original, name: "新名称" }, original), { id: 1, name: "新名称" });
  assert.deepEqual(storage.exports.storageUpdatePayload({ ...original, basePath: "/new-data" }, original), { id: 1, name: "旧名称", basePath: "/new-data" });
  const s3 = { ...original, type: "s3", customDomain: "https://cdn.example.com" };
  assert.deepEqual(storage.exports.storageUpdatePayload({ ...s3, customDomain: "" }, s3), { id: 1, name: "旧名称", customDomain: "" });
});

test("编辑已保存的凭据只提交替换值或明确的清空指令，连接测试保留配置编号", () => {
  const { credentialPayload, storedCredentialHint } = load("../lib/settings/form-validation.ts");
  const saved = { id: 42, hasApiKey: true, hasProxyPassword: true, hasAppSecret: true };
  const form = { id: 42, name: "rename", platform: "openai_compatible", apiKey: " ", appSecret: "", proxyPassword: "" };
  assert.equal(apiConfigIssue(form, cloudFields, false, saved), null);
  assert.equal(storedCredentialHint(true, false), "已配置（****），留空保留");
  assert.equal(storedCredentialHint(true, true), "保存后清空");
  const submit = (patch) => JSON.parse(JSON.stringify(credentialPayload({ ...form, ...patch }, false)));
  assert.deepEqual(submit({}), { id: 42, name: "rename", platform: "openai_compatible" });
  assert.equal(submit({ apiKey: "new-key" }).apiKey, "new-key");
  assert.equal(submit({ clearProxyPassword: true }).clearProxyPassword, true);
  assert.equal(submit({ clearAppSecret: true }).clearAppSecret, true);
  assert.equal(submit({ apiKey: "****" }).apiKey, undefined);
  assert.equal(credentialPayload(form, true).clearApiKey, true);
  assert.equal(credentialPayload(form, true, true).clearApiKey, undefined);
});

test("邮件密码留空不提交，输入新密码才替换", () => {
  assert.deepEqual(changedSettings({ ...emptyConfigs, mail_password: " " }, emptyConfigs), {});
  assert.deepEqual(changedSettings({ ...emptyConfigs, mail_password: "replacement" }, emptyConfigs),
    { mail_password: "replacement" });
});

test("关闭代理或取消认证清空旧密码，保留用户名时不改密文", () => {
  const { credentialPayload } = load("../lib/settings/form-validation.ts");
  const saved = { hasProxyPassword: true };
  const config = { id: 5, name: "代理", proxyType: "http", proxyHost: "node", proxyPort: 8188 };
  const noUser = { ...config, proxyUsername: " " };
  assert.equal(apiConfigIssue(noUser, [], false, saved), null);
  assert.equal(credentialPayload(noUser, false).clearProxyPassword, true);
  const disabled = credentialPayload({ ...config, proxyType: "none", proxyPassword: "draft" }, false);
  assert.equal(disabled.clearProxyPassword, true);
  assert.equal(disabled.proxyPassword, undefined);
  assert.equal(credentialPayload({ ...config, proxyUsername: "user" }, false).clearProxyPassword, undefined);
  assert.equal(apiConfigIssue({ ...noUser, proxyPassword: "new" }, [], false, saved)?.field, "api-proxy-user");
});

test("存储和订阅只提交原始新凭据，切换本地或清空时不携带草稿", () => {
  const { newCredential, storageCredentialPayload } = load("../lib/settings/form-validation.ts");
  const wire = (form) => JSON.parse(JSON.stringify(storageCredentialPayload(form)));
  for (const mask of ["  ", "****", "1234****5678", "••••"]) {
    assert.equal(newCredential(mask), undefined);
    assert.deepEqual(wire({ type: "s3", accessKey: mask, secretKey: mask }), { type: "s3" });
  }
  assert.equal(newCredential("  rotated  "), "  rotated  ");
  const keys = { accessKey: "new-id", secretKey: "new-secret" };
  assert.deepEqual(wire({ type: "local", ...keys }), { type: "local" });
  assert.deepEqual(wire({ type: "s3", ...keys, clearAccessKey: true }),
    { type: "s3", clearAccessKey: true, secretKey: "new-secret" });
  assert.deepEqual(wire({ type: "s3", ...keys, clearSecretKey: true }),
    { type: "s3", clearSecretKey: true, accessKey: "new-id" });
});
