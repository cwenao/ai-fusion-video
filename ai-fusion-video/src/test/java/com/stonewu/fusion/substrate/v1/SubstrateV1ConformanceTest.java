package com.stonewu.fusion.substrate.v1;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.*;

import static com.stonewu.fusion.substrate.v1.CanonV1.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static org.assertj.core.api.Assertions.*;

class SubstrateV1ConformanceTest {
    private static final Path ROOT = Path.of("src/test/resources/yinghuo-substrate");
    private static final Path BUNDLE = ROOT.resolve("v1/bundle");
    private static final Path VECTORS = BUNDLE.resolve("vectors/v1");
    private static final HexFormat HEX = HexFormat.of();
    private static final String MANIFEST = "45ffa71979603b0647b3ee922a210147a32b49257a574f2c9d8b9a8fe056a542";

    private String hash(Path path) throws Exception {
        return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }

    // 直接检查源码树，避免资源复制时消解软链接或混入上次构建的残留。
    private void checkBundle() throws Exception {
        var pin = ROOT.resolve("SUBSTRATE_PIN.json");
        assertThat(Files.isRegularFile(pin, NOFOLLOW_LINKS)).isTrue();
        assertThat(parse(Files.readAllBytes(pin))).isEqualTo(Map.of(
                "sourceCommit", "dce79e50082f47ea4708188e72340240def49d8d",
                "manifestSha256", MANIFEST, "schemaVersion", "1.0", "fileCount", 11L));
        var manifest = VECTORS.resolve("MANIFEST.sha256");
        var hashes = new TreeMap<String, String>();
        try (var paths = Files.walk(BUNDLE)) {
            for (Path file : paths.toList()) {
                assertThat(Files.isSymbolicLink(file)).as("%s", file).isFalse();
                if (Files.isDirectory(file, NOFOLLOW_LINKS)) {
                    continue;
                }
                assertThat(Files.isRegularFile(file, NOFOLLOW_LINKS)).as("%s", file).isTrue();
                if (!file.equals(manifest)) {
                    hashes.put(BUNDLE.relativize(file).toString().replace('\\', '/'), hash(file));
                }
            }
        }
        assertThat(hashes).hasSize(10);
        assertThat(hash(manifest)).isEqualTo(MANIFEST);
        var rendered = new StringBuilder();
        hashes.forEach((path, digest) -> rendered.append(digest).append("  ").append(path).append('\n'));
        assertThat(Files.readAllBytes(manifest)).isEqualTo(rendered.toString().getBytes(UTF_8));
    }

    @Test
    void allPinnedVectorsIncludingEveryTransition() throws Exception {
        checkBundle();
        var ids = new HashSet<String>();
        var actors = VECTORS.resolve("signoff/trust.json");
        var trust = map(parse(Files.readAllBytes(actors)));
        try (var files = Files.walk(VECTORS)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".json") && !p.equals(actors)).toList()) {
                for (Object item : (List<?>) parse(Files.readAllBytes(file))) {
                    var vector = map(item);
                    var id = (String) vector.get("id");
                    assertThat(ids.add(id)).as("唯一编号 %s", id).isTrue();
                    String kind = (String) vector.get("kind");
                    Object input = vector.get("input");
                    switch (kind) {
                        case "permit", "signoff" -> trajectory(id, kind, map(input), trust);
                        case "verify" -> {
                            var data = map(input);
                            var ctx = map(data.get("context"));
                            boolean bound = !data.containsKey("object") || ("sha256:" + sha256(canonical(data.get("object"))))
                                    .equals(ctx.get("subjectDigest"));
                            boolean valid = bound && SignOffV1.authenticate(map(data.get("envelope")), ctx, trust,
                                    integer(data.get("now"))) != null;
                            assertThat(valid).as(id).isEqualTo(vector.get("expect"));
                        }
                        case "evidence" -> assertThat(DeliveryEvidenceV1.validReference(input))
                                .as(id).isEqualTo(vector.get("expect"));
                        case "canonical", "bytes", "raw", "spki" -> assertThat(convert(kind, (String) input))
                                .as(id).isEqualTo(vector.get("expect"));
                        default -> fail("未知向量类型 " + kind);
                    }
                }
            }
        }
        assertThat(ids).hasSize(113);
        System.out.println("yinghuo-substrate v1 " + ids.size() + "/113 PASS, 0 skipped");
    }

    private Object convert(String kind, String input) {
        try {
            byte[] raw = kind.equals("canonical") ? input.getBytes(UTF_8) : HEX.parseHex(input);
            return switch (kind) {
                case "raw" -> HEX.formatHex(CryptoV1.spki(raw));
                case "spki" -> HEX.formatHex(CryptoV1.rawKey(raw));
                default -> {
                    var value = parse(raw);
                    yield Map.of("canonical", encode(value), "sha256Hex", sha256(canonical(value)));
                }
            };
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private void trajectory(String id, String kind, Map<String, Object> input, Map<String, Object> trust) {
        var steps = (List<?>) input.get("steps");
        assertThat(steps).isNotEmpty();
        if (kind.equals("permit")) {
            var slot = new PermitFreezeV1(PermitFreezeV1.Mode.valueOf((String) input.get("mode")), (String) input.get("key"));
            for (Object item : steps) {
                var step = map(item);
                assertThat(slot.snapshot(slot.apply(step, trust))).as(id).isEqualTo(step.get("expect"));
            }
        } else {
            var ledger = new SignOffV1(map(input.get("context")), trust);
            for (Object item : steps) {
                var step = map(item);
                var outcome = ledger.apply(map(step.get("envelope")), integer(step.get("now")), (Boolean) step.get("stale"));
                assertThat(Map.of("outcome", outcome.name(), "state", ledger.state().name(),
                        "callbacks", (long) ledger.callbackCount(), "invalidations", (long) ledger.invalidations().size()))
                        .as(id).isEqualTo(step.get("expect"));
            }
        }
    }

    @Test
    void malformedKeysMessagesAndSignaturesNeverVerify() throws Exception {
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var der = pair.getPublic().getEncoded();
        byte[] data = "汉字".getBytes(UTF_8);
        String sig = CryptoV1.sign(pair.getPrivate(), data);
        assertThat(CryptoV1.verify(der, data, sig)).isTrue();
        assertThat(CryptoV1.verify(null, data, sig)).isFalse();
        assertThat(CryptoV1.verify(der, null, sig)).isFalse();
        assertThat(CryptoV1.verify(der, data, null)).isFalse();
        assertThat(CryptoV1.verify(der, new byte[0], sig)).isFalse();
        for (var invalid : List.of("", sig.substring(2), sig + "00", sig.toUpperCase(Locale.ROOT),
                "g".repeat(128), "0".repeat(128), sig + "\n")) {
            assertThat(CryptoV1.verify(der, data, invalid)).isFalse();
        }
        for (var invalid : List.of(new byte[44], Arrays.copyOf(der, 43), Arrays.copyOf(der, 45), new byte[32])) {
            assertThat(CryptoV1.verify(invalid, data, sig)).isFalse();
        }
        assertThatIllegalArgumentException().isThrownBy(() -> CryptoV1.sign(null, data));
        assertThatIllegalArgumentException().isThrownBy(() -> CryptoV1.sign(pair.getPrivate(), null));
        var wrongKey = KeyPairGenerator.getInstance("EC").generateKeyPair().getPrivate();
        assertThatIllegalArgumentException().isThrownBy(() -> CryptoV1.sign(wrongKey, data));
        assertThatIllegalArgumentException().isThrownBy(() -> CryptoV1.rawKey(null));
        assertThatIllegalArgumentException().isThrownBy(() -> CryptoV1.spki(null));
        byte[] key = new byte[32];
        String mac = HEX.formatHex(CryptoV1.machineMac(key, data));
        assertThatIllegalArgumentException().isThrownBy(() -> CryptoV1.machineMac(null, data));
        assertThatIllegalArgumentException().isThrownBy(() -> CryptoV1.machineMac(key, null));
        assertThat(CryptoV1.verifyMac(null, data, mac)).isFalse();
        assertThat(CryptoV1.verifyMac(key, null, mac)).isFalse();
        assertThat(CryptoV1.verifyMac(key, data, null)).isFalse();
        assertThat(CryptoV1.verifyMac(new byte[31], data, mac)).isFalse();
        assertThat(CryptoV1.verifyMac(key, data, mac + "\n")).isFalse();
    }

    @Test
    void compilesInIsolationWithJavaBaseOnly(@TempDir Path output) throws IOException {
        Path source = Path.of("src/main/java/com/stonewu/fusion/substrate/v1");
        var args = new ArrayList<>(List.of("--release", "21", "--limit-modules", "java.base",
                "-proc:none", "-classpath", output.toString(), "-d", output.toString()));
        try (var paths = Files.walk(source)) {
            var sources = paths.filter(p -> p.toString().endsWith(".java")).toList();
            assertThat(sources).isNotEmpty();
            for (var path : sources) {
                assertThat(Files.readString(path)).as("%s", path)
                        .doesNotContainPattern("\\bimport\\s+(?:static\\s+)?+(?!java\\.)[a-zA-Z]");
                args.add(path.toString());
            }
        }
        assertThat(ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new))).isZero();
    }
}
