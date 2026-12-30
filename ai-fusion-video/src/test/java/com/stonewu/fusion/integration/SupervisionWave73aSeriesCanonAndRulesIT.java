package com.stonewu.fusion.integration;

import java.util.Optional;
import org.mockito.Mockito;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import cn.hutool.json.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.service.generation.video.strategy.google.GoogleVideoProtocol;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService.EvaluateGoldenDriftRequest;
import com.stonewu.fusion.entity.storyboard.*;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.phase2a.*;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase3a.*;
import com.stonewu.fusion.entity.supervision.phase3b.ScreeningRoomNoteEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceDialogueAudioMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.*;
import com.stonewu.fusion.mapper.supervision.phase3b.ScreeningRoomNoteMapper;
import com.stonewu.fusion.service.ai.google.GoogleAudioProtocol;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasterRenderRequest;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.phase2a.MultimodalVisionProvider.VisionEvaluationInput;
import com.stonewu.fusion.service.supervision.phase2a.OpenAiCompatibleVisionProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

class SupervisionWave73aSeriesCanonAndRulesIT extends SupervisionWave72Support {
    // 仅为合成音画提供独立识别器的固定响应，不替代真实渲染或交付检查。
    @MockitoBean AsrTranscriptVerifier speech;
    @MockitoBean SubtitleOcrVerifier captions;

    @Autowired AssetItemMapper items;
    @Autowired ScreeningRoomNoteMapper notes;
    @Autowired CritiqueRulePromotionService rules;
    @Autowired CritiqueObservations observations;
    @Autowired DecisionInboxMapper decisions;
    @Autowired PaidDispatchService paid;
    @Autowired AutonomyPolicyAndScreeningService autonomy;
    @Autowired VoiceDialogueAudioMapper voices;
    @Autowired EpistemicFactStateMapper facts;
    @Autowired NarrativeForeshadowLedgerMapper threads;

    @Autowired PlatformTransactionManager transactions;
    @Autowired ChargeLedgerService charges;
    @Autowired OpenAiCompatibleVisionProvider provider;

    private volatile Long revokeDuringReview;
    private AiModel image;
    private String director;
    private String sample;
    private Path wav;

    // 隔离 HTTP 协议端从实际 FFmpeg 候选联帧图量测红蓝通道，不读取期望结论或集数。
    @Override
    void measureRules(JsonNode content, JsonNode result) throws IOException {
        if (revokeDuringReview != null) {
            try {
                restPost(director, base(f.project()) + "/" + revokeDuringReview + "/revoke", Map.of("version", 1));
                revokeDuringReview = null;
            } catch (Exception ex) {
                throw new IOException(ex);
            }
        }
        String prompt = content.at("/0/text").asText();
        var rules = mapper.readTree(prompt.substring(prompt.lastIndexOf("秒数。") + 3));
        String data = content.at("/1/image_url/url").asText().split(",", 2)[1];
        var sheet = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(data)));
        long balance = 0;
        for (int y = 0; y < sheet.getHeight(); y += 5) {
            for (int x = 0; x < sheet.getWidth(); x += 5) {
                var pixel = new Color(sheet.getRGB(x, y));
                balance += pixel.getRed() - pixel.getBlue();
            }
        }
        var checks = (ArrayNode) result.path("tabooChecks");
        checks.removeAll();
        for (var rule : rules) {
            var label = rule.path("label").asText();
            if (label.contains("红色占优") && label.contains("朱红") && label.contains("深蓝")) {
                checks.addObject().put("code", rule.path("code").asText()).put("label", label)
                        .put("verdict", balance > 0 ? "PASS" : "FAIL").put("evidenceTimestampSec", 1);
            }
        }
    }

    private Fixture episode(Fixture first, int number) {
        var ep = StoryboardEpisode.builder().storyboardId(first.board()).episodeNumber(number)
                .title("连载" + number).version(0).build();
        storyboardEpisodeMapper.insert(ep);
        var scene = StoryboardScene.builder().storyboardId(first.board()).episodeId(ep.getId()).sceneNumber("S" + number)
                .sceneHeading("夜").version(0).build();
        storyboardSceneMapper.insert(scene);
        return new Fixture(first.project(), ep.getId(), scene.getId(), first.board());
    }

    private long asset(long project, String type) {
        var asset = Asset.builder().projectId(project).ownerType(1).ownerId(owner.getId()).userId(owner.getId())
                .type(type).name(type).build();
        assetMapper.insert(asset);
        return asset.getId();
    }

    private long item(long asset) {
        var item = AssetItem.builder().assetId(asset).itemType("front").name("正面").build();
        items.insert(item);
        return item.getId();
    }

    private Path createClip(String color) throws Exception {
        var file = tempDir.resolve(color + ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "color=c=" + color + ":size=320x180:rate=12:duration=3",
                "-f", "lavfi", "-i", "sine=frequency=550:duration=3",
                "-vf", "drawbox=x=120:y=50:w=60:h=60:color=white:t=fill:enable='lt(mod(t,1),0.5)'", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                "-c:a", "aac", file.toString()), 45);
        return file;
    }

    private String base(long project) {
        return "/api/supervision/projects/" + project + "/critique-rules";
    }

    private long activate(long characterItem, String text) throws Exception {
        var note = ScreeningRoomNoteEntity.builder().projectId(f.project()).episodeId(f.episode())
                .directorComment(text).actionType("ROUTE_REPAIR").build();
        notes.insert(note);
        var body = new HashMap<String, Object>();
        body.put("requestId", UUID.randomUUID().toString());
        body.put("sourceKind", "SCREENING_NOTE");
        body.put("sourceId", note.getId().toString());
        body.put("constraintText", text);
        body.put("positiveExamples", List.of("朱红"));
        body.put("negativeExamples", List.of("深蓝"));
        body.put("characterIds", List.of(String.valueOf(characterItem)));
        body.put("sceneIds", List.of());
        body.put("effectiveFromEpisode", 1);
        body.put("effectiveToEpisode", 12);
        body.put("priorityTier", "CANON_FACT");
        body.put("priorityWeight", 8);
        body.put("conflictGroupKey", "COLOR");
        var response = call("critique_rule_draft", body);
        assertThat(response.path("ok").asBoolean()).as(response.toString()).isTrue();
        var draft = response.path("data");
        long id = draft.at("/rule/id").asLong();
        var confirm = new CritiqueRulePromotionService.Confirmation(0, draft.path("replayDigest").asText());
        machineDenied(id, confirm, true);
        restPost(director, base(f.project()) + "/" + id + "/activate", confirm);
        machineDenied(id, new CritiqueRulePromotionService.Confirmation(1, null), false);
        return id;
    }

    private void machineDenied(long id, CritiqueRulePromotionService.Confirmation confirm, boolean activate) {
        var machine = new ExecutionPrincipal(owner.getId(), null, "mcp");
        assertThatThrownBy(() -> PrincipalScope.runWith(machine, null, () -> rules.change(f.project(), id, confirm, activate)))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(403);
    }

    private void checkChannels(Fixture ep, StoryboardItem shot, long item, Path clip) throws Exception {
        for (boolean frame : List.of(false, true)) {
            var task = ImageTask.builder().projectId(ep.project()).modelId(image.getId()).prompt("开场")
                    .assetItemId(frame ? null : item).guideShotId(frame ? shot.getId() : null).count(1).build();
            var binding = paid.image(task, ResourceCommandContext.user(actor, null), image);
            assertThat(binding.snapshot().path("prompt").asText()).contains("红色占优", "朱红", "深蓝");
        }
        var compilation = compiler.compile(ep.project(), shot.getId(), false);
        String videoPrompt = compilation.apply("远景");
        var task = VideoTask.builder().prompt(videoPrompt).duration(8).resolution("1080P").build();
        var model = AiModel.builder().code("veo-3.1-generate-001").modelType(3).build();
        var videoRequest = GoogleVideoProtocol.request(task, model, new JSONObject(), false);
        assertThat(videoRequest.getByPath("instances[0].prompt", String.class)).contains("红色占优", "朱红", "深蓝");
        compiler.record(compilation, "VIDEO", task);
        var input = compiler.voice(compilation, shot.getDialogue(), "Kore");
        var reference = "data:audio/wav;base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(wav));
        var request = GoogleAudioProtocol.request(AiModel.builder().modelType(4).code("gemini-2.5-flash-tts").build(),
                input, List.of(reference), new JSONObject().set("supportReferenceAudios", true), true);
        assertThat(request.body().toString()).contains("红色占优", "朱红", "深蓝");
        assertThat(input.text()).isEqualTo(shot.getDialogue());
        compiler.record(compilation, "TTS", input);
        var checked = critic.inspectCandidate(ep.project(), shot.getId(), clip, null, null,
                "色彩", 500, 1600, "全画面", actor);
        assertThat(checked.signalMetrics().get("tabooChecks").toString()).contains("红色占优", "朱红", "深蓝");
    }

    private void recognized(String line) {
        Mockito.when(speech.transcribe(Mockito.any(), Mockito.anyLong(), Mockito.anyLong())).thenReturn(Optional.of(line));
        Mockito.when(captions.read(Mockito.any(), Mockito.anyLong(), Mockito.any()))
                .thenReturn(new SubtitleOcrVerifier.Reading(line, .99));
    }

    private void episodeCheck(Fixture ep, long characterItem, long propItem, Path clip, String fault) throws Exception {
        var character = items.selectById(characterItem).getAssetId();
        var binding = casts.selectOne(Wrappers.<VoiceCastBindingEntity>query().eq("project_id", ep.project()));
        assertThat(binding.getCharacterAssetId()).isEqualTo(character);
        var video = mediaHelper.ingestGuide(ep.project(), clip, "clip.mp4", "video/mp4", "series", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        var shot = shot(ep, 1, video);
        shot.setCharacterIds("[" + characterItem + "]");
        shot.setPropIds("PROP_MISMATCH".equals(fault) ? "[]" : "[" + propItem + "]");
        shot.setDialogue("EPISTEMIC_LEAK".equals(fault) ? "密钥藏在桥下" : "天亮了");
        storyboardItemMapper.updateById(shot);
        voices.insert(VoiceDialogueAudioEntity.builder().projectId(ep.project()).episodeId(ep.episode())
                .characterAssetId(character).shotId(shot.getId()).sceneId(ep.scene()).dialogueText(shot.getDialogue())
                .audioMediaId(binding.getSampleMediaId()).measuredDurationSec(BigDecimal.valueOf(3))
                .voiceCode("VOICE_DRIFT".equals(fault) ? "Puck" : binding.getVoiceCode()).build());
        checkChannels(ep, shot, characterItem, clip);
        var request = sign(ep);
        if (fault == null) {
            recognized("天亮了");
            assertThat(RenderAwait.publish(mastering, delivery,
                    mastering.renderMasteredEpisode(ep.project(), request, actor, true)).masteredVideoMediaId()).isNotBlank();
        } else {
            assertThatThrownBy(() -> mastering.renderMasteredEpisode(ep.project(), request, actor, true))
                    .isInstanceOf(SupervisionException.class).extracting("errorCode").isEqualTo("GOLDEN_DRIFT_BLOCKED");
            assertThat(mastering.getLatestMasteredJob(ep.project(), ep.episode())).isNull();
        }
        var audit = workbenchService.listGoldenDriftAudits(ep.project()).stream()
                .filter(a -> a.episodeNo() == storyboardEpisodeMapper.selectById(ep.episode()).getEpisodeNumber())
                .findFirst().orElseThrow();
        assertThat(audit.autopilotHalted()).isEqualTo(fault != null);
        if (fault != null) {
            assertThat(audit.diagnosis().toString()).contains(fault);
            assertThat(autonomy.getPolicy(ep.project()).enabled()).isFalse();
        }
    }

    @Test
    void twelveEpisodesThenTwoPreserveCanonAndBlockEverySeededDrift() throws Exception {
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.1.4.4.34");
        director = jwt(owner);
        channel();
        image = AiModel.builder().name("分镜通道").modelProtocol("openai").apiConfigId(vision.getApiConfigId())
                .code("image-" + f.project()).modelType(2).status(1).maxConcurrency(1).build();
        models.insert(image);
        var red = createClip("red");
        var blue = createClip("blue");
        var portrait = tempDir.resolve("front.png");
        writePng(portrait, 320, 180, Color.RED);
        String front = intake(portrait, "front.png", "image/png", "portrait", f.project(), actor);
        wav = tempDir.resolve("voice.wav");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=550:duration=3", wav.toString()), 30);
        sample = intake(wav, "voice.wav", "audio/wav", "voice", f.project(), actor);
        long hero = asset(f.project(), "character");
        long prop = asset(f.project(), "prop");
        long part = item(hero);
        long propPart = item(prop);
        var variant = BibleCharacterVariantEntity.builder().projectId(f.project()).characterAssetId(hero)
                .variantCode("FIRST").variantName("初代").appearanceTraits("红衣").propAssetIdsJson("[" + prop + "]")
                .referenceMediaIdsJson(mapper.writeValueAsString(List.of(front))).build();
        variantMapper.insert(variant);
        var matrix = VisualAnchorMatrixEntity.builder().projectId(f.project()).targetKind("CHARACTER_VARIANT")
                .targetId(variant.getId()).gatePassed(1).completenessScore(100).frontMediaId(front)
                .side3qMediaId(front).backMediaId(front).expressionGridMediaId(front).propDetailMediaId(front).build();
        anchors.insert(matrix);
        casts.insert(VoiceCastBindingEntity.builder().projectId(f.project()).characterAssetId(hero).voiceCode("Kore")
                .voiceName("主角").speechRate(new BigDecimal("1.20")).defaultEmotion("JOY").sampleMediaId(sample).build());
        facts.insert(EpistemicFactStateEntity.builder().projectId(f.project()).characterAssetId(hero).factCode("KEY")
                .factStatement("密钥位置").leakKeywordsJson("[\"密钥\"]").knowledgeMode("UNKNOWN").build());
        facts.insert(EpistemicFactStateEntity.builder().projectId(f.project()).characterAssetId(hero).factCode("MAP")
                .factStatement("地图位置").leakKeywordsJson("[\"地图\"]").knowledgeMode("KNOWS_TRUTH")
                .knownFromEpisode(12).knownFromBeatOrder(2).build());
        var clue = NarrativeForeshadowLedgerEntity.builder().projectId(f.project()).threadCode("CLUE").title("遗失的钥匙")
                .plantedEpisode(2).expectedPayoffEpisode(14).clueAssetId(prop).status("PLANTED").build();
        threads.insert(clue);
        recipes.insert(ShotRecipeEntity.builder().projectId(f.project()).title("远景").genreStyleTag("纪实")
                .sceneCategory("室外").framingScale("WIDE").cameraMotion("STATIC").promptSlotSkeletonJson("{}")
                .approvedCount(8).winRateScore(new BigDecimal("0.91")).build());
        // 特意分开两个自增序列，避免批注编号与规则编号碰巧相同掩盖跨季串表。
        notes.insert(ScreeningRoomNoteEntity.builder().projectId(f.project()).episodeId(f.episode())
                .directorComment("仅作参考").actionType("ROUTE_REPAIR").build());
        long ruleId = activate(part, "红色占优");
        var finale = f;
        for (int i = 1; i <= 12; i++) {
            finale = i == 1 ? f : episode(f, i);
            episodeCheck(finale, part, propPart, i == 10 ? blue : red,
                    i == 4 ? "EPISTEMIC_LEAK" : i == 8 ? "VOICE_DRIFT" : null);
        }
        var first = observations.stats(f.project(), ruleId, null, part);
        assertThat(first.evaluatedCount()).isEqualTo(12);
        assertThat(first.compliantCount()).isEqualTo(11);
        assertThat(first.violations()).singleElement().satisfies(row -> {
            assertThat(row.getTargetKind()).isEqualTo("CANDIDATE");
            assertThat(row.getViolationDetail()).contains("FAIL", "evidenceTimestampSec");
            assertThat(storyboardEpisodeMapper.selectById(row.getEpisodeId()).getEpisodeNumber()).isEqualTo(10);
        });
        String reader = issue(McpProjectCredentials.READ);
        for (var action : List.of("LIST", "GET", "REPLAY")) {
            assertThat(invoke(reader, "critique_rule_query", Map.of("action", action, "ruleId", String.valueOf(ruleId)))
                    .path("ok").asBoolean()).as(action).isTrue();
        }
        var stats = invoke(reader, "critique_rule_query", Map.of("action", "COMPLIANCE_STATS", "ruleId", String.valueOf(ruleId),
                "characterId", String.valueOf(part)));
        assertThat(stats.at("/data/evaluatedCount").asInt()).as(stats.toString()).isEqualTo(12);
        assertThat(rawRequest(director, "GET", base(f.project()) + "/" + ruleId + "/compliance", null).body())
                .contains("VIOLATED", "complianceRate");
        var second = fixture(owner, 1);
        var key = "ASSET:" + hero;
        workbenchService.applyWorldStateDelta(f.project(), new WorldStateDeltaRequest(12, key, "山门",
                variant.getId(), "HEALTHY", List.of("ASSET:" + prop), "晨", variant.getId(), "HEALTHY",
                List.of(), List.of(), "山门", Map.of(), "夜", true), owner.getId(), true);
        lock(finale, TargetKinds.STORYBOARD_EPISODE, finale.episode(), owner);
        var handover = studio.executeSeasonCanonHandover(second.project(),
                new Handover(f.project(), finale.episode(), second.episode(), Map.of()), actor);
        var manifest = mapper.readTree(handover.getInheritedManifestJson());
        for (var kind : List.of("facts", "threads", "anchors", "voices", "rules", "recipes")) {
            assertThat(manifest.path("inherited").path(kind).size()).as(kind).isPositive();
        }
        var inherited = rules.list(second.project(), "ACTIVE").getFirst();
        assertThat(inherited.getInheritedFromRuleId()).isEqualTo(ruleId);
        assertThat(inherited.getPriorityTier()).isEqualTo("CANON_FACT");
        assertThat(inherited.getPriorityWeight()).isEqualTo(8);
        assertThat(inherited.getEffectiveToEpisode()).isEqualTo(9999);
        assertThat(inherited.getSourceKind()).isEqualTo("SEASON_HANDOVER");
        assertThat(inherited.getSourceId()).isEqualTo(ruleId).isNotEqualTo(rules.get(f.project(), ruleId).rule().getSourceId());
        long nextPart = mapper.readTree(inherited.getCharacterIdsJson()).get(0).asLong();
        var nextHero = items.selectById(nextPart).getAssetId();
        var inheritedFacts = facts.selectList(Wrappers.<EpistemicFactStateEntity>query().eq("project_id", second.project()));
        assertThat(inheritedFacts).hasSize(2).allMatch(row -> nextHero.equals(row.getCharacterAssetId()))
                .anyMatch(row -> "UNKNOWN".equals(row.getKnowledgeMode()) && row.getLeakKeywordsJson().contains("密钥"))
                .anyMatch(row -> "KNOWS_TRUTH".equals(row.getKnowledgeMode()) && row.getKnownFromEpisode() == 1);
        var inheritedClue = threads.selectOne(Wrappers.<NarrativeForeshadowLedgerEntity>query().eq("project_id", second.project()));
        assertThat(inheritedClue.getInheritedFromThreadId()).isEqualTo(clue.getId());
        assertThat(inheritedClue.getExpectedPayoffEpisode()).isEqualTo(2);
        long nextProp = inheritedClue.getClueAssetId();
        assertThat(assetMapper.selectById(nextProp).getProjectId()).isEqualTo(second.project());
        var inheritedMatrix = anchors.selectOne(Wrappers.<VisualAnchorMatrixEntity>query().eq("project_id", second.project()));
        assertThat(List.of(inheritedMatrix.getFrontMediaId(), inheritedMatrix.getSide3qMediaId(), inheritedMatrix.getBackMediaId(),
                inheritedMatrix.getExpressionGridMediaId(), inheritedMatrix.getPropDetailMediaId())).doesNotContain(front);
        assertThat(casts.selectOne(Wrappers.<VoiceCastBindingEntity>query().eq("project_id", second.project()))
                .getSampleMediaId()).isNotNull().isNotEqualTo(sample);
        var nextPropItem = item(nextProp);
        episodeCheck(second, nextPart, nextPropItem, red, null);
        var last = episode(second, 2);
        episodeCheck(last, nextPart, nextPropItem, red, "PROP_MISMATCH");
        var audit = workbenchService.listGoldenDriftAudits(second.project()).stream()
                .filter(a -> a.episodeNo() == 2).findFirst().orElseThrow();
        var measured = mapper.valueToTree(audit.diagnosis()).at("/characterAudits/0");
        assertThat(measured.path("paletteDrift").isNumber()).isTrue();
        assertThat(measured.path("propConsistency").doubleValue()).isZero();
        var sequel = observations.stats(second.project(), inherited.getId(), null, nextPart);
        assertThat(sequel.compliantCount()).isEqualTo(2);
        assertThat(sequel.evaluatedCount()).isEqualTo(2);
        long passed = first.compliantCount() + sequel.compliantCount();
        long evaluated = first.evaluatedCount() + sequel.evaluatedCount();
        assertThat(passed * 10).isGreaterThanOrEqualTo(evaluated * 9);
        // 批注产生在首集，额外排除首集，单独核算后续集次。
        assertThat((passed - 1) * 10).isGreaterThanOrEqualTo((evaluated - 1) * 9);
        assertThat(requestsSeen).hasSize(14);
        assertThat(decisions.selectCount(Wrappers.<DecisionInboxEntity>query().in("project_id", f.project(), second.project())
                .eq("title", "分集连续性高风险").eq("status", "PENDING"))).isEqualTo(3);
        System.out.printf("W73C SERIES sandbox blocked=3/3 EPISTEMIC_LEAK VOICE_SWAP(VOICE_DRIFT) PROP_MISMATCH "
                + "compliant=%d/%d %.6f%% subsequent=%d/%d %.6f%%%n",
                passed, evaluated, 100d * passed / evaluated, passed - 1, evaluated - 1, 100d * (passed - 1) / (evaluated - 1));
        // 恢复道具后只改变候选色盘，验证新建分集仍能用继承锚点独立判定视觉漂移。
        var blueId = mediaHelper.ingestGuide(last.project(), blue, "blue.mp4", "video/mp4", "palette", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        var finalShot = storyboardItemMapper.episodeShots(last.episode()).getFirst();
        finalShot.setVideoUrl(MediaReference.of(blueId));
        finalShot.setPropIds("[" + nextPropItem + "]");
        storyboardItemMapper.updateById(finalShot);
        var visual = workbenchService.evaluateGoldenDrift(last.project(), new EvaluateGoldenDriftRequest(2, 1, null,
                null, null, List.of(), List.of(), 0.1, true, last.episode(), nextHero), actor);
        assertThat(visual.autopilotHalted()).isTrue();
        assertThat(visual.paletteHistogramDrift()).isGreaterThan(0.3);
        assertThat(mapper.valueToTree(visual.diagnosis()).at("/characterAudits/0/risks").size()).isZero();
        verifyVault(hero, prop, matrix);
        System.out.println("连载实测 12+2，三类漂移拦截 3/3，候选逐条遵循 13/14，违例 1");
    }

    private void verifyVault(long hero, long prop, VisualAnchorMatrixEntity matrix) throws Exception {
        var target = fixture(owner, 1);
        long other = asset(target.project(), "character");
        var original = assetMapper.selectById(prop);
        var reference = MediaReference.of(matrix.getPropDetailMediaId());
        original.setName("刻花钥匙");
        original.setDescription("铜制");
        original.setAiPrompt("带有齿痕");
        original.setCoverUrl(reference);
        original.setProperties(mapper.writeValueAsString(Map.of("sourceMediaUrl", reference, "color", "铜色")));
        assetMapper.updateById(original);
        items.insert(AssetItem.builder().assetId(prop).itemType("detail").name("齿痕").imageUrl(reference).build());
        lock(f, TargetKinds.ASSET, hero, owner);
        var entry = studio.promote(f.project(), new Promote(Category.CHARACTER_ANCHOR_MATRIX, matrix.getId(),
                "LOOK", "红衣", List.of()), actor);
        items.delete(Wrappers.<AssetItem>query().eq("asset_id", prop));
        assetMapper.deleteById(prop);
        assertThat(assetMapper.selectById(prop)).isNull();
        var fork = studio.forkVaultItemToProject(target.project(), new Fork(entry.id(), other, null, null), actor);
        var created = mapper.readTree(fork.getInheritedManifestJson()).path("created");
        var variant = variantMapper.selectById(created.path("characterVariantId").asLong());
        long cloned = mapper.readTree(variant.getPropAssetIdsJson()).get(0).asLong();
        var copy = assetMapper.selectById(cloned);
        assertThat(copy.getProjectId()).isEqualTo(target.project());
        assertThat(copy.getName()).isEqualTo("刻花钥匙");
        assertThat(copy.getDescription()).isEqualTo("铜制");
        assertThat(copy.getAiPrompt()).isEqualTo("带有齿痕");
        String clonedRef = MediaReference.of(anchors.selectById(created.path("anchorMatrixId").asLong()).getPropDetailMediaId());
        assertThat(copy.getCoverUrl()).isEqualTo(clonedRef).isNotEqualTo(reference);
        assertThat(mapper.readTree(copy.getProperties()).path("sourceMediaUrl").asText()).isEqualTo(clonedRef);
        assertThat(items.selectOne(Wrappers.<AssetItem>query().eq("asset_id", cloned).eq("item_type", "detail"))
                .getImageUrl()).isEqualTo(clonedRef);
        assertThat(anchors.selectById(created.path("anchorMatrixId").asLong()).getPropDetailMediaId())
                .isNotNull().isNotEqualTo(matrix.getPropDetailMediaId());
        verifyLegacyVault(entry.id(), prop, cloned);
    }

    private void verifyLegacyVault(long itemId, long deleted, long foreign) throws Exception {
        var legacy = vault.selectById(itemId);
        var snapshot = (ObjectNode) mapper.readTree(legacy.getCanonicalPayloadJson());
        var look = (ObjectNode) mapper.readTree(snapshot.path("data").asText());
        look.remove("props");
        long valid = asset(f.project(), "prop");
        ((ObjectNode) look.path("variant")).put("propAssetIdsJson", mapper.writeValueAsString(List.of(deleted, foreign, valid)));
        legacy.setCanonicalPayloadJson(snapshot.put("data", look.toString()).toString());
        legacy.setVaultCode("LEGACY");
        legacy.setId(null);
        vault.insert(legacy);
        var target = fixture(owner, 1);
        var fork = studio.forkVaultItemToProject(target.project(),
                new Fork(legacy.getId(), asset(target.project(), "character"), null, null), actor);
        var variantId = mapper.readTree(fork.getInheritedManifestJson()).at("/created/characterVariantId").asLong();
        var refs = mapper.readTree(variantMapper.selectById(variantId).getPropAssetIdsJson());
        assertThat(refs.size()).isEqualTo(1);
        var prop = assetMapper.selectById(refs.get(0).asLong());
        assertThat(prop.getProjectId()).isEqualTo(target.project());
        assertThat(prop.getName()).isEqualTo(assetMapper.selectById(valid).getName());
    }

    @Test
    void identityUsesOnlyLatestReportForThisCharacterInThisEpisode() throws Exception {
        var clip = video(3);
        long hero = asset(f.project(), "character");
        long part = item(hero);
        var next = episode(f, 2);
        for (int i = 0; i < 13; i++) {
            var shot = shot(i < 2 ? f : next, i + 1, clip);
            shot.setCharacterIds("[" + (i == 1 ? item(asset(f.project(), "character")) : part) + "]");
            storyboardItemMapper.updateById(shot);
            critics.insert(VlmCriticReportEntity.builder().projectId(f.project()).targetKind(TargetKinds.SHOT)
                    .targetId(shot.getId()).mediaResourceId(clip).providerMode("REMOTE_VISION")
                    .characterConsistencyScore(i == 0 ? 90 : 10).verdict("PASS").build());
        }
        var result = workbenchService.evaluateGoldenDrift(f.project(), new EvaluateGoldenDriftRequest(1, 1,
                null, null, null, List.of(), List.of(), null, true, f.episode(), hero), actor);
        assertThat(result.identityFeatureDrift()).isCloseTo(0.1, within(0.0001));
        assertThat(mapper.valueToTree(result.diagnosis()).path("characterAudits").size()).isEqualTo(1);
    }

    @Test
    void onlyScoredDriftCanBeReportedWithoutDisablingAutonomy() {
        var alert = workbenchService.evaluateGoldenDrift(f.project(), new EvaluateGoldenDriftRequest(
                1, 1, null, null, 1.0, List.of(), List.of(), 0.3, false, f.episode(), null), actor);
        assertThat(alert.alertLevel()).isEqualTo("CIRCUIT_TRIP");
        assertThat(alert.autopilotHalted()).isFalse();
        assertThat(autonomy.getPolicy(f.project()).enabled()).isTrue();
        var defaultAction = workbenchService.evaluateGoldenDrift(f.project(), new EvaluateGoldenDriftRequest(
                1, 1, null, null, 1.0, List.of(), List.of(), 0.3, null, f.episode(), null), actor);
        assertThat(defaultAction.autopilotHalted()).isTrue();
        assertThat(autonomy.getPolicy(f.project()).enabled()).isFalse();
    }

    private void line(Fixture ep, StoryboardItem shot, int index, long speaker, String text) {
        scores.insert(VocalActingScoreEntity.builder().projectId(ep.project()).episodeId(ep.episode()).shotId(shot.getId())
                .lineIndex(index).speakerCharacterId(speaker).dialogueText(text).emotionTag("NEUTRAL").build());
    }

    private MasterRenderRequest sign(Fixture ep) {
        var ticket = delivery.freeze(ep.project(), ep.episode(), null, null);
        delivery.sign(ep.project(), ep.episode(), ticket, null, owner.getId());
        return new MasterRenderRequest(ep.episode(), null, 320, 180, 12, false, null, null);
    }

    @Test
    void knownSpeakersDoNotLeakThroughTheSummaryButUnassignedSecretsStillBlockTheMaster() throws Exception {
        var clip = video(3);
        long known = asset(f.project(), "character");
        long unaware = asset(f.project(), "character");
        String cast = mapper.writeValueAsString(List.of(item(known), item(unaware)));
        for (long speaker : List.of(known, unaware)) {
            facts.insert(EpistemicFactStateEntity.builder().projectId(f.project()).characterAssetId(speaker)
                    .factCode("KEY").factStatement("密钥位置").leakKeywordsJson("[\"密钥\"]")
                    .knowledgeMode(speaker == known ? "KNOWS_TRUTH" : "UNKNOWN")
                    .knownFromEpisode(speaker == known ? 1 : 9999).knownFromBeatOrder(0).build());
        }
        var first = shot(f, 1, clip);
        first.setCharacterIds(cast);
        recognized("密钥在桥下。天亮了。");
        first.setDialogue("密钥在桥下。天亮了。");
        storyboardItemMapper.updateById(first);
        line(f, first, 1, known, "密钥在桥下。");
        line(f, first, 2, unaware, "天亮了。");
        assertThat(RenderAwait.publish(mastering, delivery,
                    mastering.renderMasteredEpisode(f.project(), sign(f), actor, true)).masteredVideoMediaId()).isNotBlank();
        var second = episode(f, 2);
        var next = shot(second, 1, clip);
        next.setCharacterIds(cast);
        next.setDialogue("密钥在桥下。");
        storyboardItemMapper.updateById(next);
        line(second, next, 1, known, "密钥在桥下。");
        var check = new EvaluateGoldenDriftRequest(2, 1, null, null, null, List.of(), List.of(),
                null, false, second.episode(), unaware);
        assertThat(workbenchService.evaluateGoldenDrift(f.project(), check, actor).autopilotHalted()).isFalse();
        next.setDialogue("密钥在桥下。快把密钥给我！");
        storyboardItemMapper.updateById(next);
        var confirmed = workbenchService.evaluateGoldenDrift(f.project(), check, actor);
        assertThat(confirmed.autopilotHalted()).isTrue();
        assertThat(confirmed.diagnosis().toString()).contains("EPISTEMIC_LEAK");
        assertThat(autonomy.getPolicy(f.project()).enabled()).isFalse();
        var request = sign(second);
        assertThatThrownBy(() -> mastering.renderMasteredEpisode(f.project(), request, actor, true))
                .isInstanceOf(SupervisionException.class).extracting("errorCode").isEqualTo("GOLDEN_DRIFT_BLOCKED");
        assertThat(mastering.getLatestMasteredJob(f.project(), second.episode())).isNull();
    }

    @Test
    void changedRulesRejectStaleRequestsBeforeAndDuringRemoteReview() throws Exception {
        director = jwt(owner);
        channel();
        String video = video(3);
        var shot = shot(f, 1, video);
        long part = item(asset(f.project(), "character"));
        shot.setCharacterIds("[" + part + "]");
        storyboardItemMapper.updateById(shot);
        var staleInput = new VisionEvaluationInput(f.project(), TargetKinds.SHOT, shot.getId(), true, 3, 320, 180,
                tempDir.resolve("sheet.png"), List.of(), List.of(), null, List.of());
        long rule = activate(part, "红色占优");
        assertThatThrownBy(() -> provider.evaluate(staleInput)).isInstanceOfSatisfying(SupervisionException.class, ex -> {
            assertThat(ex.getCode()).isEqualTo(409);
            assertThat(ex.getErrorCode()).isEqualTo("APPROVAL_EVIDENCE_STALE");
        });
        assertThat(requestsSeen).isEmpty();
        revokeDuringReview = rule;
        assertThatThrownBy(() -> review(shot, video)).isInstanceOfSatisfying(SupervisionException.class, ex -> {
            assertThat(ex.getCode()).isEqualTo(409);
            assertThat(ex.getErrorCode()).isEqualTo("APPROVAL_EVIDENCE_STALE");
        });
        assertThat(requestsSeen).hasSize(1);
        assertThat(revokeDuringReview).isNull();
        assertThat(rules.get(f.project(), rule).rule().getStatus()).isEqualTo("REVOKED");
        assertThat(critics.selectCount(Wrappers.<VlmCriticReportEntity>query().eq("project_id", f.project()))).isZero();
        var stats = observations.stats(f.project(), rule, null, null);
        assertThat(stats.evaluatedCount()).isZero();
        assertThat(stats.unverifiedCount()).isZero();
    }

    private String assetPrompt(long item) {
        var task = ImageTask.builder().projectId(f.project()).modelId(image.getId()).prompt("开场")
                .assetItemId(item).count(1).build();
        return paid.image(task, ResourceCommandContext.user(actor, null), image).snapshot().path("prompt").asText();
    }

    @Test
    void sameRankArbitrationSurvivesRejectedCompilationAndRequiresHumanRevocation() throws Exception {
        director = jwt(owner);
        long part = item(asset(f.project(), "character"));
        long other = item(asset(f.project(), "character"));
        long prop = item(asset(f.project(), "prop"));
        long red = activate(part, "红色占优");
        long blue = activate(part, "蓝色占优");
        long otherRule = activate(other, "绿色占优");
        var shot = emptyShot(f);
        shot.setCharacterIds("[" + part + "," + other + "]");
        shot.setPropIds("[" + prop + "]");
        storyboardItemMapper.updateById(shot);
        channel();
        image = AiModel.builder().name("资产通道").modelProtocol("openai").apiConfigId(vision.getApiConfigId())
                .code("image-" + f.project()).modelType(2).status(1).maxConcurrency(1).build();
        models.insert(image);
        assertThat(assetPrompt(other)).contains("绿色占优").doesNotContain("蓝色占优", "红色占优");
        assertThat(assetPrompt(prop)).isEqualTo("开场");
        assertThat(decisions.selectCount(Wrappers.<DecisionInboxEntity>query().eq("project_id", f.project())
                .eq("title", "规则冲突待裁决"))).isZero();
        // 在激活之后才建镜头，排除先前已落卡导致的假阳性。用真实事务验证失败写入回滚且仲裁卡保留。
        var tx = new TransactionTemplate(transactions);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            charges.lockDispatch();
            storyboardItemMapper.update(null, Wrappers.<StoryboardItem>update().eq("id", shot.getId()).set("content", "待回滚"));
            assetPrompt(part);
        })).isInstanceOfSatisfying(SupervisionException.class, ex -> {
            assertThat(ex.getCode()).isEqualTo(409);
            assertThat(ex.getErrorCode()).isEqualTo("CRITIQUE_RULE_CONFLICT");
        });
        assertThat(storyboardItemMapper.selectById(shot.getId()).getContent()).isEqualTo(shot.getContent());
        assertThat(decisions.selectCount(Wrappers.<DecisionInboxEntity>query().eq("project_id", f.project())
                .eq("title", "规则冲突待裁决"))).isOne();
        assertThatThrownBy(() -> compiler.compile(f.project(), shot.getId(), false))
                .isInstanceOf(SupervisionException.class).extracting("errorCode").isEqualTo("CRITIQUE_RULE_CONFLICT");
        var cards = decisions.selectList(Wrappers.<DecisionInboxEntity>query().eq("project_id", f.project())
                .eq("status", "PENDING").eq("title", "规则冲突待裁决"));
        assertThat(cards).singleElement().satisfies(row -> assertThat(row.getEvidenceJson())
                .contains("impactShotIds", "朱红", "深蓝", "ruleIds", "红色占优", "蓝色占优"));
        for (String action : List.of("ACTIVATE", "REVOKE")) {
            var rejected = call("critique_rule_query", Map.of("action", action, "ruleId", String.valueOf(blue)));
            assertThat(rejected.at("/error/code").asText()).isEqualTo("HUMAN_APPROVAL_REQUIRED");
        }
        var path = base(f.project()) + "/" + blue + "/revoke";
        var member = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(member.getId()).role(3).build());
        assertThat(rawPost(jwt(member), path, Map.of("version", 1)).statusCode()).isEqualTo(403);
        assertThat(rawPost(director, base(fixture(owner, 1).project()) + "/" + blue + "/revoke",
                Map.of("version", 1)).statusCode()).isEqualTo(404);
        assertThat(rawPost(jwt(user()), path, Map.of("version", 1)).statusCode()).isIn(403, 404);
        restPost(director, path, Map.of("version", 1));
        assertThat(rules.effective(f.project(), shot.getId())).extracting("id").containsExactly(red, otherRule);
    }
}
