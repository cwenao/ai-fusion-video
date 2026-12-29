package com.stonewu.fusion.substrate.v1;

import java.time.Instant;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// 依据 yinghuo-substrate dce79e50 的 Java 参考实现适配。
public final class SignOffV1 {
    public enum InvocationOutcome {
        APPLIED, REPLAY, ALREADY_DECIDED, REJECTED_STALE, REJECTED_CONFLICT, REJECTED_FORBIDDEN
    }
    public enum EvidenceState {
        PENDING, PARTIALLY_APPROVED, APPROVED, IN_FLIGHT, CONSUMED, PENDING_RECONCILE,
        VETOED, INVALIDATED, REVOKED
    }
    public static final String DOMAIN = "yinghuo.signoff.v1\n";
    static final String SINGLE = "SINGLE_HUMAN", DUAL = "ORTHOGONAL_DUAL_HUMAN", MACHINE = "MACHINE_ONLY";
    static final Map<String, Set<String>> ROLES = Map.of(
        SINGLE, Set.of("CEO"), DUAL, Set.of("CEO", "BIOFOOD_CSO"), MACHINE, Set.of("SERVICE"));
    static final Set<String> FIELDS = Set.of("version", "purpose", "audience", "subjectDigest",
        "decision", "nonce", "alg", "kid", "policyRef", "issuedAt", "expiresAt", "signature");

    /** 密钥由可信调用方注入，只用于机器导出，绝不从信封中获取。 */
    public static final class MachineSigning {
        private final String kid;
        private final byte[] key;
        private final String nonce;
        private final long issuedAt;
        private final long expiresAt;

        public MachineSigning(String kid, byte[] key, String nonce, long issuedAt, long expiresAt) {
            if (!identifier(kid) || key == null || key.length != 32
                    || nonce == null || !nonce.matches("[A-Za-z0-9._:-]{8,128}")
                    || CanonV1.integer(issuedAt) >= CanonV1.integer(expiresAt)) {
                throw new IllegalArgumentException("机器签发参数无效");
            }
            this.kid = kid;
            this.key = key.clone();
            this.nonce = nonce;
            this.issuedAt = issuedAt;
            this.expiresAt = expiresAt;
        }

        Map<String, Object> sign(String subjectDigest) {
            long now = Instant.now().getEpochSecond();
            if (now < issuedAt || now >= expiresAt) {
                throw new IllegalArgumentException("当前时间不在签发有效期内");
            }
            var envelope = new HashMap<String, Object>();
            envelope.put("version", "1.0");
            envelope.put("purpose", "delivery_evidence_export");
            envelope.put("audience", "mp-tietu");
            envelope.put("subjectDigest", subjectDigest);
            envelope.put("policyRef", Map.of("version", "1.0", "minimum", MACHINE));
            envelope.put("decision", "EXPORT_ONLY");
            envelope.put("nonce", nonce);
            envelope.put("alg", "HMAC-SHA256");
            envelope.put("kid", kid);
            envelope.put("issuedAt", issuedAt);
            envelope.put("expiresAt", expiresAt);
            envelope.put("signature", HexFormat.of().formatHex(CryptoV1.machineMac(key, message(envelope))));
            return Map.copyOf(envelope);
        }
    }

    public static byte[] message(Map<String, Object> env) {
        var payload = new HashMap<>(env);
        payload.remove("signature");
        return (DOMAIN + CanonV1.encode(payload)).getBytes(UTF_8);
    }

    static boolean identifier(Object obj) {
        return obj instanceof String s && s.matches("[A-Za-z0-9._:-]{1,128}");
    }

    public static Map<String, Object> authenticate(Map<String, Object> env, Map<String, Object> ctx,
            Map<String, Object> trust, long now) {
        try {
            if (!env.keySet().equals(FIELDS) || !"1.0".equals(env.get("version"))) {
                return null;
            }
            var ref = CanonV1.map(env.get("policyRef"));
            String policy = (String)ref.get("minimum");
            Map<String, Object> expected = DUAL.equals(policy)
                ? Map.of("version", "1.0", "minimum", DUAL, "requiredRoles", List.of("CEO", "BIOFOOD_CSO"),
                         "distinctPersons", true, "veto", "ANY")
                : Map.of("version", "1.0", "minimum", policy);
            if (!ref.equals(expected)) {
                return null;
            }
            for (String k : List.of("purpose", "audience", "subjectDigest", "policyRef")) {
                if (!env.get(k).equals(ctx.get(k))) {
                    return null;
                }
            }
            if (!Set.of("mp-tietu", "ai-fusion-video", "yinghuo-audit").contains(env.get("audience"))) {
                return null;
            }
            Object sub = env.get("subjectDigest");
            if (!DeliveryEvidenceV1.validReference(sub) && !(sub instanceof String s && s.matches("sha256:[0-9a-f]{64}"))) {
                return null;
            }
            if (!identifier(env.get("kid")) || !((String)env.get("nonce")).matches("[A-Za-z0-9._:-]{8,128}")) {
                return null;
            }
            if (CanonV1.integer(env.get("issuedAt")) > CanonV1.integer(now) || now >= CanonV1.integer(env.get("expiresAt"))) {
                return null;
            }
            var actor = CanonV1.map(trust.get(env.get("kid")));
            if (!ROLES.get(policy).contains(actor.get("role")) || !identifier(actor.get("person"))) {
                return null;
            }
            String purpose = (String)env.get("purpose"), decision = (String)env.get("decision");
            String signature = (String)env.get("signature");
            boolean ok;
            if (MACHINE.equals(policy)) {
                if (!(purpose.equals("machine_callback") && decision.equals("APPROVE"))
                        && !(purpose.equals("delivery_evidence_export") && decision.equals("EXPORT_ONLY"))) {
                    return null;
                }
                ok = "HMAC-SHA256".equals(env.get("alg")) && CryptoV1.verifyMac(
                    CryptoV1.unhex((String)actor.get("testSecret"), 32), message(env), signature);
            } else {
                if (purpose.equals("human_signoff")) {
                    if (!Set.of("APPROVE", "VETO").contains(decision)) {
                        return null;
                    }
                } else if (!purpose.equals("reconcile") || !decision.equals("CONFIRM_UNWRITTEN")
                        || !SINGLE.equals(policy)) {
                    return null;
                }
                ok = "Ed25519".equals(env.get("alg")) && CryptoV1.verify(
                    CryptoV1.unhex((String)actor.get("spki"), 44), message(env), signature);
            }
            return ok ? actor : null;
        } catch (IllegalArgumentException | ClassCastException | NullPointerException ex) {
            return null;
        }
    }

    private final Map<String, Object> context, trust;
    private final Map<Object, String> callbacks = new HashMap<>();
    private final Map<Object, Object> approvals = new HashMap<>();
    private EvidenceState state = EvidenceState.PENDING;
    public record Invalidation(long at, EvidenceState state) {}
    private final List<Invalidation> invalidations = new ArrayList<>();

    public List<Invalidation> invalidations() {
        return List.copyOf(invalidations);
    }

    public SignOffV1(Map<String, Object> context, Map<String, Object> trust) {
        this.context = context;
        this.trust = trust;
    }

    public EvidenceState state() {
        return state;
    }

    public int callbackCount() {
        return callbacks.size();
    }

    public InvocationOutcome apply(Map<String, Object> env, long now, boolean stale) {
        var actor = authenticate(env, context, trust, now);
        if (actor == null) {
            return InvocationOutcome.REJECTED_FORBIDDEN;
        }
        Object nonce = env.get("nonce");
        if (callbacks.containsKey(nonce)) {
            return callbacks.get(nonce).equals(CanonV1.encode(env))
                    ? InvocationOutcome.REPLAY : InvocationOutcome.REJECTED_CONFLICT;
        }
        if (state != EvidenceState.PENDING && state != EvidenceState.PARTIALLY_APPROVED) {
            return InvocationOutcome.ALREADY_DECIDED;
        }
        if (stale) {
            state = EvidenceState.INVALIDATED;
            invalidations.add(new Invalidation(now, state));
            return InvocationOutcome.REJECTED_STALE;
        }
        Object role = actor.get("role"), person = actor.get("person");
        if (approvals.entrySet().stream().anyMatch(e -> !e.getKey().equals(role) && e.getValue().equals(person))) {
            return InvocationOutcome.REJECTED_FORBIDDEN;
        }
        if ("VETO".equals(env.get("decision"))) {
            state = EvidenceState.VETOED;
        } else if (approvals.containsKey(role)) {
            return InvocationOutcome.REJECTED_CONFLICT;
        } else {
            approvals.put(role, person);
            state = approvals.keySet().equals(ROLES.get(CanonV1.map(env.get("policyRef")).get("minimum")))
                ? EvidenceState.APPROVED : EvidenceState.PARTIALLY_APPROVED;
        }
        callbacks.put(nonce, CanonV1.encode(env));
        return InvocationOutcome.APPLIED;
    }
}
