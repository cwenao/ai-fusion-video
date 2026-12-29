package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.director.ExternalCallback;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.director.ExternalCallbackMapper;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.ComplianceSignOffGate.Decision;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService.Stale;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService.Ticket;
import com.stonewu.fusion.service.supervision.OrcaApprovalBridge;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import com.stonewu.fusion.substrate.v1.CanonV1;
import com.stonewu.fusion.substrate.v1.CryptoV1;
import com.stonewu.fusion.substrate.v1.DeliveryEvidenceV1;
import com.stonewu.fusion.substrate.v1.DeliveryEvidenceV1.Export;
import com.stonewu.fusion.substrate.v1.SignOffV1;
import com.stonewu.fusion.substrate.v1.SignOffV1.MachineSigning;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.NamedParameterSpec;
import java.time.Instant;
import java.util.*;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;

@TestPropertySource(properties = "app.supervision.orca.poll-ms=3600000")
class SubstrateV1ProductionWiringIT extends CommercialSignOffSupport {
    private static final Path BUNDLE = Path.of("src/test/resources/yinghuo-substrate/v1/bundle");
    private static final String MACHINE = "demo-service";
    private static final String HUMAN = "demo-ceo";
    private static final HexFormat HEX = HexFormat.of();
    private final String secret = UUID.randomUUID().toString();

    @Autowired DecisionInboxMapper inbox;
    @Autowired ExternalCallbackMapper callbacks;
    @Autowired OrcaApprovalBridge bridge;
    @Autowired PlatformTransactionManager transactions;

    private Ticket submit() throws Exception {
        prepare(true);
        server.createContext("/review", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(204, -1);
            }
        });
        String jwt = admin();
        String path = "/api/supervision/projects/" + f.project() + "/external-approvals/";
        assertThat(rawRequest(jwt, "PUT", path + "channel", Map.of("enabled", true, "secretKey", secret,
                "targetUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/review")).statusCode()).isEqualTo(200);
        for (var role : List.of("MANAGER", "COMPLIANCE")) {
            var binding = Map.of("enabled", true, "externalId", role, "roleCode", role,
                    "userId", role.equals("MANAGER") ? owner.getId() : cso.getId());
            assertThat(rawRequest(jwt, "PUT", path + "bindings", binding).statusCode()).isEqualTo(200);
        }
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        bridge.dispatch();
        return ticket;
    }

    private String body(Ticket ticket, boolean director) throws Exception {
        var row = inbox.selectOne(Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getProjectId, f.project())
                .eq(DecisionInboxEntity::getCategory, director ? "DELIVERY_SNAPSHOT" : "COMPLIANCE_REVIEW")
                .eq(DecisionInboxEntity::getTargetId, ticket.deliverySnapshotId()));
        return mapper.writeValueAsString(new OrcaApprovalBridge.Callback(UUID.randomUUID().toString(),
                Instant.now().getEpochSecond(), director ? "MANAGER" : "COMPLIANCE", row.getId(), row.getVersion(),
                row.getTargetVersion(), row.getDependencyDigest(), director ? "SIGN_DELIVERY" : "APPROVE_COMPLIANCE", null));
    }

    private String callback(String raw) {
        String signature = WebhookUrlValidator.signHmacSha256(secret, f.project() + "." + raw);
        return bridge.callback(f.project(), signature, raw).outcome();
    }

    private long received() {
        return callbacks.selectCount(Wrappers.<ExternalCallback>lambdaQuery().eq(ExternalCallback::getProjectId, f.project()));
    }

    private Export direct(Ticket ticket, MachineSigning signing) {
        return delivery.exportEvidenceV1(f.project(), f.episode(), ticket, signing);
    }

    private Export external(String raw, Ticket ticket, MachineSigning signing) {
        return bridge.exportEvidenceV1(f.project(), raw, ticket, signing);
    }

    @Test
    void onlyCommittedDualSignaturesAndTheAppliedCallbackCanExport() throws Exception {
        var ticket = submit();
        String director = body(ticket, true);
        String late = body(ticket, true);
        String officer = body(ticket, false);
        assertThatThrownBy(() -> direct(ticket, null)).isInstanceOf(SupervisionException.class);
        assertThatThrownBy(() -> bridge.callback(f.project(), "invalid", director)).isInstanceOf(SupervisionException.class);
        assertThatThrownBy(() -> external(director, ticket, null)).isInstanceOf(SupervisionException.class);
        assertThat(callback(director)).isEqualTo("APPLIED");
        assertThatThrownBy(() -> external(director, ticket, null)).isInstanceOf(SupervisionException.class);
        assertThat(callback(officer)).isEqualTo("APPLIED");
        assertThat(callback(late)).isEqualTo("ALREADY_DECIDED");
        assertThatThrownBy(() -> external(late, ticket, null)).isInstanceOf(SupervisionException.class);
        assertThatThrownBy(() -> external(director + " ", ticket, null)).isInstanceOf(SupervisionException.class);
        assertThatThrownBy(() -> external(body(ticket, true), ticket, null)).isInstanceOf(SupervisionException.class);
        var wrong = new Ticket(ticket.deliverySnapshotId(), "a".repeat(64));
        assertThatThrownBy(() -> direct(wrong, null)).isInstanceOf(Stale.class);
        assertThatThrownBy(() -> external(director, wrong, null)).isInstanceOf(Stale.class);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThatThrownBy(() -> direct(ticket, null)).isInstanceOf(IllegalTransactionStateException.class);
            assertThatThrownBy(() -> external(officer, ticket, null)).isInstanceOf(IllegalTransactionStateException.class);
        });

        long audits = logs.selectCount(null);
        var plain = direct(ticket, null);
        assertThat(plain.envelope()).isNull();
        assertThat(external(director, ticket, null)).isEqualTo(plain);
        assertThat(external(officer, ticket, null)).isEqualTo(plain);
        var row = frozen.selectById(ticket.deliverySnapshotId());
        assertThat(plain.evidence()).isEqualTo(Map.of("sourceProject", "ai-fusion-video",
                "legacyDigestScheme", "afv.delivery_snapshot.v0", "legacyDigest", row.getSnapshotDigest(),
                "objectId", "project:" + f.project() + ":episode:" + f.episode() + ":snapshot:" + row.getId(),
                "objectVersion", row.getSnapshotVersion().toString()));
        assertThat(plain.canonicalJson()).isEqualTo(mapper.writeValueAsString(new TreeMap<>(plain.evidence())));
        assertThat(plain.subjectDigest()).isEqualTo("sha256:" + HEX.formatHex(
                MessageDigest.getInstance("SHA-256").digest(plain.canonicalJson().getBytes(UTF_8))));
        assertSchema("delivery-evidence", plain.evidence(), true);

        var trust = trust();
        var key = HEX.parseHex(actor(trust, MACHINE).get("testSecret").toString());
        long now = Instant.now().getEpochSecond();
        var signing = new MachineSigning(MACHINE, key, UUID.randomUUID().toString(), now, now + 86400);
        var signed = external(director, ticket, signing);
        assertThat(signed).isEqualTo(direct(ticket, signing));
        assertThat(signed.evidence()).isEqualTo(plain.evidence());
        assertThat(signed.subjectDigest()).isEqualTo(plain.subjectDigest());
        var machine = signed.envelope();
        assertThat(machine).containsEntry("purpose", "delivery_evidence_export").containsEntry("audience", "mp-tietu")
                .containsEntry("decision", "EXPORT_ONLY").containsEntry("alg", "HMAC-SHA256")
                .containsEntry("policyRef", Map.of("version", "1.0", "minimum", "MACHINE_ONLY"))
                .containsEntry("subjectDigest", plain.subjectDigest()).containsEntry("kid", MACHINE);
        assertSchema("signoff-envelope", machine, true);
        assertThat(SignOffV1.authenticate(machine, context(plain.subjectDigest(), false), trust, now)).isNotNull();
        assertThat(machine.get("signature")).isEqualTo(mac(machine, key));
        assertTamperingFails(signed, trust, now);
        assertThatIllegalArgumentException().isThrownBy(() -> new MachineSigning(MACHINE, new byte[31], "12345678", now, now + 100));
        var expired = new MachineSigning(MACHINE, key, "expired-key", now - 100, now - 1);
        assertThatIllegalArgumentException().isThrownBy(() -> direct(ticket, expired));
        assertThatIllegalArgumentException().isThrownBy(() -> external(officer, ticket, expired));
        assertThat(logs.selectCount(null)).isEqualTo(audits);
        assertThat(received()).isEqualTo(3);
        crossVerifySample(signed, trust, key, now);
    }

    @Test
    void staleCallbackCommitsInvalidationBeforeThrowingAndNeverClaimsTheNonce() throws Exception {
        var ticket = submit();
        String raw = body(ticket, true);
        var shot = items.getFirst();
        shot.setContent("改稿后不得签署");
        storyboardItemMapper.updateById(shot);
        assertThatThrownBy(() -> callback(raw)).isInstanceOf(Stale.class);
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        assertThat(received()).isZero();
        assertThatThrownBy(() -> direct(ticket, null)).isInstanceOf(Stale.class);
        assertThatThrownBy(() -> external(raw, ticket, null)).isInstanceOf(SupervisionException.class);
        assertThatThrownBy(() -> callback(raw)).isInstanceOf(Stale.class);
        assertThat(received()).isZero();
    }

    @Test
    void ruleUpgradeInvalidatesBeforeEitherExport() throws Exception {
        var ticket = submit();
        String raw = body(ticket, true);
        assertThat(callback(raw)).isEqualTo("APPLIED");
        decide(ticket, Decision.APPROVE);
        assertThat(external(raw, ticket, null)).isEqualTo(direct(ticket, null));
        publish(second);
        var invalidated = frozen.selectById(ticket.deliverySnapshotId());
        assertThat(invalidated.getStatus()).isEqualTo("INVALIDATED");
        assertThat(invalidated.getInvalidationReason()).isEqualTo("COMPLIANCE_RULE_PACK_UPGRADED");
        long audits = logs.selectCount(null);
        assertThatThrownBy(() -> direct(ticket, null)).isInstanceOf(Stale.class);
        assertThatThrownBy(() -> external(raw, ticket, null)).isInstanceOf(Stale.class);
        assertThat(logs.selectCount(null)).isEqualTo(audits);
        assertThat(frozen.selectById(ticket.deliverySnapshotId())).isEqualTo(invalidated);
        assertThat(received()).isOne();
    }

    @Test
    void replacedMediaBlocksBothReadsButOnlyTheCallbackCommitsInvalidation() throws Exception {
        var ticket = submit();
        String raw = body(ticket, true);
        assertThat(callback(raw)).isEqualTo("APPLIED");
        decide(ticket, Decision.APPROVE);
        var shot = items.getFirst();
        shot.setVideoUrl(MediaReference.of(video(3)));
        storyboardItemMapper.updateById(shot);
        long audits = logs.selectCount(null);
        assertThatThrownBy(() -> direct(ticket, null)).isInstanceOf(Stale.class);
        assertThatThrownBy(() -> external(raw, ticket, null)).isInstanceOf(Stale.class);
        assertThat(logs.selectCount(null)).isEqualTo(audits);
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");
        assertThatThrownBy(() -> callback(raw)).isInstanceOf(Stale.class);
        assertThat(frozen.selectById(ticket.deliverySnapshotId()).getStatus()).isEqualTo("INVALIDATED");
        assertThat(received()).isOne();
    }

    @Test
    void aLocalSignoffCannotBeRebrandedAsAnExternalApproval() throws Exception {
        var ticket = submit();
        String raw = body(ticket, true);
        delivery.sign(f.project(), f.episode(), ticket, null, owner.getId());
        decide(ticket, Decision.APPROVE);
        assertThat(direct(ticket, null).evidence().get("legacyDigest")).isEqualTo(ticket.snapshotDigest());
        assertThat(callback(raw)).isEqualTo("ALREADY_DECIDED");
        assertThatThrownBy(() -> external(raw, ticket, null)).isInstanceOf(SupervisionException.class);
        var shot = items.getFirst();
        shot.setContent("替换已签镜头");
        storyboardItemMapper.updateById(shot);
        assertThatThrownBy(() -> direct(ticket, null)).isInstanceOf(Stale.class);
    }

    private void assertSchema(String name, Object value, boolean valid) throws Exception {
        var dir = BUNDLE.resolve("schemas/v1");
        String evidence = Files.readString(dir.resolve("delivery-evidence-v1.schema.json"));
        var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
                builder -> builder.schemas(Map.of("https://yinghuo.example/schemas/v1/delivery-evidence-v1.schema.json", evidence))
                        .schemaLoader(loader -> loader.fetchRemoteResources(false)));
        JsonNode definition = mapper.readTree(Files.readString(dir.resolve(name + "-v1.schema.json")));
        JsonNode payload = mapper.valueToTree(value);
        var errors = registry.getSchema(definition).validate(payload);
        if (valid) {
            assertThat(errors).isEmpty();
        } else {
            assertThat(errors).isNotEmpty();
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> trust() throws Exception {
        return (Map<String, Object>) CanonV1.parse(Files.readAllBytes(BUNDLE.resolve("vectors/v1/signoff/trust.json")));
    }

    private Map<?, ?> actor(Map<String, Object> trust, String kid) {
        return (Map<?, ?>) trust.get(kid);
    }

    private Map<String, Object> context(String digest, boolean human) {
        return Map.of("purpose", human ? "human_signoff" : "delivery_evidence_export",
                "audience", "mp-tietu", "subjectDigest", digest,
                "policyRef", Map.of("version", "1.0", "minimum", human ? "SINGLE_HUMAN" : "MACHINE_ONLY"));
    }

    private String mac(Map<String, Object> envelope, byte[] key) throws Exception {
        var hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(key, "HmacSHA256"));
        return HEX.formatHex(hmac.doFinal(SignOffV1.message(envelope)));
    }

    private void assertTamperingFails(Export signed, Map<String, Object> trust, long now) {
        for (var field : signed.evidence().keySet()) {
            var changed = new HashMap<>(signed.evidence());
            changed.put(field, field.equals("legacyDigest") ? "b".repeat(64) : "changed");
            if (field.equals("sourceProject") || field.equals("legacyDigestScheme")) {
                assertThatIllegalArgumentException().isThrownBy(() -> DeliveryEvidenceV1.from(changed));
            } else {
                var digest = DeliveryEvidenceV1.from(changed).subjectDigest();
                assertThat(SignOffV1.authenticate(signed.envelope(), context(digest, false), trust, now)).isNull();
            }
        }
        var extra = new HashMap<>(signed.evidence());
        extra.put("other", "value");
        assertThatIllegalArgumentException().isThrownBy(() -> DeliveryEvidenceV1.from(extra));
        var tampered = new HashMap<>(signed.envelope());
        String forged = "sha256:" + "0".repeat(64);
        tampered.put("subjectDigest", forged);
        assertThat(SignOffV1.authenticate(tampered, context(forged, false), trust, now)).isNull();
    }

    // 仅用上游公开合成种子生成跨语言互验人签，生产导出从不持有人签私钥。
    private void crossVerifySample(Export signed, Map<String, Object> trust, byte[] key, long now) throws Exception {
        byte[] seed = MessageDigest.getInstance("SHA-256").digest(("yinghuo.test.v1/" + HUMAN).getBytes(UTF_8));
        var privateKey = KeyFactory.getInstance("Ed25519")
                .generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed));
        byte[] der = HEX.parseHex(actor(trust, HUMAN).get("spki").toString());
        var human = new HashMap<>(context(signed.subjectDigest(), true));
        human.putAll(Map.of("version", "1.0", "decision", "APPROVE", "alg", "Ed25519", "kid", HUMAN,
                "issuedAt", now, "expiresAt", now + 86400, "nonce", UUID.randomUUID().toString()));
        human.put("signature", CryptoV1.sign(privateKey, SignOffV1.message(human)));
        assertSchema("signoff-envelope", human, true);
        assertThat(SignOffV1.authenticate(human, context(signed.subjectDigest(), true), trust, now)).isNotNull();

        // 使用正确密钥重签错配用途，排除仅因签名失效而拒绝的假阳性。
        var wrongExport = new HashMap<>(signed.envelope());
        wrongExport.put("alg", "Ed25519");
        wrongExport.put("kid", HUMAN);
        wrongExport.put("signature", CryptoV1.sign(privateKey, SignOffV1.message(wrongExport)));
        assertSchema("signoff-envelope", wrongExport, false);
        assertThat(SignOffV1.authenticate(wrongExport, context(signed.subjectDigest(), false), trust, now)).isNull();
        var wrongHuman = new HashMap<>(human);
        wrongHuman.put("alg", "HMAC-SHA256");
        wrongHuman.put("kid", MACHINE);
        wrongHuman.put("signature", mac(wrongHuman, key));
        assertSchema("signoff-envelope", wrongHuman, false);
        assertThat(SignOffV1.authenticate(wrongHuman, context(signed.subjectDigest(), true), trust, now)).isNull();

        var sample = Map.of("source", "yinghuo-substrate@dce79e50 synthetic test keys only",
                "evidence", signed.evidence(), "canonicalJson", signed.canonicalJson(),
                "subjectDigest", signed.subjectDigest(), "envelope", signed.envelope(),
                "machineKeyId", MACHINE, "humanTestEnvelope", human,
                "humanTestPublicKey", Map.of("keyId", HUMAN, "rawHex", HEX.formatHex(CryptoV1.rawKey(der)),
                        "spkiHex", HEX.formatHex(der), "spkiBase64", Base64.getEncoder().encodeToString(der)));
        System.out.println("SUBSTRATE_V1_SAMPLE=" + CanonV1.encode(sample));
    }
}
