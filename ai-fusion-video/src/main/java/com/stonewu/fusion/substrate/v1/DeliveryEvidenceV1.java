package com.stonewu.fusion.substrate.v1;

import java.util.Map;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;

/** AFV 来源引用。旧摘要作为原始字符串参加 v1 规范化，两个摘要不可互换。 */
public record DeliveryEvidenceV1(String objectId, String objectVersion, String legacyDigest) {
    private static final String PROJECT = "ai-fusion-video";
    private static final String SCHEME = "afv.delivery_snapshot.v0";
    private static final Set<String> FIELDS = Set.of("sourceProject", "objectId", "objectVersion",
            "legacyDigestScheme", "legacyDigest");

    public DeliveryEvidenceV1 {
        if (!SignOffV1.identifier(objectId) || !SignOffV1.identifier(objectVersion)
                || legacyDigest == null || !legacyDigest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("交付证据标识、版本或摘要无效");
        }
    }

    // 通用验签需识别注册表两端，AFV 的构造和解析只允许本项目。
    static boolean validReference(Object value) {
        if (!(value instanceof Map<?, ?> ref) || !ref.keySet().equals(FIELDS)
                || !ref.values().stream().allMatch(SignOffV1::identifier)
                || !((String) ref.get("legacyDigest")).matches("[0-9a-f]{64}")) {
            return false;
        }
        return PROJECT.equals(ref.get("sourceProject")) && SCHEME.equals(ref.get("legacyDigestScheme"))
                || "mp-tietu".equals(ref.get("sourceProject"))
                && "mp_tietu.effective_manifest.v0".equals(ref.get("legacyDigestScheme"));
    }

    public static DeliveryEvidenceV1 from(Map<?, ?> fields) {
        if (!validReference(fields) || !PROJECT.equals(fields.get("sourceProject"))) {
            throw new IllegalArgumentException("无效的 AFV 交付证据");
        }
        return new DeliveryEvidenceV1((String) fields.get("objectId"), (String) fields.get("objectVersion"),
                (String) fields.get("legacyDigest"));
    }

    public Map<String, String> evidence() {
        return Map.of("sourceProject", PROJECT, "legacyDigestScheme", SCHEME, "objectId", objectId,
                "objectVersion", objectVersion, "legacyDigest", legacyDigest);
    }

    public record Export(Map<String, String> evidence, String canonicalJson, String subjectDigest,
                         Map<String, Object> envelope) {
    }

    public Export export(SignOffV1.MachineSigning signing) {
        String canonical = canonicalJson();
        String digest = digest(canonical);
        return new Export(evidence(), canonical, digest, signing == null ? null : signing.sign(digest));
    }

    public String canonicalJson() {
        return CanonV1.encode(evidence());
    }

    public String subjectDigest() {
        return digest(canonicalJson());
    }

    private static String digest(String canonical) {
        return "sha256:" + CanonV1.sha256(canonical.getBytes(UTF_8));
    }
}
