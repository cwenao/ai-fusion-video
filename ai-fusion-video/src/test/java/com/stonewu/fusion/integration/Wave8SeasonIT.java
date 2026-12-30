package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.service.supervision.kernel.EpisodeBudgets;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.season.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.awt.Color;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class Wave8SeasonIT extends SupervisionWave72Support {
    @Autowired ScriptMapper scripts;
    @Autowired SeasonEpisodeDagNodeMapper nodes;
    @Autowired ProductionRunMapper runs;
    @Autowired EpisodeBudgets wallets;
    @Autowired ApprovalDependencyDigestService dependencies;
    @Autowired SeasonQueue queue;
    @Autowired SeasonIntent intent;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean SeasonProvider provider;
    @MockitoSpyBean SeasonMedia media;

    private final AtomicInteger calls = new AtomicInteger();
    private final Set<SeasonProvider.Action> actions = ConcurrentHashMap.newKeySet();
    private final Map<String, Object> input = new LinkedHashMap<>();
    private final Map<String, String> jobs = new ConcurrentHashMap<>();
    private String clip;
    private long scriptId;

    @BeforeEach
    void prepareSeason() throws Exception {
        var script = Script.builder().projectId(f.project()).title("山门").content("众人入山")
                .ownerType(1).ownerId(owner.getId()).scope(2).version(0).build();
        scripts.insert(script);
        scriptId = script.getId();
        var board = storyboardMapper.selectById(f.board());
        board.setScriptId(scriptId);
        storyboardMapper.updateById(board);
        input.putAll(Map.of("scriptRef", Long.toString(scriptId), "policyRef", "BALANCED_SHOWRUNNER",
                "cap", 19000, "deadline", Instant.now().plusSeconds(900).toString(),
                "mode", "check", "idempotencyKey", UUID.randomUUID().toString()));
        when(provider.visionVersion()).thenReturn("isolated");
        when(provider.models()).thenReturn(Map.of("IMAGE", 1L, "VIDEO", 2L, "CHAT", 3L, "TTS", 4L));
    }

    private void material(int count, int size) throws Exception {
        admin();
        clip = video(1);
        var picture = Files.createTempFile(tempDir, "tone-", ".png");
        writePng(picture, 320, 180, Color.BLUE);
        String frame = intake(picture, "tone.png", "image/png", "tone", f.project(), actor);
        var audio = Files.createTempFile(tempDir, "read-", ".wav");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=390:duration=1", audio.toString()), 30);
        String voice = intake(audio, "read.wav", "audio/wav", "read", f.project(), actor);
        // 只替代外部生成与动作适配器。使用相同输入的真实预演复用一次编码，逐块仍须读回并解码。
        var preview = media.preview(f.project(), actor, frame, frame, voice, 1);
        doReturn(preview).when(media).preview(eq(f.project()), eq(actor), eq(frame), eq(frame), nullable(String.class), anyDouble());
        AtomicInteger statusReads = new AtomicInteger();
        when(provider.perform(eq(f.project()), any(), any(), any())).thenAnswer(invocation -> {
            SeasonProvider.Action action = invocation.getArgument(2);
            ObjectNode args = invocation.getArgument(3);
            actions.add(action);
            return switch (action) {
                case STORYBOARD_FRAME_GENERATE, DIALOGUE_TTS_SUBMIT, STORYBOARD_VIDEO_GENERATE -> {
                    String job = args.get("requestId").asText();
                    jobs.put(job, switch (action) {
                        case STORYBOARD_FRAME_GENERATE -> frame;
                        case DIALOGUE_TTS_SUBMIT -> voice;
                        default -> clip;
                    });
                    yield mapper.createObjectNode().put("jobId", job).put("runId", job);
                }
                case GENERATION_GET -> statusReads.incrementAndGet() == 1
                        ? mapper.createObjectNode().put("terminal", false).put("status", "QUEUED")
                        : mapper.valueToTree(Map.of("status", "SUCCEEDED", "terminal", true,
                        "mediaResourceIds", List.of(jobs.get(args.elements().next().asText()))));
                case VIEW_AWARE_REF_PACK_COMPILE -> mapper.valueToTree(Map.of("refPack", Map.of("readinessPassed", true)));
                case VOCAL_PROSODY_EMOTION_GATE -> mapper.valueToTree(Map.of("report", Map.of("gatePassed", true)));
                case SHOT_TIER_CLASSIFY_AND_ROUTE -> {
                    boolean local = !args.get("hasDialogue").asBoolean();
                    yield mapper.valueToTree(Map.of("plan", Map.of("planVersion", 1, "shotTier", local ? "B_TRANSITION" : "A_CORE",
                            "selectedGenerationMode", local ? "STATIC_25D_MOTION" : "FIRST_FRAME_I2V")));
                }
                case SHOT_B_TIER_25D_RENDER -> mapper.createObjectNode().put("renderedMediaId", clip);
                case VIDEO_PROMPT_COMPILE -> mapper.valueToTree(Map.of("spec", Map.of("gatePassed", true)));
                case PERFORMANCE_LIPSYNC_VERIFY -> mapper.valueToTree(Map.of("dialogueTrack", Map.of("gatePassed", true)));
                case MEDIA_PRECHECK_RUN -> mapper.createObjectNode().put("passed", true);
                case VLM_CRITIC_EVALUATE -> mapper.createObjectNode().put("verdict", "PASS");
                default -> mapper.createObjectNode().put("action", action.name());
            };
        });
        for (int n = 1; n <= count; n++) {
            Fixture current = f;
            if (n > 1) {
                var ep = StoryboardEpisode.builder().storyboardId(f.board()).episodeNumber(n).title("分集" + n).version(0).build();
                storyboardEpisodeMapper.insert(ep);
                var scene = StoryboardScene.builder().storyboardId(f.board()).episodeId(ep.getId())
                        .sceneNumber("S" + n).sceneHeading("山门").version(0).build();
                storyboardSceneMapper.insert(scene);
                current = new Fixture(f.project(), ep.getId(), scene.getId(), f.board());
            }
            for (int i = 1; i <= size; i++) {
                var item = shot(current, i, clip);
                if (i == 1) {
                    item.setDialogue("出发");
                    scores.insert(VocalActingScoreEntity.builder().projectId(f.project()).episodeId(current.episode())
                            .shotId(item.getId()).prosodyGatePassed(1).sourceAudioMediaId(voice).dialogueText("出发")
                            .emotionTag("SAD").build());
                }
                item.setFirstFramePrompt("山门远景");
                item.setLastFramePrompt("山门开启");
                storyboardItemMapper.updateById(item);
            }
        }
    }

    private JsonNode rpc(String name, Map<String, ?> args) throws Exception {
        calls.incrementAndGet();
        var response = call(name, args);
        assertThat(response.path("ok").asBoolean()).as("%s", response.path("error")).isTrue();
        return response.required("data");
    }

    private JsonNode launch() throws Exception {
        var check = rpc("season_submit", input);
        assertThat(check.required("blockers")).isEmpty();
        input.put("planHash", check.required("planHash").asText());
        input.put("mode", "run");
        return rpc("season_submit", input);
    }

    @Test
    void intent() throws Exception {
        material(1, 5);
        var check = rpc("season_submit", input);
        assertThat(wallets.allocated(f.project())).isZero();
        assertThat(rpc("season_submit", input)).isEqualTo(check);
        input.put("mode", "run");
        assertThat(call("season_submit", input).path("ok").asBoolean()).isFalse();
        input.put("planHash", check.required("planHash").asText());
        input.put("cap", 18000);
        assertThat(call("season_submit", input).at("/error/code").asText()).isEqualTo("PLAN_STALE");
        input.put("cap", 19000);
        var run = rpc("season_submit", input);
        assertThat(rpc("season_submit", input)).isEqualTo(run);
        input.put("cap", 18000);
        assertThat(call("season_submit", input).at("/error/code").asText()).isEqualTo("IDEMPOTENCY_CONFLICT");
        var query = new HashMap<String, Object>(Map.of("runId", run.get("runId").asText(), "cursor", 0, "limit", 1));
        var first = rpc("season_changes", query);
        assertThat(first.get("deltas").size()).isOne();
        query.put("cursor", first.get("nextCursor").asLong());
        query.put("wait", 16);
        assertThat(call("season_changes", query).path("ok").asBoolean()).isFalse();
        query.put("wait", 5);
        assertThat(rpc("season_changes", query).get("nextCursor").asLong()).isGreaterThan(first.get("nextCursor").asLong());
        var gate = waiting(run.get("runId").asText(), 1);
        assertThat(decide("REJECT_WITH_INSTRUCTIONS", gate).at("/0/status").asText()).isEqualTo("REJECTED");
    }

    @Test
    void leases() throws Exception {
        material(1, 5);
        var check = rpc("season_submit", input);
        var grant = mcpCredentials.authenticate("Bearer " + token);
        var principal = new ExecutionPrincipal(owner.getId(), null, grant.credentialId());
        var request = new SeasonIntent.Request(scriptId, "BALANCED_SHOWRUNNER", 19000,
                input.get("deadline").toString(), input.get("idempotencyKey").toString());
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            intent.start(f.project(), principal, request, check.get("planHash").asText());
            var first = queue.claim();
            assertThat(first.batch().getProjectId()).isEqualTo(f.project());
            assertThat(queue.renew(first)).isTrue();
            var id = first.node().getId();
            assertThat(nodes.selectById(id).getHeartbeatAt()).isAfterOrEqualTo(first.node().getHeartbeatAt());
            nodes.update(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaUpdate().eq(SeasonEpisodeDagNodeEntity::getId, id)
                    .set(SeasonEpisodeDagNodeEntity::getFailureCount, null)
                    .set(SeasonEpisodeDagNodeEntity::getLeaseExpiresAt, LocalDateTime.now().minusMinutes(5)));
            assertThat(queue.renew(first)).isFalse();
            var second = queue.claim();
            assertThat(second.node().getFencingToken()).isGreaterThan(first.node().getFencingToken());
            var failure = new SeasonChunks.Result(mapper.createObjectNode().put("offset", 0), false, "TIMEOUT", true, "1");
            assertThat(queue.commit(first, failure)).isFalse();
            assertThat(nodes.selectById(id).getProgressJson()).isNull();
            assertThat(queue.commit(second, failure)).isTrue();
            nodes.update(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaUpdate().eq(SeasonEpisodeDagNodeEntity::getId, id)
                    .set(SeasonEpisodeDagNodeEntity::getRetryAfter, LocalDateTime.now().minusMinutes(5)));
            var third = queue.claim();
            assertThat(third.node().getFencingToken()).isGreaterThan(second.node().getFencingToken());
            var run = runs.selectById(third.batch().getProductionRunId());
            run.setRunEpoch(run.getRunEpoch() + 1);
            runs.updateById(run);
            assertThat(queue.commit(third, failure)).isFalse();
            assertThat(nodes.selectById(id).getStatus()).isEqualTo("RUNNING");
        });
    }

    private ObjectNode proof(JsonNode delta) {
        return mapper.createObjectNode().put("id", delta.required("decisionId").asText())
                .put("targetVersion", delta.required("targetVersion").intValue())
                .put("expectedVersion", delta.required("decisionVersion").intValue())
                .put("dependencyDigest", delta.required("dependencyDigest").asText());
    }

    private JsonNode decide(String action, List<ObjectNode> scopes) throws Exception {
        return restPost(jwt(owner), "/api/supervision/projects/" + f.project() + "/decisions/batch",
                Map.of("action", action, "scopeIds", scopes)).required("data");
    }

    @Test
    void decisions() throws Exception {
        material(2, 5);
        var id = launch().get("runId").asText();
        var root = waiting(id, 1).getFirst();
        for (String action : List.of("APPROVE_AND_LOCK", "REJECT_WITH_INSTRUCTIONS", "PAUSE", "RESUME")) {
            var forged = call("decision_submit", Map.of("scopeIds", List.of(root), "action", action,
                    "requestId", UUID.randomUUID().toString()));
            assertThat(forged.toString()).contains("HUMAN_APPROVAL_REQUIRED");
        }
        assertThat(decide("PAUSE", List.of(root)).at("/0/status").asText()).isEqualTo("PENDING");
        assertThat(decide("RESUME", List.of(root.put("expectedVersion", 1))).at("/0/status").asText()).isEqualTo("PENDING");
        assertThat(decide("APPROVE_AND_LOCK", List.of(root.put("expectedVersion", 2))).at("/0/status").asText())
                .isEqualTo("APPROVED_LOCKED");
        var items = waiting(id, 2);
        var outdated = items.getLast().deepCopy().put("dependencyDigest", "0".repeat(64));
        var result = decide("APPROVE_AND_LOCK", List.of(items.getFirst(), outdated));
        assertThat(result.at("/0/status").asText()).isEqualTo("APPROVED_LOCKED");
        assertThat(result.at("/1/status").asText()).isEqualTo("APPROVAL_EVIDENCE_STALE");
        assertThat(result.at("/1/differences/currentDigest")).isEqualTo(items.getLast().get("dependencyDigest"));
        assertThat(decide("REJECT_WITH_INSTRUCTIONS", List.of(items.getLast())).at("/0/status").asText()).isEqualTo("REJECTED");
        var first = emptyShot(f).getId();
        var next = emptyShot(f).getId();
        var current = dependencies.target(f.project(), "shot", first);
        var scopes = List.of(Map.of("id", Long.toString(Long.MAX_VALUE), "targetVersion", 0,
                        "dependencyDigest", "0".repeat(64)),
                Map.of("id", first.toString(), "targetVersion", current.targetVersion(),
                        "dependencyDigest", current.dependencyDigest()),
                Map.of("id", next.toString(), "targetVersion", 0, "dependencyDigest", "0".repeat(64)));
        var review = Map.of("scopeIds", scopes, "targetKind", "shot", "category", "EPISODE_CUT",
                "title", "镜头审阅", "requestId", UUID.randomUUID().toString());
        var submitted = rpc("decision_submit", review);
        assertThat(submitted.at("/results/0/status").asText()).isIn("RESOURCE_DELETED", "RESOURCE_NOT_FOUND", "ACCESS_DENIED");
        assertThat(submitted.at("/results/1/status").asText()).isEqualTo("PENDING");
        assertThat(submitted.at("/results/2/status").asText()).isEqualTo("APPROVAL_EVIDENCE_STALE");
        assertThat(rpc("decision_submit", review).get("results")).isEqualTo(submitted.get("results"));
    }

    private List<ObjectNode> waiting(String run, int expected) throws Exception {
        var found = new ArrayList<ObjectNode>();
        long cursor = 0;
        for (int i = 0; i < 30 && found.size() < expected; i++) {
            var page = rpc("season_changes", Map.of("runId", run, "cursor", cursor, "wait", 3, "limit", 100));
            cursor = page.get("nextCursor").asLong();
            for (var delta : page.get("deltas")) {
                if ("WAITING_HUMAN".equals(delta.path("status").asText()) && (delta.get("episode").asInt() == 0) == (expected == 1)) {
                    found.add(proof(delta));
                }
            }
            assertThat(page.path("status").asText()).as("%s", page).isNotEqualTo("FAILED");
        }
        assertThat(found).hasSize(expected);
        return found;
    }

    @Test
    void tenEpisodes() throws Exception {
        material(10, 25);
        var run = launch();
        String id = run.required("runId").asText();
        assertThat(wallets.allocated(f.project())).isEqualTo(19000);
        long cursor = 0;
        int reviews = 0;
        int completed = 0;
        int peak = 0;
        var active = new HashSet<Integer>();
        var chunks = new HashMap<String, Integer>();
        while (calls.get() < 80) {
            var page = rpc("season_changes", Map.of("runId", id, "cursor", cursor, "wait", 10, "limit", 100));
            var pending = new ArrayList<ObjectNode>();
            for (var delta : page.get("deltas")) {
                assertThat(delta.required("cursor").asLong()).isGreaterThan(cursor);
                cursor = delta.get("cursor").asLong();
                if (!delta.has("nodeId")) {
                    continue;
                }
                String node = delta.get("nodeId").asText();
                int episode = delta.get("episode").asInt();
                String state = delta.get("status").asText();
                assertThat(state).as("%s", delta).isNotIn("FAILED", "STALE");
                if ("RUNNING".equals(state)) {
                    active.add(episode);
                    peak = Math.max(peak, active.size());
                } else {
                    active.remove(episode);
                }
                if (delta.has("offset")) {
                    assertThat(delta.get("offset").asInt()).isEqualTo(20);
                    chunks.merge(node, 1, Integer::sum);
                }
                if ("WAITING_HUMAN".equals(state)) {
                    pending.add(proof(delta));
                }
                if ("SUCCEEDED".equals(state)) {
                    completed++;
                }
            }
            if (!pending.isEmpty()) {
                for (var receipt : decide("APPROVE_AND_LOCK", pending)) {
                    assertThat(receipt.path("status").asText()).as("%s", receipt).isEqualTo("APPROVED_LOCKED");
                    reviews++;
                }
            }
            if ("COMPLETED".equals(page.get("status").asText()) && completed == 41) {
                break;
            }
        }
        System.out.printf("WAVE8B2 episodes=10 shots=250 calls=%d reviews=%d completed=%d peak=%d%n",
                calls.get(), reviews, completed, peak);
        assertThat(completed).isEqualTo(41);
        assertThat(reviews).isEqualTo(11);
        assertThat(chunks).hasSize(40);
        assertThat(peak).isBetween(3, 10);
        assertThat(calls.get()).isLessThanOrEqualTo(80);
        assertThat(actions).containsExactlyInAnyOrder(SeasonProvider.Action.values());
    }

    private void invokeStage(String stage, String tool, Map<String, Object> fields) throws Exception {
        var args = new HashMap<>(fields);
        args.put("projectId", Long.toString(f.project()));
        args.put("requestId", UUID.randomUUID().toString());
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp?profile=" + stage))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream").header("MCP-Protocol-Version", "2025-06-18")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1,
                        "method", "tools/call", "params", Map.of("name", "fusion_" + tool, "arguments", args))))).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        var result = mapper.readTree(response.body()).at("/result/structuredContent");
        assertThat(result.path("ok").asBoolean()).as("%s %s", tool, result.path("error")).isTrue();
    }

    @Test
    void facets() throws Exception {
        var prop = Asset.builder().userId(owner.getId()).projectId(f.project()).type("prop").name("剑")
                .ownerType(1).ownerId(owner.getId()).version(0).build();
        assetMapper.insert(prop);
        var id = emptyShot(f).getId().toString();
        invokeStage("ASSET_ANCHOR", "anchor_matrix_upsert", Map.of("targetKind", "PROP", "targetId", prop.getId().toString()));
        invokeStage("SHOT_PLAN", "world_state_delta_apply", Map.of("episodeNo", 1, "entityKey", "ASSET:" + prop.getId(),
                "locationMove", "GATE"));
        invokeStage("VIDEO_PROMPT", "view_aware_ref_pack_compile", Map.of("shotId", id));
        invokeStage("VIDEO_PROMPT", "performance_dialogue_route", Map.of("shotId", id, "deliveryMode", "OFF_SCREEN_VO",
                "dialogueText", "出发"));
        var profiles = AgentWorkbenchAndWorldContinuityService.STAGE_CURATED_TOOLS;
        assertThat(profiles).hasSize(7);
        var expected = Map.of("ASSET_ANCHOR", List.of("anchor_matrix_upsert"), "SHOT_PLAN", List.of("world_state_delta_apply"),
                "VIDEO_PROMPT", List.of("view_aware_ref_pack_compile", "performance_dialogue_route"));
        for (var stage : profiles.keySet()) {
            var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp?stage=" + stage))
                    .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream").header("MCP-Protocol-Version", "2025-06-18")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(
                            Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list", "params", Map.of())))).build();
            var response = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
            var names = new HashSet<String>();
            mapper.readTree(response.body()).at("/result/tools").forEach(tool -> names.add(tool.path("name").asText()));
            assertThat(names).as(stage).containsAll(profiles.get(stage));
            for (var name : expected.getOrDefault(stage, List.of())) {
                assertThat(names).contains("fusion_" + name);
            }
        }
    }
}
