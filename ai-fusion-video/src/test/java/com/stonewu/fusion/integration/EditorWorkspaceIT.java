package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.media.MediaResourceQueries;

import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.mapper.production.ProductionEntryMapper.TaskQuery;

import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;
import com.stonewu.fusion.service.storyboard.retake.RetakeOperation;

import com.stonewu.fusion.service.storyboard.VideoComposeService;

import com.stonewu.fusion.repository.media.MediaResourceRepository;

import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.generation.job.GenerationSubmission;

import com.stonewu.fusion.service.generation.job.GenerationLeaseScope;

import com.stonewu.fusion.entity.generation.GenerationSubmissionEntity;
import com.stonewu.fusion.entity.generation.RemoteGenerationJobEntity;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.entity.generation.VideoItem;
import com.stonewu.fusion.mapper.generation.RemoteGenerationJobMapper;
import com.stonewu.fusion.mapper.generation.VideoTaskMapper;
import com.stonewu.fusion.mapper.generation.VideoItemMapper;
import com.stonewu.fusion.service.generation.job.GenerationExecutionIdentity;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands.Recovery;
import org.awaitility.Awaitility;
import com.stonewu.fusion.service.generation.job.GenerationJobLifecycle;
import com.stonewu.fusion.service.generation.job.GenerationAttemptRepository;
import com.stonewu.fusion.service.generation.job.GenerationPreparedRequest;
import com.stonewu.fusion.service.generation.job.GenerationProviderReceipt;
import com.stonewu.fusion.service.generation.job.RemoteGenerationResult;
import com.stonewu.fusion.service.generation.job.RemoteGenerationWorker;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.editor.EditorReceipt;
import com.stonewu.fusion.mapper.editor.EditorReceiptMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.editor.EditorArtifact;
import com.stonewu.fusion.entity.ai.ComfyUiTestRunEntity;
import com.stonewu.fusion.entity.media.MediaJobEntity;
import com.stonewu.fusion.mapper.media.MediaJobMapper;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.mapper.ai.ComfyUiTestRunMapper;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.project.ProjectMemberMapper;
import com.stonewu.fusion.mapper.editor.EditorArtifactMapper;
import com.stonewu.fusion.mapper.editor.EditorDocumentMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.editor.*;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.RemoteGenerationJob;
import com.stonewu.fusion.service.generation.review.GenerationReviewAdmission;
import com.stonewu.fusion.service.generation.review.GenerationContentReview;
import com.stonewu.fusion.service.generation.review.GenerationReviewModels;
import com.stonewu.fusion.service.generation.GenerationKind;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.ByteArrayInputStream;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.storage.LegacyMediaRoot;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.production.*;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.production.ProductionProtocol.*;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.StoryboardResourceQueryService;
import com.stonewu.fusion.service.resource.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.stream.Stream;
import java.util.concurrent.*;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EditorWorkspaceIT {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.6")
            .withDatabaseName("ai_fusion_video").withUsername("afv").withPassword("afv-test");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4.5-alpine").withExposedPorts(6379);
    @Value("${video.compose.ffmpeg-path}")
    String ffmpeg;
    @Value("${video.compose.ffprobe-path}")
    String ffprobe;

    @TempDir
    static Path files;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.data.redis.host", REDIS::getHost);
        properties.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        properties.add("spring.data.redis.password", () -> "");
        properties.add("fusion.agentscope.v2.state.mode", () -> "in-memory");
        properties.add("app.editor.storage", () -> files.resolve("private").toString());
        properties.add("app.editor.project-bytes", () -> 10485760L);
        properties.add("app.editor.unbound-retention-days", () -> 7);
        properties.add("app.project-mcp.enabled", () -> true);
        properties.add("spring.datasource.hikari.maximum-pool-size", () -> 2);
        properties.add("app.editor.pilot-projects", () -> "1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32");
        properties.add("app.editor.recovery-projects", () -> "1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32");
        properties.add("app.editor.recovery-secret", () -> Base64.getEncoder().encodeToString(new byte[32]));
        properties.add("app.storage.local-base-path", () -> files.resolve("media").toString());
        properties.add("app.production.device-groups[11]", () -> "gpu-a");
        properties.add("app.production.device-groups[12]", () -> "gpu-a");
        properties.add("app.production.device-groups[13]", () -> "gpu-b");
        properties.add("app.production.poll-ms", () -> 3600000);
    }

    @Autowired ResourceCommandService business;
    @Autowired ResourceQueryService resources;
    private Ref scriptScene;
    @Autowired StoryboardResourceQueryService boards;
    @Autowired UserMapper users;
    @Autowired ProjectMemberMapper members;
    @Autowired CanvasJson json;
    @Autowired EditorAccess access;
    @Autowired EditorDocuments documents;
    @Autowired EditorRecovery recovery;
    @Autowired OfflineJobs offlineJobs;
    @Autowired EditorDocumentMapper editorRows;
    @Autowired EditorCommands commands;
    @Autowired ArtifactStore store;
    @Autowired LegacyMediaRoot publicMedia;
    @MockitoSpyBean ArtifactFiles storage;
    @Autowired ArtifactMaintenance maintenance;
    @Autowired ArtifactCapacity capacity;
    @Autowired EditorArtifactMapper artifactRows;
    @Autowired EditorReceiptMapper receiptRows;
    @Autowired TransactionTemplate transaction;
    @Autowired EditorProposals proposals;
    @Autowired WritingRevisions writing;
    @Autowired H3References references;
    @Autowired MediaResourceQueries mediaQueries;
    @MockitoSpyBean H3Workflows h3Workflows;
    @Autowired PrevisRemap remap;

    private CanvasActor director;
    private long project;

    private CanvasActor account() {
        var user = User.builder().username(id()).password("test").build();
        users.insert(user);
        return new CanvasActor(user.getId(), null);
    }

    private Scope scope(CanvasActor actor) {
        return new Scope(project, actor, id(), null, null);
    }

    private Scope key(Scope session) {
        return new Scope(project, session.actor(), id(), session.session(), session.epoch());
    }

    private ObjectNode create(CanvasValueType type, Long parent, Map<String, ?> fields) {
        var command = new ResourceCreateCommand(id(), type, parent, json.object(fields));
        return business.execute(command, ResourceCommandContext.user(director, null)).result();
    }

    private Ref setupScene() {
        director = account();
        project = create(PROJECT, null, Map.of("name", "隔离试片")).get("id").longValue();
        var script = resources.script(project, director);
        var part = create(SCRIPT_EPISODE, project, Map.of("scriptId", script.get("id").longValue(),
                "parentVersion", script.get("version").intValue(), "episodeNumber", 1, "title", "离站"));
        var text = create(SCRIPT_SCENE, project, Map.of("episodeId", part.get("id").longValue(),
                "parentVersion", part.get("version").intValue(), "sceneNumber", "1", "sceneHeading", "站台",
                "sceneDescription", "雨后", "dialogues", List.of(
                        Map.of("type", 1, "character_name", "小云", "content", "等等", "parenthetical", "低声"),
                        Map.of("type", 2, "content", "车门打开"))));
        scriptScene = new Ref("scriptScene", text.get("id").asText(), text.get("version").intValue());
        long board = boards.project(project, director).get("id").longValue();
        long episode = create(STORYBOARD_EPISODE, project, Map.of("storyboardId", board, "parentVersion", 0,
                "episodeNumber", 1, "scriptEpisodeId", part.get("id").longValue())).get("id").longValue();
        long asset = create(ASSET, project, Map.of("type", "scene", "name", "站台")).at("/items/0/id").longValue();
        var shots = List.of("入站", "抬头", "迈步").stream()
                .map(action -> Map.of("content", action, "sceneAssetItemId", asset, "duration", 3)).toList();
        var draft = json.object(Map.of("sceneNumber", "01", "shots", shots));
        business.execute(new StoryboardChildrenCommand(id(), STORYBOARD_EPISODE, episode, 0,
                StoryboardChildrenCommand.Mode.APPEND, List.of(draft), List.of()), ResourceCommandContext.user(director, null));
        var scene = boards.children(STORYBOARD_SCENE, STORYBOARD_EPISODE, episode, director).getFirst();
        return new Ref("storyboardScene", scene.get("id").asText(), scene.get("version").intValue());
    }

    private ObjectNode stage(Scope s, String purpose, Object value) throws Exception {
        return stage(s, purpose, "application/json", json.write(value).getBytes(StandardCharsets.UTF_8));
    }

    private ObjectNode stage(Scope s, String purpose, String mime, byte[] data) throws Exception {
        String sha = ArtifactStore.digest(data);
        var staged = json.object(store.start(key(s), new Stage(purpose, mime, data.length, 2, sha)));
        String objectId = staged.get("objectId").asText();
        byte[] tail = Arrays.copyOfRange(data, 4, data.length);
        store.upload(key(s), objectId, 1, ArtifactStore.digest(tail), tail);
        assertThatThrownBy(() -> store.seal(key(s), objectId, new Seal(sha, 2))).isInstanceOf(BusinessException.class);
        var head = Arrays.copyOf(data, 4);
        store.upload(key(s), objectId, 0, ArtifactStore.digest(head), head);
        return json.object(store.seal(key(s), objectId, new Seal(sha, 2)));
    }

    private Scope bound(CanvasActor user, ObjectNode opened) {
        return new Scope(project, user, id(), opened.get("sessionId").asText(), opened.get("epoch").intValue());
    }

    private Map<String, String> activateAll() throws Exception {
        var releases = availableReleases();
        access.install(scope(director), new Install(0, "STUDIO", releases));
        return releases;
    }

    private Map<String, String> availableReleases() throws Exception {
        var manifest = new ClassPathResource("editor-catalog.json").getContentAsString(StandardCharsets.UTF_8);
        var releases = new HashMap<String, String>();
        for (var editor : json.read(manifest, ObjectNode[].class)) {
            releases.put(editor.get("editorId").asText(), editor.get("bundleSha256").asText());
        }
        return releases;
    }

    // 网络重放和重新分派都不能重置五次退回。只有显式放行并重新批准才恢复下游。
    @Test
    void stagePauseRequiresNewApprovalAndApprovedSourcesAreRecheckedAtWriteTime() throws Exception {
        setupScene();
        var releases = activateAll();
        var owner = String.valueOf(director.userId());
        var team = new Assignment(owner, owner);
        var assign = new ProductionStages.Action("SCRIPT", 0, "ASSIGN", team, null, null, "确认场次");
        workflow.execute(scope(director), assign);
        assertThatThrownBy(() -> access.install(scope(director), new Install(1, "SHADOW_READ", releases)))
                .hasMessageContaining("已有制作");
        assertThatThrownBy(() -> create(ASSET, project, Map.of("type", "scene", "name", "车厢")))
                .hasMessageContaining("上游");
        String digest = json.object(workflow.desk(scope(director), null, null)).at("/items/0/current/digest").textValue();
        var episode = boards.children(STORYBOARD_EPISODE, STORYBOARD,
                boards.project(project, director).get("id").asLong(), director).getFirst();
        String task = "EDIT_" + episode.path("id").asText();
        workflow.execute(scope(director), new ProductionStages.Action(task, 0, "ASSIGN", team, null, null, "接收分集"));
        var editing = new TaskQuery("OWNER", false, "EDIT", 1, "", "UPSTREAM");
        var todo = json.object(workflow.tasks(scope(director), editing, ""));
        assertThat(todo.at("/items/0/subject").textValue()).isEqualTo(task);
        assertThat(todo.at("/items/0/scene").textValue()).isNotBlank();
        assertThat(json.object(workflow.tasks(scope(director), editing, task)).path("items").size()).isZero();
        // 跨项目翻页不能跳过同一项目未读行，项目概览不可借跨项目范围突破管理权限。
        var across = new TaskQuery("OWNER", true, "", null, "", "");
        var rest = json.object(workflow.tasks(scope(director), across, project + ":" + task));
        assertThat(rest.at("/items/0/subject").textValue()).isEqualTo("SCRIPT");
        assertThat(rest.at("/items/0/projectId").textValue()).isEqualTo(Long.toString(project));
        assertThatThrownBy(() -> workflow.tasks(scope(director),
                new TaskQuery("TEAM", true, "", null, "", ""), "")).hasMessageContaining("待办范围");
        int version = 1;
        for (int round = 1; round <= 5; round++) {
            workflow.execute(scope(director), new ProductionStages.Action(
                    "SCRIPT", version++, "SUBMIT", null, digest, null, "核对场次"));
            var request = scope(director);
            var back = new ProductionStages.Action("SCRIPT", version++, "RETURN", null, digest, null, "调整台词");
            var result = workflow.execute(request, back);
            assertThat(workflow.execute(request, back)).isEqualTo(result);
            assertThat(json.object(result).path("state").textValue()).isEqualTo(round == 5 ? "PAUSED" : "RETURNED");
        }
        var again = new ProductionStages.Action("SCRIPT", 11, "ASSIGN", team, null, null, "复核分派");
        assertThat(json.object(workflow.execute(scope(director), again)).path("state").textValue()).isEqualTo("PAUSED");
        assertThatThrownBy(() -> workflow.execute(scope(director), new ProductionStages.Action(
                "SCRIPT", 12, "SUBMIT", null, digest, null, "未经放行"))).hasMessageContaining("工序状态");
        var history = json.object(workflow.history(scope(director), "SCRIPT", 13));
        assertThat(history.at("/items/0/returns").asInt()).isEqualTo(5);
        assertThat(history.at("/hasMore").asBoolean()).isTrue();
        workflow.execute(scope(director), new ProductionStages.Action("SCRIPT", 12, "RELEASE", null, null, null, "确认调整范围"));
        assertThatThrownBy(() -> create(ASSET, project, Map.of("type", "scene", "name", "车厢")))
                .hasMessageContaining("上游");
        workflow.execute(scope(director), new ProductionStages.Action("SCRIPT", 13, "SUBMIT", null, digest, null, "调整完成"));
        workflow.execute(scope(director), new ProductionStages.Action("SCRIPT", 14, "APPROVE", null, digest, null, "通过"));
        create(ASSET, project, Map.of("type", "scene", "name", "车厢"));
        business.patch(new ResourcePatchCommand(id(), SCRIPT_SCENE, scriptScene.number(), scriptScene.version(),
                json.object(Map.of("sceneDescription", "雪后"))), ResourceCommandContext.user(director, null));
        assertThat(json.object(workflow.desk(scope(director), null, null)).at("/items/0/stale").asBoolean()).isTrue();
        assertThatThrownBy(() -> create(ASSET, project, Map.of("type", "scene", "name", "广场")))
                .hasMessageContaining("上游");
    }

    // 比对阶段可读原分镜，旧入口可写。正式启用前工作台不得修改工程，切换时拒绝过期请求。
    @Test
    void shadowReadKeepsLegacyEditingUntilActivation() throws Exception {
        var scene = setupScene();
        var releases = availableReleases();
        var compare = new Install(0, "SHADOW_READ", releases);
        var state = json.object(access.install(scope(director), compare));
        assertThat(state.required("mode").asText()).isEqualTo("SHADOW_READ");
        assertThat(state.required("canEdit").asBoolean()).isFalse();
        assertThat(access.subject(scope(director), scene).required("id").asText()).isEqualTo(scene.id());
        assertThatThrownBy(() -> access.project(scope(director), true)).isInstanceOf(BusinessException.class);
        var shot = boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director).getFirst();
        business.patch(new ResourcePatchCommand(id(), SHOT, shot.required("id").asLong(),
                shot.required("version").asInt(), json.object(Map.of("content", "旧版修改"))),
                ResourceCommandContext.user(director, null));
        assertThat(boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director).getFirst()
                .required("content").asText()).isEqualTo("旧版修改");
        access.install(scope(director), new Install(1, "STUDIO", releases));
        assertThatThrownBy(() -> access.install(scope(director), compare)).hasMessageContaining("启用范围已更新");
        assertThat(access.project(scope(director), true).getEpoch()).isEqualTo(2);
    }

    // 撤下一个工具时不能绕过冻结。独立切换读者不放开写入，恢复必须使用已核对的同一份目录。
    @Test
    void verifyFrozenReadersBeforeResuming() throws Exception {
        setupScene();
        var full = activateAll();
        var reduced = availableReleases();
        reduced.remove("fusion.sound");
        assertThatThrownBy(() -> access.install(scope(director), new Install(1, "FROZEN", reduced)))
                .hasMessageContaining("先暂停");
        access.install(scope(director), new Install(1, "FROZEN", full));
        assertThatThrownBy(() -> access.install(scope(director), new Install(2, "STUDIO", reduced)))
                .hasMessageContaining("只读版本");
        access.install(scope(director), new Install(2, "FROZEN", reduced));
        assertThatThrownBy(() -> access.project(scope(director), true)).isInstanceOf(BusinessException.class);
        access.install(scope(director), new Install(3, "STUDIO", reduced));
        assertThat(access.project(scope(director), true).getEpoch()).isEqualTo(4);
    }

    private ObjectNode draft(Scope session, Snapshot seed) throws Exception {
        var file = store.range(session, seed.payloadId(), "bytes=0-4095");
        return json.read(new String(file.content(), StandardCharsets.UTF_8), ObjectNode.class);
    }

    private Snapshot save(Scope session, Snapshot seed, ObjectNode draft) throws Exception {
        var file = stage(session, "document", draft);
        var request = key(session);
        documents.commit(request, seed.documentId(), new Commit(seed.revision(), request.key(), seed.baseRefs(),
                file.get("objectId").asText(), file.get("sha256").asText()));
        return documents.read(session, seed.documentId(), seed.revision() + 1);
    }

    private ObjectNode approveAndApply(Scope session, Snapshot saved, ObjectNode file, String kind) throws Exception {
        String sha = file.get("sha256").asText();
        var proposal = new Proposal(saved.documentId(), saved.revision(), kind, saved.baseRefs(),
                file.get("objectId").asText(), sha);
        var submitted = json.object(proposals.create(key(session), proposal));
        var id = submitted.get("proposalId").asText();
        var diff = json.object(proposals.inspect(scope(director), id, true));
        proposals.decide(scope(director), id, new Decision(1, sha, "APPROVE", "核对完毕"));
        var request = scope(director);
        var input = new Apply(2, sha, saved.baseRefs());
        var receipt = proposals.apply(request, id, input);
        assertThat(proposals.apply(request, id, input)).isEqualTo(receipt);
        return diff;
    }

    // 模拟上传与封存均已超过保留期。不能只回拨申请时间，长时间上传后刚封存的文件仍应保留。
    private void ageUploads(String... objects) throws Exception {
        var time = now().minusDays(8);
        for (String object : objects) {
            var row = artifactRows.selectById(object);
            artifactRows.updateById(EditorArtifact.builder().id(object).createdAt(time).build());
            receiptRows.update(Wrappers.<EditorReceipt>lambdaUpdate().eq(EditorReceipt::getProjectId, project)
                    .eq(EditorReceipt::getActionName, "seal/" + object).set(EditorReceipt::getCreatedAt, time));
            var folder = files.resolve("private").resolve(String.valueOf(project));
            var sha = row.getDigest();
            Files.setLastModifiedTime(folder.resolve(sha.substring(0, 2)).resolve(sha), FileTime.fromMillis(1));
        }
    }

    // 历史原稿只读；导入必须使用本人私有分支中已封存的文件，分享须明确确认同一份场景。
    @Test
    void trumanBranchAndReadOnlyUpgrade() throws Exception {
        var scene = setupScene();
        activateAll();
        var main = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null, null, null);
        var opened = json.object(documents.open(scope(director), main));
        String doc = opened.at("/snapshot/documentId").asText();
        var historical = editorRows.selectById(doc);
        historical.setEditorVersion("0.1.0");
        editorRows.updateById(historical);
        var edit = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", doc, null, null);
        assertThatThrownBy(() -> documents.open(scope(director), edit)).isInstanceOf(BusinessException.class);
        var read = new Open("fusion.previs", "0.9.0", scene, "scene", "read", "locked", doc, null, null);
        var viewer = bound(director, json.object(documents.open(scope(director), read)));
        var original = documents.read(viewer, doc, 0);
        historical.setEditorVersion("0.2.0");
        editorRows.updateById(historical);
        assertThatThrownBy(() -> documents.open(scope(director), edit)).isInstanceOf(BusinessException.class);
        assertThat(json.object(documents.open(scope(director), read)).at("/snapshot/contentDigest").textValue())
                .isEqualTo(original.contentDigest());
        historical.setEditorVersion("0.3.0");
        editorRows.updateById(historical);
        assertThatThrownBy(() -> documents.open(scope(director), edit)).isInstanceOf(BusinessException.class);
        assertThat(json.object(documents.open(scope(director), read)).at("/snapshot/contentDigest").textValue())
                .isEqualTo(original.contentDigest());
        // 切换版本前重新核对已存工程，未知版本不能被当作可读，拒绝安装保留原代数。
        historical.setEditorVersion("9.0.0");
        editorRows.updateById(historical);
        var install = new Install(1, "STUDIO", availableReleases());
        assertThatThrownBy(() -> access.install(scope(director), install)).hasMessageContaining("历史工程");
        for (String previous : List.of("0.4.0", "0.5.0", "0.6.0", "0.7.0", "0.8.0")) {
            historical.setEditorVersion(previous);
            editorRows.updateById(historical);
            assertThatThrownBy(() -> documents.open(scope(director), edit)).isInstanceOf(BusinessException.class);
            assertThat(json.object(documents.open(scope(director), read)).at("/snapshot/contentDigest").textValue())
                    .isEqualTo(original.contentDigest());
        }
        var branch = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null,
                new Branch(doc, 0, null, null, null, null), null);
        var mine = json.object(documents.open(scope(director), branch));
        var author = bound(director, mine);
        String privateId = mine.at("/snapshot/documentId").asText();
        var seed = documents.read(author, privateId, 0);
        assertThat(seed.contentDigest()).isEqualTo(original.contentDigest());
        var first = draft(author, seed);
        var source = json.read("""
                {"version":1,"objects":[],"gridVisible":false,"film":{"format":"4:3"},
                 "view":{"position":{"x":3,"y":2,"z":1},"target":{"x":0,"y":1,"z":0}},
                 "cameras":[{"id":"c","name":"机位","frame":{"focalLength":35,
                    "position":{"x":1,"y":2,"z":3},"target":{"x":0,"y":1,"z":0}}}]}
                """, ObjectNode.class);
        var camera = (ObjectNode) source.at("/cameras/0");
        var takes = camera.putArray("shots");
        takes.addObject().put("id", "wide").put("start", 0).put("end", 3).set("frame", camera.get("frame"));
        takes.addObject().put("id", "short").put("start", 3).put("end", 4).set("frame", camera.get("frame"));
        var triangle = TrumanModelFixture.glb("", 3);
        var prop = stage(author, "truman", "model/gltf-binary", triangle);
        var model = json.read("""
                {"name":"路标","id":"sign","color":"#f5f5f5","visible":true,
                 "position":{"x":0,"y":0,"z":0},"rotation":{"x":0,"y":0,"z":0},"scale":{"x":1,"y":1,"z":1},
                 "asset":{"id":"a","name":"路标","category":"道具","kind":"model","path":"assets/sign.glb"}}
                """, ObjectNode.class);
        model.withObject("/asset").put("sha256", ArtifactStore.digest(triangle)).put("bytes", triangle.length);
        source.withArray("objects").add(model);
        var file = stage(author, "truman", source);
        var world = first.putObject("truman");
        world.putArray("models");
        world.putArray("edits");
        world.putObject("scene").put("objectId", file.required("objectId").asText())
                .put("sha256", file.required("sha256").asText());
        var other = json.object(documents.open(scope(director), branch));
        var second = bound(director, other);
        var foreign = documents.read(second, other.at("/snapshot/documentId").asText(), 0);
        assertThatThrownBy(() -> save(second, foreign, first)).isInstanceOf(BusinessException.class);
        // 缺少登记的 GLB 时不能留下半个版本，补齐后仍能从原修订保存。
        assertThatThrownBy(() -> save(author, seed, first)).hasMessageContaining("模型缺失");
        world.withArray("models").addObject().put("objectId", prop.required("objectId").asText())
                .put("sha256", prop.required("sha256").asText()).put("path", "assets/sign.glb");
        var saved = save(author, seed, first);
        var sourceBytes = json.write(source).getBytes(StandardCharsets.UTF_8);
        assertThat(documents.sceneFile(author, privateId, saved.revision(), 0)).isEqualTo(sourceBytes);
        assertThatThrownBy(() -> documents.sceneFile(second, privateId, 1, 1)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> documents.sceneFile(author, privateId, 0, 1)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> save(author, saved, draft(author, seed))).isInstanceOf(BusinessException.class);
        var updated = draft(author, saved);
        updated.withObject("/truman").withArray("edits").addObject().put("index", 0).put("axis", "focalLength").put("value", 75);
        updated.withObject("/truman").withArray("edits").addObject().put("index", 0).put("axis", "y").put("value", 1.125);
        // 锁时模式下不能拿短片段替代三秒分镜，两个正式镜号也不能同时占用同一镜头段。
        String shotId = updated.at("/shots/0/shot/id").textValue();
        var links = updated.withObject("/truman").putArray("links");
        var link = links.addObject().put("camera", 0).put("shot", 1).put("shotId", shotId);
        assertThatThrownBy(() -> save(author, saved, updated)).hasMessageContaining("时长");
        link.put("shot", 0).put("shotId", "99999999999");
        assertThatThrownBy(() -> save(author, saved, updated)).isInstanceOf(BusinessException.class);
        link.put("shotId", shotId);
        links.add(link.deepCopy().put("shotId", updated.at("/shots/1/shot/id").textValue()));
        assertThatThrownBy(() -> save(author, saved, updated)).hasMessageContaining("绑定");
        links.remove(1);
        // 运动只属于此修订，不能借新增轨迹更改已锁时的时长。
        var motion = updated.withObject("/truman").putObject("motion");
        motion.put("/cameras/0/shots/0/end", 1);
        assertThatThrownBy(() -> save(author, saved, updated)).isInstanceOf(BusinessException.class);
        motion.removeAll();
        motion.put("/cameras/0/shots/0/frame/focalLength", 56);
        motion.put("/cameras/0/shots/0/shake", 0.25);
        var changed = save(author, saved, updated);
        var still = files.resolve("still.png");
        ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "png", still.toFile());
        var attachment = stage(author, "attachment", "image/png", Files.readAllBytes(still));
        var request = new PrevisFrames.Request(2, changed.contentDigest(), shotId, "SCENE_STILL",
                attachment.get("objectId").asText(), attachment.get("sha256").asText());
        var unbound = new PrevisFrames.Request(2, changed.contentDigest(), updated.at("/shots/1/shot/id").textValue(),
                "SCENE_STILL", request.objectId(), request.sha256());
        assertThatThrownBy(() -> frames.bind(key(author), privateId, unbound)).hasMessageContaining("绑定");
        var receipt = json.object(frames.bind(key(author), privateId, request));
        assertThat(frames.read(author, privateId, receipt.get("id").asText()).bytes()).isEqualTo(Files.readAllBytes(still));
        var withoutConsent = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null,
                new Branch(privateId, 2, changed.contentDigest(), null, null, null), null);
        assertThatThrownBy(() -> documents.open(scope(director), withoutConsent)).hasMessageContaining("确认");
        var share = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null,
                new Branch(privateId, 2, changed.contentDigest(), List.of(receipt.get("id").asText()),
                        file.required("sha256").asText(), null), null);
        var copy = json.object(documents.open(scope(director), share));
        var shared = bound(director, copy);
        var published = documents.read(shared, copy.at("/snapshot/documentId").asText(), 0);
        assertThat(documents.sceneFile(shared, published.documentId(), 0, 0)).isEqualTo(sourceBytes);
        assertThat(documents.sceneFile(shared, published.documentId(), 0, 1)).isEqualTo(triangle);
        // 项目只读成员能看共享附件，不能按原件槽位或整包下载未公开的场景和模型。
        var observer = account();
        members.insert(ProjectMember.builder().projectId(project).userId(observer.userId()).role(4).build());
        var preview = json.object(documents.open(scope(observer), new Open("fusion.previs", "0.9.0", scene, "scene",
                "read", "locked", published.documentId(), null, null)));
        assertThat(preview.path("grants").toString()).doesNotContain("scene.source");
        var readOnly = bound(observer, preview);
        var visible = json.object(frames.history(readOnly, published.documentId(), 0, Long.parseLong(shotId)));
        assertThat(frames.read(readOnly, published.documentId(), visible.at("/items/0/id").asText()).bytes())
                .isEqualTo(Files.readAllBytes(still));
        assertThatThrownBy(() -> documents.sceneFile(readOnly, published.documentId(), 0, 1))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> documents.sceneArchive(readOnly, published.documentId(), 0, true))
                .isInstanceOf(BusinessException.class);
        var archive = documents.sceneArchive(shared, published.documentId(), 0, false);
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            assertThat(zip.getNextEntry().getName()).isEqualTo("scene.json");
            var exported = json.read(new String(zip.readAllBytes(), StandardCharsets.UTF_8), ObjectNode.class);
            assertThat(exported.at("/objects/0/position/y").asDouble()).isEqualTo(1.125);
            assertThat(exported.at("/cameras/0/frame/focalLength").asInt()).isEqualTo(75);
            assertThat(exported.at("/cameras/0/shots/0/frame/focalLength").asInt()).isEqualTo(56);
            assertThat(exported.at("/cameras/0/shots/0/shake").asDouble()).isEqualTo(0.25);
            assertThat(exported.at("/cameras/0/shots/1/frame/focalLength").asInt()).isEqualTo(35);
            assertThat(zip.getNextEntry().getName()).isEqualTo("assets/sign.glb");
            assertThat(zip.readAllBytes()).isEqualTo(triangle);
            assertThat(zip.getNextEntry()).isNull();
        }
        assertThat(published.contentDigest()).isEqualTo(changed.contentDigest());

        // 活跃会话、旧版本、已绑附件以及共享的场景原件须保留。同一 GLB 的多余上传只释放一份额度。
        var duplicate = stage(author, "truman", "model/gltf-binary", triangle).get("objectId").asText();
        String glb = prop.get("objectId").asText();
        String sceneFile = file.get("objectId").asText();
        ageUploads(saved.payloadId(), sceneFile, glb, request.objectId(), duplicate);
        var before = store.usage(author);
        maintenance.sweep(project);
        assertThat(store.usage(author)).isEqualTo(before);
        documents.change(key(author), new SessionOp(author.epoch(), "CLOSE"));
        maintenance.sweep(project);
        assertThat(artifactRows.selectById(duplicate)).isNull();
        assertThat(store.usage(shared).bytes()).isEqualTo(before.bytes() - triangle.length);
        assertThat(documents.sceneFile(shared, published.documentId(), 0, 1)).isEqualTo(triangle);
        var reopened = bound(director, json.object(documents.open(scope(director), new Open("fusion.previs",
                "0.9.0", scene, "scene", "read", "locked", privateId, null, null))));
        assertThat(frames.read(reopened, privateId, receipt.get("id").asText()).bytes()).isEqualTo(Files.readAllBytes(still));
        assertThat(draft(reopened, saved)).isEqualTo(first);
        var packageIndex = json.object(frames.manifest(reopened, privateId, 2));
        assertThat(packageIndex.required("digest").asText()).isEqualTo(changed.contentDigest());
        assertThat(packageIndex.at("/items/0/sha256").asText()).isEqualTo(request.sha256());
        assertThat(json.object(frames.manifest(reopened, privateId, 1)).required("items")).isEmpty();
        assertThatThrownBy(() -> frames.manifest(second, privateId, 2)).isInstanceOf(BusinessException.class);

        // 扫描后、释放前有人打开分支并提交新附件，候选清单即使没变也要在项目锁下重新核对。
        var stagedFrame = stage(shared, "attachment", "image/png", Files.readAllBytes(still));
        var objectId = stagedFrame.get("objectId").asText();
        ageUploads(objectId);
        documents.change(key(shared), new SessionOp(shared.epoch(), "CLOSE"));
        var cutoff = now().minusDays(7);
        var pending = artifactRows.unbound(project, cutoff, now(), null, List.of(objectId));
        assertThat(pending).hasSize(1);
        var publicEdit = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked",
                published.documentId(), null, null);
        var newOwner = bound(director, json.object(documents.open(scope(director), publicEdit)));
        var frame = new PrevisFrames.Request(0, published.contentDigest(), shotId, "KEYFRAME", objectId,
                stagedFrame.get("sha256").asText());
        var stored = json.object(frames.bind(key(newOwner), published.documentId(), frame));
        documents.change(key(newOwner), new SessionOp(newOwner.epoch(), "CLOSE"));
        assertThat(capacity.release(project, cutoff, Set.copyOf(pending))).isZero();
        var finalViewer = bound(director, json.object(documents.open(scope(director), publicEdit)));
        assertThat(frames.read(finalViewer, published.documentId(), stored.get("id").asText()).bytes())
                .isEqualTo(Files.readAllBytes(still));
        assertThat(editorRows.selectById(doc).getHeadRev()).isZero();
    }

    // 两个慢文件写入同时挂起时，只有两个连接的池仍可读取项目。外层事务不能通过文件接口占住连接。
    @Test
    void slowArtifactWritesLeaveConnectionsAvailable() throws Exception {
        var scene = setupScene();
        activateAll();
        var input = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null, null, null);
        assertThatThrownBy(() -> transaction.execute(status -> {
            try {
                return documents.open(scope(director), input);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        })).isInstanceOf(IllegalTransactionStateException.class);
        var waiting = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            waiting.countDown();
            assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(storage).publish(eq(project), any(byte[].class), any());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> documents.open(scope(director), input));
            var second = pool.submit(() -> documents.open(scope(director), input));
            try {
                assertThat(waiting.await(10, TimeUnit.SECONDS)).isTrue();
                var available = pool.submit(() -> access.permissions(scope(director)));
                assertThat(json.object(available.get(3, TimeUnit.SECONDS)).path("canEdit").asBoolean()).isTrue();
            } finally {
                release.countDown();
            }
            assertThat(json.object(first.get()).at("/snapshot/documentId").asText())
                    .isEqualTo(json.object(second.get()).at("/snapshot/documentId").asText());
        }
    }

    // 同项目并发上传按声明长度预约空间。过期分片只在没有其他活跃上传或历史修订使用时回收。
    @Test
    void artifactQuotaAndRetention() throws Exception {
        var scene = setupScene();
        activateAll();
        var opened = json.object(documents.open(scope(director),
                new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null, null, null)));
        var s = bound(director, opened);
        var original = opened.at("/snapshot/contentDigest").asText();
        var seed = store.read(project, original);
        // 磁盘余量不足时不得登记成功、覆盖已存在的同摘要文件或消耗新额度。
        var diskFull = new ArtifactFiles(artifactRows, files.resolve("private"), Long.MAX_VALUE, publicMedia);
        assertThatThrownBy(() -> diskFull.publish(project, seed, sha -> {
            throw new AssertionError("磁盘不足时不得执行登记");
        })).isInstanceOf(BusinessException.class).hasMessageContaining("磁盘");
        assertThat(store.read(project, original)).isEqualTo(seed);
        var quota = store.usage(s);
        var input = new Stage("document", "application/json", 6 * 1024 * 1024, 3, "a".repeat(64));
        var attempts = List.of(key(s), key(s));
        var winner = new ArrayList<Scope>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CyclicBarrier(2);
            var results = attempts.stream().map(request -> pool.submit(() -> {
                start.await();
                return store.start(request, input);
            })).toList();
            for (int i = 0; i < results.size(); i++) {
                try {
                    results.get(i).get(10, TimeUnit.SECONDS);
                    winner.add(attempts.get(i));
                } catch (ExecutionException failure) {
                    assertThat(failure.getCause()).isInstanceOf(BusinessException.class).hasMessageContaining("存储空间");
                }
            }
        }
        assertThat(winner).hasSize(1);
        var staged = json.object(store.start(winner.getFirst(), input));
        String object = staged.get("objectId").asText();
        assertThat(store.usage(s).bytes()).isEqualTo(quota.bytes() + input.totalBytes());
        var keep = "共享内容".getBytes(StandardCharsets.UTF_8);
        var orphan = "过期独有内容".getBytes(StandardCharsets.UTF_8);
        String shared = ArtifactStore.digest(keep);
        String abandoned = ArtifactStore.digest(orphan);
        store.upload(key(s), object, 0, original, seed);
        store.upload(key(s), object, 1, shared, keep);
        store.upload(key(s), object, 2, abandoned, orphan);
        var active = new Stage("document", "application/json", 100, 2, "b".repeat(64));
        String current = json.object(store.start(key(s), active)).get("objectId").asText();
        store.upload(key(s), current, 0, shared, keep);
        artifactRows.updateById(EditorArtifact.builder().id(object).createdAt(now().minusHours(25)).build());
        var folder = files.resolve("private").resolve(String.valueOf(project));
        for (String sha : List.of(original, shared, abandoned)) {
            Files.setLastModifiedTime(folder.resolve(sha.substring(0, 2)).resolve(sha), FileTime.fromMillis(1));
        }
        maintenance.sweep(project);
        maintenance.sweep(project);
        assertThat(store.usage(s).bytes()).isEqualTo(quota.bytes() + 100);
        assertThat(store.usage(s).pending()).isOne();
        assertThatThrownBy(() -> store.start(winner.getFirst(), input)).hasMessageContaining("过期");
        assertThatThrownBy(() -> store.upload(key(s), object, 0, original, seed)).isInstanceOf(BusinessException.class);
        assertThat(folder.resolve(abandoned.substring(0, 2)).resolve(abandoned)).doesNotExist();
        assertThat(store.read(project, original)).isEqualTo(seed);
        assertThat(store.read(project, shared)).isEqualTo(keep);

        var body = json.read(new String(seed, StandardCharsets.UTF_8), ObjectNode.class);
        ((ObjectNode) body.at("/shots/0")).put("action", "放弃的修改");
        var discarded = stage(s, "document", body);
        var recent = stage(s, "document", body);
        var oldId = discarded.get("objectId").asText();
        var recentId = recent.get("objectId").asText();
        ageUploads(oldId);
        artifactRows.updateById(EditorArtifact.builder().id(recentId).createdAt(now().minusDays(8)).build());
        documents.change(key(s), new SessionOp(s.epoch(), "CLOSE"));
        maintenance.sweep(project);
        assertThat(artifactRows.selectById(oldId)).isNull();
        assertThat(artifactRows.selectById(recentId)).isNotNull();
        var digest = recent.get("sha256").asText();
        assertThat(store.read(project, digest)).isEqualTo(json.write(body).getBytes(StandardCharsets.UTF_8));
        ageUploads(recentId);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var barrier = new CyclicBarrier(2);
            var sweeps = List.of(1, 2).stream().map(n -> pool.submit(() -> {
                barrier.await();
                maintenance.sweep(project);
                return null;
            })).toList();
            for (var sweep : sweeps) {
                sweep.get(10, TimeUnit.SECONDS);
            }
        }
        assertThat(folder.resolve(digest.substring(0, 2)).resolve(digest)).doesNotExist();
        assertThat(store.read(project, original)).isEqualTo(seed);
    }

    // 两种排镜都保留来源。自由候选可供团队重开对照，但即使另有动作改动也不能夹带送审。
    @Test
    void pairCoverageCannotRetargetOrApplyCandidateCuts() throws Exception {
        var scene = setupScene();
        activateAll();
        var opened = json.object(documents.open(scope(director),
                new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null, null, null)));
        var editor = bound(director, opened);
        String doc = opened.at("/snapshot/documentId").asText();
        var seed = documents.read(editor, doc, 0);
        var body = draft(editor, seed);
        var plan = body.putObject("coverage").put("mode", "locked");
        plan.putArray("names").add("小云").add("车长");
        plan.putArray("windows").add("").add("小云：等等").add("车长：上车吧");
        var cuts = plan.putArray("cuts");
        for (int i = 0; i < 3; i++) {
            cuts.addObject().put("id", seed.baseRefs().get(i + 1).id()).put("kind", "window")
                    .put("startMs", i * 3000).put("endMs", (i + 1) * 3000).put("camera", i);
        }
        var changed = body.deepCopy();
        ((ObjectNode) changed.at("/sourceWindows/0")).put("dialogue", "伪造原文");
        assertThatThrownBy(() -> stage(editor, "document", changed)).isInstanceOf(BusinessException.class);
        var wrong = body.deepCopy();
        ((ObjectNode) wrong.at("/coverage/cuts/0")).put("id", id());
        assertThatThrownBy(() -> stage(editor, "document", wrong)).isInstanceOf(BusinessException.class);
        var drift = body.deepCopy();
        ((ObjectNode) drift.at("/coverage/cuts/0")).put("endMs", 3010);
        ((ObjectNode) drift.at("/coverage/cuts/1")).put("startMs", 3010);
        assertThatThrownBy(() -> stage(editor, "document", drift)).isInstanceOf(BusinessException.class);
        var locked = save(editor, seed, body);
        var fork = json.object(documents.open(scope(director), new Open("fusion.previs", "0.9.0", scene, "scene",
                "edit", "free", null, new Branch(doc, locked.revision(), null, null, null, null), null)));
        var author = bound(director, fork);
        var free = documents.read(author, fork.at("/snapshot/documentId").asText(), 0);
        assertThat(draft(author, free)).isEqualTo(body);
        plan.put("mode", "free");
        cuts.removeAll();
        cuts.addObject().put("id", id()).put("kind", "open").put("startMs", 0).put("endMs", 2500).put("camera", 0);
        cuts.addObject().put("id", id()).put("kind", "line").put("startMs", 2500).put("endMs", 4000)
                .put("camera", 1).put("line", 0).put("window", 1);
        var line = cuts.addObject().put("id", id()).put("kind", "line").put("startMs", 4000).put("endMs", 5550)
                .put("camera", 2).put("line", 1).put("window", 1);
        cuts.addObject().put("id", id()).put("kind", "close").put("startMs", 5550).put("endMs", 7550).put("camera", 0);
        assertThatThrownBy(() -> stage(author, "document", body)).isInstanceOf(BusinessException.class);
        line.put("window", 2);
        assertThatThrownBy(() -> stage(editor, "document", body)).isInstanceOf(BusinessException.class);
        ((ObjectNode) body.at("/shots/0")).put("action", "进站");
        var candidate = save(author, free, body);
        var copy = json.object(documents.open(scope(director), new Open("fusion.previs", "0.9.0", scene, "scene",
                "edit", "free", null, new Branch(free.documentId(), 1, candidate.contentDigest(), null, null, null), null)));
        var shared = bound(director, copy);
        var version = documents.read(shared, copy.at("/snapshot/documentId").asText(), 0);
        assertThat(draft(shared, version)).isEqualTo(body);
        assertThatThrownBy(() -> stage(shared, "change", Map.of("kind", "previs.change", "schema", 1,
                "scene", scene, "timing", "free", "previsObjectId", version.payloadId(), "shots", body.get("shots"))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("仅供对照");
        var current = boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director);
        assertThat(current).extracting(item -> item.get("version").asInt()).containsExactly(0, 0, 0);
        assertThat(current.getFirst().get("content").asText()).isEqualTo("入站");
        assertThatThrownBy(() -> remap.compare(shared, version.documentId(), 0)).hasMessageContaining("尚未变更");
        assertThat(json.object(documents.summary(scope(director), version.documentId(), 0)).has("previsRevisionId")).isFalse();

        // 正式分镜先在原业务模块增加第四镜并调整镜长。任何错位或中途修改都必须重新比较。
        var context = ResourceCommandContext.user(director, null);
        var extra = json.object(Map.of("content", "关门", "duration", 2,
                "sceneAssetItemId", current.getFirst().required("sceneAssetItemId").asLong()));
        business.execute(new StoryboardChildrenCommand(id(), STORYBOARD_SCENE, scene.number(), scene.version(),
                StoryboardChildrenCommand.Mode.APPEND, List.of(extra), List.of()), context);
        assertThatThrownBy(() -> remap.compare(shared, version.documentId(), 0)).hasMessageContaining("起止时间");
        var revised = boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director);
        var changes = new ArrayList<StoryboardBatchPatchCommand.Entry>();
        var lengths = List.of(2.50, 1.50, 1.55);
        for (int i = 0; i < lengths.size(); i++) {
            var shot = revised.get(i);
            changes.add(new StoryboardBatchPatchCommand.Entry(SHOT, shot.get("id").asLong(), shot.get("version").asInt(),
                    json.object(Map.of("duration", lengths.get(i)))));
        }
        business.execute(new StoryboardBatchPatchCommand(id(), boards.project(project, director).get("id").asLong(),
                changes), context);
        var mapping = remap.compare(shared, version.documentId(), 0);
        assertThat(mapping.candidates()).isTrue();
        assertThat(mapping.entries().get(1).sourceId()).isEqualTo(cuts.get(1).get("id").asText());
        assertThat(mapping.entries().getLast().shot().id()).isEqualTo(revised.getLast().get("id").asText());
        var last = mapping.entries().getLast().shot();
        business.patch(new ResourcePatchCommand(id(), SHOT, last.number(), last.version(),
                json.object(Map.of("content", "车门关闭"))), context);
        assertThatThrownBy(() -> remap.create(key(shared), version.documentId(), mapping.confirmation()))
                .hasMessageContaining("重新核对");
        var proposal = remap.compare(shared, version.documentId(), 0);
        var request = key(shared);
        var result = json.object(remap.create(request, version.documentId(), proposal.confirmation()));
        assertThat(json.object(remap.create(request, version.documentId(), proposal.confirmation()))).isEqualTo(result);
        var next = result.get("documentId").asText();
        var session = bound(director, json.object(documents.open(scope(director), new Open("fusion.previs", "0.9.0",
                proposal.scene(), "scene", "edit", "locked", next, null, null))));
        var snapshot = documents.read(session, next, 0);
        var mapped = draft(session, snapshot);
        assertThat(mapped.at("/coverage/mode").asText()).isEqualTo("locked");
        assertThat(mapped.at("/shots/3/action").asText()).isEqualTo("车门关闭");
        assertThat(mapped.at("/shots/0/action").asText()).isEqualTo("入站");
        assertThat(mapped.at("/coverage/cuts/2/camera").asInt()).isEqualTo(2);
        assertThat(mapped.at("/coverage/cuts/3/id").asText()).isEqualTo(last.id());
        assertThat(mapped.at("/coverage/cuts/3/endMs").asInt()).isEqualTo(7550);
        assertThat(draft(shared, version)).isEqualTo(body);
        assertThat(json.write(documents.shared(scope(director), scene.kind(), scene.number(), null))).doesNotContain(next);
        ((ObjectNode) mapped.at("/shots/3")).put("action", "缓缓关门");
        assertThat(save(session, snapshot, mapped).revision()).isOne();
        assertThat(boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director).getLast().get("content").asText())
                .isEqualTo("车门关闭");
    }

    // 只共享明确选中的修订，不能由同组用户发现或读取原分支。时码平移不应更新后两镜的版本。
    @Test
    void privateRetimeSharesOnlySelectedRevision() throws Exception {
        var scene = setupScene();
        activateAll();
        var artist = account();
        members.insert(ProjectMember.builder().projectId(project).userId(artist.userId()).role(3).build());
        var primary = json.object(documents.open(scope(artist),
                new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null, null, null)));
        // 工程共享不授予其他成员解密个人草稿的权限。重开同版编辑会话仍能恢复。
        var mainId = primary.at("/snapshot/documentId").asText();
        var editing = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", mainId, null, null);
        var reading = new Open("fusion.previs", "0.9.0", scene, "scene", "read", "locked", mainId, null, null);
        var originalKey = recovery.grant(bound(artist, primary), mainId);
        var reopenedKey = recovery.grant(bound(artist, json.object(documents.open(scope(artist), editing))), mainId);
        var otherKey = recovery.grant(bound(director, json.object(documents.open(scope(director), editing))), mainId);
        assertThat(originalKey).containsEntry("enabled", true).isEqualTo(reopenedKey);
        assertThat(otherKey.get("key")).isNotEqualTo(originalKey.get("key"));
        assertThat(otherKey.get("bucket")).isNotEqualTo(originalKey.get("bucket"));
        var readOnly = bound(artist, json.object(documents.open(scope(artist), reading)));
        assertThatThrownBy(() -> recovery.grant(readOnly, mainId)).isInstanceOf(BusinessException.class);
        var opened = json.object(documents.open(scope(artist), new Open("fusion.previs", "0.9.0", scene,
                "scene", "edit", "free", null, new Branch(primary.at("/snapshot/documentId").asText(), 0, null, null, null, null), null)));
        var own = bound(artist, opened);
        String doc = opened.at("/snapshot/documentId").asText();
        var seed = documents.read(own, doc, 0);
        var body = draft(own, seed);
        ((ObjectNode) body.at("/shots/0")).put("endMs", 2200);
        assertThatThrownBy(() -> stage(own, "document", body)).isInstanceOf(BusinessException.class);
        ((ObjectNode) body.at("/shots/1")).put("startMs", 2200).put("endMs", 5200);
        ((ObjectNode) body.at("/shots/2")).put("startMs", 5200).put("endMs", 8200);
        var saved = save(own, seed, body);
        // 两个图位可引用同一原件。只分享选定的附件，不允许猜测其他修订或项目的附件编号。
        var image = files.resolve("private.png");
        ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "png", image.toFile());
        var bytes = Files.readAllBytes(image);
        var sha = ArtifactStore.digest(bytes);
        var staged = json.object(store.start(key(own), new Stage("attachment", "image/png", bytes.length, 1, sha)));
        String object = staged.required("objectId").asText();
        store.upload(key(own), object, 0, sha, bytes);
        store.seal(key(own), object, new Seal(sha, 1));
        var shot = saved.baseRefs().get(1).id();
        var frame = new PrevisFrames.Request(1, saved.contentDigest(), shot, "KEYFRAME", object, sha);
        var alternate = new PrevisFrames.Request(1, saved.contentDigest(), shot, "FOUR_VIEWS", object, sha);
        var include = json.object(frames.bind(key(own), doc, frame)).required("id").asText();
        var omit = json.object(frames.bind(key(own), doc, alternate)).required("id").asText();
        assertThat(json.object(shares.options(own, doc, 1)).required("items").size()).isEqualTo(2);
        var secret = body.deepCopy();
        ((ObjectNode) secret.at("/shots/0")).put("action", "私下推敲");
        var newer = save(own, saved, secret);
        assertThatThrownBy(() -> documents.open(scope(director), new Open("fusion.previs", "0.9.0", scene,
                "scene", "read", "free", doc, null, null))).isInstanceOf(BusinessException.class);
        assertThat(json.write(documents.list(scope(director), null, null, null))).doesNotContain(doc);
        assertThat(json.write(commands.feed(scope(director), 0))).doesNotContain(doc);
        assertThat(json.write(commands.feed(scope(artist), 0))).contains(doc);
        assertThatThrownBy(() -> documents.open(scope(artist), new Open("fusion.previs", "0.9.0", scene,
                "scene", "edit", "free", null, new Branch(doc, 1, newer.contentDigest(), null, null, null), null)))
                .isInstanceOf(BusinessException.class);
        var before = json.write(documents.list(scope(director), null, null, null));
        for (var ids : List.of(List.of(include, id()), List.of(include, include))) {
            assertThatThrownBy(() -> documents.open(scope(artist), new Open("fusion.previs", "0.9.0", scene,
                    "scene", "edit", "free", null, new Branch(doc, 1, saved.contentDigest(), ids, null, null), null)))
                    .isInstanceOf(BusinessException.class);
            assertThat(json.write(documents.list(scope(director), null, null, null))).isEqualTo(before);
        }
        var share = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "free", null,
                new Branch(doc, 1, saved.contentDigest(), List.of(include), null, null), null);
        var operation = scope(artist);
        var shared = json.object(documents.open(operation, share));
        assertThat(json.object(documents.open(operation, share))).isEqualTo(shared);
        var copyId = shared.at("/snapshot/documentId").asText();
        assertThat(json.write(documents.list(scope(director), null, null, null))).contains(copyId).doesNotContain(doc);
        var editor = bound(director, json.object(documents.open(scope(director),
                new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "free", copyId, null, null))));
        var copy = documents.read(editor, copyId, 0);
        assertThat(draft(editor, copy)).isEqualTo(body);
        var history = json.object(frames.history(editor, copyId, 0, Long.parseLong(shot))).required("items");
        assertThat(history.size()).isOne();
        assertThat(history.at("/0/frame/purpose").asText()).isEqualTo("KEYFRAME");
        assertThat(frames.read(editor, copyId, history.at("/0/id").asText()).bytes()).isEqualTo(bytes);
        assertThatThrownBy(() -> frames.read(editor, copyId, omit)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> shares.options(editor, doc, 1)).isInstanceOf(BusinessException.class);
        // 作者签发的项目凭证也不能查看私稿或直接获取受控文件地址。
        var sharedList = documents.shared(scope(artist), scene.kind(), scene.number(), null);
        assertThat(json.write(sharedList)).contains(copyId).doesNotContain(doc);
        assertThatThrownBy(() -> documents.summary(scope(artist), doc, 1)).isInstanceOf(BusinessException.class);
        assertThat(json.write(documents.summary(scope(artist), copyId, 0))).contains(copy.contentDigest())
                .doesNotContain(copy.payloadId());
        assertThatThrownBy(() -> store.range(editor, newer.payloadId(), "bytes=0-4095")).isInstanceOf(BusinessException.class);
        var file = stage(editor, "change", Map.of("kind", "previs.change", "schema", 1, "scene", scene,
                "timing", "free", "previsObjectId", copy.payloadId(), "shots", body.get("shots")));
        var diff = approveAndApply(editor, copy, file, "previs.change");
        assertThat(diff.at("/edits/0/afterMs").asInt()).isEqualTo(2200);
        var updated = boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director);
        assertThat(updated).extracting(item -> item.get("version").asInt()).containsExactly(1, 0, 0);
        assertThat(updated.getFirst().get("duration").decimalValue()).isEqualByComparingTo("2.20");
        var preview = remap.compare(editor, copyId, 0);
        assertThat(preview.candidates()).isFalse();
        var locked = json.object(remap.create(key(editor), copyId, preview.confirmation()));
        var target = locked.required("documentId").asText();
        var session = bound(director, json.object(documents.open(scope(director), new Open("fusion.previs", "0.9.0",
                preview.scene(), "scene", "edit", "locked", target, null, null))));
        var reloaded = draft(session, documents.read(session, target, 0));
        assertThat(reloaded.at("/shots/0/shot/version").asInt()).isOne();
        assertThat(reloaded.at("/sourceWindows/0/endMs").asInt()).isEqualTo(2200);
        assertThat(reloaded.get("positions")).isEqualTo(body.get("positions"));
        assertThat(json.object(frames.history(session, target, 0, Long.parseLong(shot))).required("items")).isEmpty();
    }

    // 送审不能伪造原文。正式写入仅替换指定对白，保留角色、表演提示和分镜。
    @Test
    void scriptReviewPreservesBindings() throws Exception {
        var scene = setupScene();
        activateAll();
        var opened = json.object(documents.open(scope(director), new Open("fusion.writing", "0.3.0", scriptScene,
                "script", "edit", "locked", null, null, null)));
        var session = bound(director, opened);
        var seed = documents.read(session, opened.at("/snapshot/documentId").asText(), 0);
        var body = draft(session, seed);
        var forged = body.deepCopy();
        ((ObjectNode) forged.at("/original/lines/0")).put("text", "改写原文");
        assertThatThrownBy(() -> stage(session, "document", forged)).isInstanceOf(BusinessException.class);
        var notes = body.putObject("notes");
        notes.putObject("3").put("alternative", "不存在的对白");
        assertThatThrownBy(() -> stage(session, "document", body)).hasMessageContaining("批注");
        notes.removeAll();
        notes.putObject("1").put("comment", "保留低声提示").put("alternative", "请留步");
        var options = json.object(writing.windows(session, scriptScene.number(), scriptScene.version(), 0));
        assertThatThrownBy(() -> writing.materials(session, scriptScene.number() + 1, scriptScene.version(), 0))
                .isInstanceOf(BusinessException.class);
        var window = (ObjectNode) options.at("/items/1/window");
        assertThat(window.path("startMs").asInt()).isEqualTo(3000);
        assertThat(window.path("endMs").asInt()).isEqualTo(6000);
        body.putObject("windows").set("1", window);
        ((ArrayNode) body.get("lines")).set(0, body.textNode("等我一下"));
        var saved = save(session, seed, body);
        var change = stage(session, "change", Map.of("kind", "writing.change", "schema", 1, "scene", scriptScene,
                "writingObjectId", saved.payloadId(), "contentDigest", saved.contentDigest()));
        assertThatThrownBy(() -> proposals.create(key(session), new Proposal(saved.documentId(), 1, "writing.change",
                saved.baseRefs(), change.get("objectId").asText(), change.get("sha256").asText())))
                .isInstanceOf(BusinessException.class).hasMessageContaining("理由");
        body.put("reason", "交代人物关系");
        // 草稿可以保留待核对的旧时段，但不能让自填时码进入已封存的差异。
        window.put("startMs", 3100);
        var altered = save(session, saved, body);
        var wrong = stage(session, "change", Map.of("kind", "writing.change", "schema", 1, "scene", scriptScene,
                "writingObjectId", altered.payloadId(), "contentDigest", altered.contentDigest()));
        assertThatThrownBy(() -> proposals.create(key(session), new Proposal(altered.documentId(), altered.revision(),
                "writing.change", altered.baseRefs(), wrong.get("objectId").asText(), wrong.get("sha256").asText())))
                .hasMessageContaining("时段");
        window.put("startMs", 3000);
        var ready = save(session, altered, body);
        var file = stage(session, "change", Map.of("kind", "writing.change", "schema", 1, "scene", scriptScene,
                "writingObjectId", ready.payloadId(), "contentDigest", ready.contentDigest()));
        var diff = approveAndApply(session, ready, file, "writing.change");
        assertThat(diff.at("/script/edits/0/before").asText()).isEqualTo("等等");
        assertThat(diff.at("/script/edits/0/comment").asText()).isEqualTo("保留低声提示");
        assertThat(diff.at("/script/edits/0/window")).isEqualTo(window);
        assertThat(diff.toString()).doesNotContain("请留步");
        assertThat(diff.at("/script/impacts/0/version").isIntegralNumber()).isTrue();
        assertThat(diff.at("/script/impacts/0/shots").asInt()).isEqualTo(3);
        var result = access.subject(scope(director), new Ref("scriptScene", scriptScene.id(), scriptScene.version() + 1));
        assertThat(result.at("/dialogues/0/content").asText()).isEqualTo("等我一下");
        assertThat(result.at("/dialogues/0/parenthetical").asText()).isEqualTo("低声");
        assertThat(result.at("/dialogues/0/character_name").asText()).isEqualTo("小云");
        assertThat(result.at("/dialogues/1/content").asText()).isEqualTo("车门打开");
        assertThat(boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director))
                .extracting(shot -> shot.get("version").asInt()).containsExactly(0, 0, 0);
    }

    // 审批后分镜数量不变，但原镜已改。应用时应将提案转为过期并保留正式剧本。
    @Test
    void writingApprovalDoesNotSurviveReplacingShotContent() throws Exception {
        var scene = setupScene();
        activateAll();
        var opened = json.object(documents.open(scope(director), new Open("fusion.writing", "0.3.0", scriptScene,
                "script", "edit", "locked", null, null, null)));
        var session = bound(director, opened);
        var seed = documents.read(session, opened.at("/snapshot/documentId").asText(), 0);
        var revision = draft(session, seed).put("description", "清晨").put("reason", "调整开场时间");
        var saved = save(session, seed, revision);
        var file = stage(session, "change", Map.of("kind", "writing.change", "schema", 1, "scene", scriptScene,
                "writingObjectId", saved.payloadId(), "contentDigest", saved.contentDigest()));
        var digest = file.required("sha256").asText();
        var input = new Proposal(saved.documentId(), 1, "writing.change", saved.baseRefs(),
                file.required("objectId").asText(), digest);
        String proposal = json.object(proposals.create(key(session), input)).required("proposalId").asText();
        proposals.decide(scope(director), proposal, new Decision(1, digest, "APPROVE", "已核对时间"));
        var shot = boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director).getFirst();
        business.patch(new ResourcePatchCommand(id(), SHOT, shot.required("id").asLong(), shot.required("version").asInt(),
                json.object(Map.of("content", "夜间入站"))), ResourceCommandContext.user(director, null));
        assertThatThrownBy(() -> proposals.apply(scope(director), proposal, new Apply(2, digest, saved.baseRefs())))
                .hasMessageContaining("批准已失效");
        assertThat(json.object(proposals.inspect(scope(director), proposal, false)).required("status").asText())
                .isEqualTo("STALE");
        assertThat(access.subject(scope(director), scriptScene).required("sceneDescription").asText()).isEqualTo("雨后");
    }

    // 两名成员在同一基线上修改，输掉竞争的一方能从旧快照派生。提案只更新目标镜头且回执可重放。
    @Test
    void concurrentSaveBranchAndReview() throws Exception {
        var scene = setupScene();
        var artist = account();
        var viewer = account();
        members.insert(ProjectMember.builder().projectId(project).userId(artist.userId()).role(3).build());
        members.insert(ProjectMember.builder().projectId(project).userId(viewer.userId()).role(4).build());
        var releases = activateAll();
        var input = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null, null, null);
        assertThatThrownBy(() -> documents.open(scope(viewer), input)).isInstanceOf(BusinessException.class);
        var opened = json.object(documents.open(scope(director), input));
        String doc = opened.at("/snapshot/documentId").asText();
        // 第二位成员也从场次入口进入，不能另起一个互不冲突的主工程。
        var joined = json.object(documents.open(scope(artist), input));
        assertThat(joined.at("/snapshot/documentId").asText()).isEqualTo(doc);
        var first = bound(director, opened);
        var second = bound(artist, joined);
        var baseline = documents.read(first, doc, 0);
        var drafts = new ArrayList<ObjectNode>();
        var saves = new ArrayList<Callable<Integer>>();
        var gate = new CyclicBarrier(2);
        for (var edit : List.of(first, second)) {
            var draft = json.read(new String(store.range(edit, baseline.payloadId(), "bytes=0-4095").content(),
                    StandardCharsets.UTF_8), ObjectNode.class);
            ((ObjectNode) draft.at("/shots/2")).put("action", "回望" + edit.user());
            var point = (ObjectNode) draft.path("positions").path(baseline.baseRefs().get(1).id());
            point.putObject("staging").put("view", 11).put("extras", 8);
            drafts.add(draft);
            var file = stage(edit, "document", draft);
            var command = new Commit(0, edit.key(), baseline.baseRefs(), file.get("objectId").asText(),
                    file.get("sha256").asText());
            saves.add(() -> {
                gate.await(10, TimeUnit.SECONDS);
                try {
                    var receipt = documents.commit(edit, doc, command);
                    assertThat(documents.commit(edit, doc, command)).isEqualTo(receipt);
                    return 200;
                } catch (BusinessException conflict) {
                    return conflict.getCode();
                }
            });
        }
        int winner;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = executor.invokeAll(saves);
            var codes = List.of(results.getFirst().get(), results.getLast().get());
            assertThat(codes).containsExactlyInAnyOrder(200, 409);
            winner = codes.indexOf(200);
        }
        var loser = winner == 0 ? artist : director;
        var branch = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null, new Branch(doc, 0, null, null, null, null), null);
        var copy = json.object(documents.open(scope(loser), branch));
        assertThat(copy.at("/snapshot/documentId").asText()).isNotEqualTo(doc);
        assertThat(copy.at("/snapshot/contentDigest").asText()).isEqualTo(baseline.contentDigest());
        // 封存时拒绝私自改时码，防止无效文件被标为可用。
        var retimed = drafts.get(winner).deepCopy();
        ((ObjectNode) retimed.at("/shots/0")).put("endMs", 0);
        assertThatThrownBy(() -> stage(first, "document", retimed)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("锁时");
        var outOfRange = drafts.get(winner).deepCopy();
        var position = outOfRange.path("positions").path(baseline.baseRefs().get(1).id());
        ((ObjectNode) position.get("staging")).put("view", 12);
        assertThatThrownBy(() -> stage(first, "document", outOfRange)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("机位");
        var saved = documents.read(first, doc, 1);
        // 附件仅在同一工程的已保存镜头上可读，分支和错误镜头不能串用。
        var png = files.resolve("view.png");
        ImageIO.write(new BufferedImage(128, 72, BufferedImage.TYPE_INT_RGB), "png", png.toFile());
        var bytes = Files.readAllBytes(png);
        String digest = ArtifactStore.digest(bytes);
        var attachment = new Stage("attachment", "image/png", bytes.length, 1, digest);
        String object = json.object(store.start(key(first), attachment)).get("objectId").asText();
        store.upload(key(first), object, 0, digest, bytes);
        store.seal(key(first), object, new Seal(digest, 1));
        var shotId = saved.baseRefs().get(1).id();
        var frame = new PrevisFrames.Request(1, saved.contentDigest(), shotId, "KEYFRAME", object, digest);
        var viewId = json.object(frames.bind(key(first), doc, frame)).get("id").asText();
        assertThat(frames.read(second, doc, viewId).bytes()).isEqualTo(bytes);
        assertThatThrownBy(() -> frames.read(bound(loser, copy), copy.at("/snapshot/documentId").asText(), viewId))
                .isInstanceOf(BusinessException.class);
        // 出图不等于批准。只有项目负责人能把当前共享附件入库，同一审批重放返回原作业。
        var approval = new PrevisMaterials.Approval(1, saved.contentDigest(), digest, shotId, "KEYFRAME", "整场参考");
        assertThatThrownBy(() -> materials.approve(key(second), doc, viewId, approval)).isInstanceOf(BusinessException.class);
        var approveKey = key(first);
        var admission = materials.approve(approveKey, doc, viewId, approval);
        assertThat(materials.approve(approveKey, doc, viewId, approval)).isEqualTo(admission);
        assertThatThrownBy(() -> materials.approve(key(first), doc, viewId, approval)).hasMessageContaining("已提交");
        worker.process(awaitClaim());
        var views = json.object(frames.history(second, doc, 1, Long.parseLong(shotId)));
        assertThat(views.at("/items/0/material/output/sha256").asText()).isEqualTo(digest);
        assertThat(views.at("/items/0/material/state").asText()).isEqualTo("READY");
        var foreign = new PrevisFrames.Request(1, saved.contentDigest(), "9999", "KEYFRAME", object, digest);
        assertThatThrownBy(() -> frames.bind(key(first), doc, foreign)).isInstanceOf(BusinessException.class);
        var change = stage(first, "change", Map.of("kind", "previs.change", "schema", 1, "scene", scene,
                "timing", "locked", "previsObjectId", saved.payloadId(), "shots", drafts.get(winner).get("shots")));
        String sha = change.get("sha256").asText();
        var proposal = new Proposal(doc, 1, "previs.change", saved.baseRefs(), change.get("objectId").asText(), sha);
        String pid = json.object(proposals.create(key(first), proposal)).get("proposalId").asText();
        var decision = new Decision(1, sha, "APPROVE", "确认动作");
        assertThatThrownBy(() -> proposals.decide(scope(artist), pid, decision)).isInstanceOf(BusinessException.class);
        proposals.decide(scope(director), pid, decision);
        var apply = new Apply(2, sha, saved.baseRefs());
        var request = scope(director);
        var receipt = proposals.apply(request, pid, apply);
        assertThat(proposals.apply(request, pid, apply)).isEqualTo(receipt);
        assertThatThrownBy(() -> proposals.apply(scope(director), pid, apply)).isInstanceOf(BusinessException.class);
        assertThat(boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director))
                .extracting(shot -> shot.get("version").asInt()).containsExactly(0, 0, 1);
        // 无更新的轮询必须保留游标，否则下一轮将重播全部事件。
        var cursor = json.object(commands.feed(scope(artist), 0)).get("cursor").asLong();
        assertThat(cursor).isPositive();
        var idle = json.object(commands.feed(scope(artist), cursor));
        assertThat(idle.get("cursor").asLong()).isEqualTo(cursor);
        assertThat(idle.get("events").isEmpty()).isTrue();
        access.install(scope(director), new Install(1, "FROZEN", releases));
        // 冻结同时覆盖旧分镜写入口和普通生成，恢复后同一个未受理的编辑可以提交。
        assertThatThrownBy(() -> access.install(scope(director), new Install(2, "SHADOW_READ", releases)))
                .hasMessageContaining("已有制作或审核记录");
        var currentShot = saved.baseRefs().get(1);
        var legacy = new ResourcePatchCommand(id(), SHOT, currentShot.number(), 0,
                json.object(Map.of("content", "恢复后修改")));
        var actor = ResourceCommandContext.user(director, null);
        assertThatThrownBy(() -> business.patch(legacy, actor)).hasMessageContaining("项目制作已暂停");
        var task = VideoTask.builder().userId(director.userId()).projectId(project).prompt("入站")
                .modelId(7L).count(1).duration(5).build();
        assertThatThrownBy(() -> generationService.video(task, id(), actor, null)).hasMessageContaining("项目制作已暂停");
        var still = ImageTask.builder().userId(director.userId()).projectId(project).prompt("入站")
                .modelId(7L).count(1).build();
        assertThatThrownBy(() -> generationService.image(still, id(), actor, null)).hasMessageContaining("项目制作已暂停");
        var queued = mock(GenerationSubmission.class);
        when(queued.id()).thenReturn(id());
        when(queued.projectId()).thenReturn(project);
        assertThatThrownBy(() -> plans.beforeSend(queued)).hasMessageContaining("项目制作已暂停");
        assertThat(boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director))
                .extracting(shot -> shot.get("version").asInt()).containsExactly(0, 0, 1);
        var revoked = json.object(commands.feed(scope(artist), cursor));
        assertThat(revoked.at("/events/0/kind").asText()).isEqualTo("capability.revoked");
        assertThatThrownBy(() -> documents.change(key(second), new SessionOp(1, "RENEW")))
                .isInstanceOf(BusinessException.class);
        access.install(scope(director), new Install(2, "STUDIO", releases));
        business.patch(legacy, actor);
        assertThat(boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director).getFirst()
                .required("content").asText()).isEqualTo("恢复后修改");
    }

    @Autowired MediaIntakeService media;
    @Autowired VideoComposeService legacyCompose;
    @Autowired StoryboardRetakes legacyRetakes;
    @Autowired ProductionStore production;
    @Autowired ProductionRecords records;
    @Autowired GenerationReviewAdmission reviews;
    @MockitoSpyBean GenerationReviewModels reviewModels;
    @Autowired ProductionPlans plans;
    @Autowired ProductionQueue queue;
    @Autowired ProductionWorker worker;
    @Autowired ProductionInbox inbox;
    @Autowired ShotSelections selections;
    @Autowired SelectionStages stages;
    @Autowired ProductionStages workflow;
    @Autowired ProductionTrial trial;
    @Autowired PrevisMaterials materials;
    @Autowired ProductionScenes scenes;
    @Autowired ProductionTimelines timelines;
    @Autowired DeliverySnapshotService snapshots;
    @Autowired TakeRepairs repairs;
    @Autowired StudioAgents agents;

    // 入队使用 JVM 时间，领取使用 MySQL 时间。仅在预期有任务时等租约到期，领到其他项目的任务立即失败。
    private ProductionEntry awaitClaim() {
        var job = Awaitility.await().pollDelay(0, TimeUnit.MILLISECONDS).pollInterval(20, TimeUnit.MILLISECONDS)
                .atMost(2, TimeUnit.SECONDS).until(queue::claim, Objects::nonNull);
        assertThat(job.getProjectId()).isEqualTo(project);
        return job;
    }

    // 原镜头锁保留原因、身份和版本。上游复审不能阻挡单独解锁，也不能借解锁改内容。
    @Test
    void studioLocksRequireAnIndependentHumanDecision() throws Exception {
        var scene = setupScene();
        activateAll();
        var shot = boards.children(SHOT, STORYBOARD_SCENE, scene.number(), director).getFirst();
        long shotId = shot.path("id").longValue();
        var actor = ResourceCommandContext.user(director, null);
        var path = files.resolve("locked.mp4");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=128x72:r=24:d=1",
                "-c:v", "libx264", path.toString()).inheritIO().start().waitFor()).isZero();
        var video = media.result(path, "待审.mp4", "video/mp4", id(), project, actor);
        business.patch(new ResourcePatchCommand(id(), SHOT, shotId, 0,
                json.object(Map.of("videoUrl", MediaReference.of(video.id())))), actor);
        var bare = new ResourcePatchCommand(id(), SHOT, shotId, 1, json.object(Map.of("videoLocked", true)));
        assertThatThrownBy(() -> business.patch(bare, actor)).hasMessageContaining("原因");
        var lock = bare.patch().deepCopy().put("videoLockReason", "导演核定构图");
        var command = new ResourcePatchCommand(id(), SHOT, shotId, 1, lock);
        var artist = account();
        members.insert(ProjectMember.builder().projectId(project).userId(artist.userId()).role(3).build());
        var sameVideo = new ResourcePatchCommand(id(), SHOT, shotId, 1, json.object(Map.of(
                "videoUrl", MediaReference.of(video.id()), "videoReviewStatus", "PENDING")));
        assertThatThrownBy(() -> business.patch(sameVideo, ResourceCommandContext.user(artist, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> business.patch(command, ResourceCommandContext.user(artist, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> business.patch(new ResourcePatchCommand("mcp:" + id(), SHOT, shotId, 1, lock), actor))
                .isInstanceOf(BusinessException.class);
        business.patch(command, actor);
        var history = boards.videoHistory(shotId, director).getFirst();
        assertThat(history.videoLockReason()).isEqualTo("导演核定构图");
        assertThat(history.actorUserId()).isEqualTo(String.valueOf(director.userId()));
        assertThat(history.version()).isEqualTo(2);
        var unlock = json.object(Map.of("videoLocked", false, "videoLockReason", "复核首帧"));
        var combined = new ResourcePatchCommand(id(), SHOT, shotId, 2, unlock.deepCopy().put("content", "换景"));
        assertThatThrownBy(() -> business.patch(combined, actor)).hasMessageContaining("单独");
        var owner = String.valueOf(director.userId());
        workflow.execute(scope(director), new ProductionStages.Action("SCRIPT", 0, "ASSIGN",
                new Assignment(owner, owner), null, null, "重新审稿"));
        var result = business.patch(new ResourcePatchCommand(id(), SHOT, shotId, 2, unlock), actor).result();
        assertThat(result.required("videoLocked").asBoolean()).isFalse();
        assertThat(result.required("content").asText()).isEqualTo("入站");
        assertThat(boards.videoHistory(shotId, director).getFirst().videoLockReason()).isEqualTo("复核首帧");
    }

    // 参考视频在 56 帧上限中取用第七秒动作。错误的整片前缀、重放重复入库或未移除原声都会改变结果。
    @Test
    void referenceClipUsesConfirmedWindowAndRetainsOriginal() throws Exception {
        setupScene();
        activateAll();
        var descriptor = SimulatedH3.videoWorkflow(h3Workflows);
        var original = files.resolve("reference-ten.mp4");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i", "color=c=black:s=128x72:r=24:d=10",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:d=10", "-vf",
                "drawbox=color=white:t=fill:enable='between(n,168,223)'", "-c:v", "libx264", "-c:a", "aac",
                original.toString()).inheritIO().start().waitFor()).isZero();
        var source = Source.from(media.result(original, "第七秒动作.mp4", "video/mp4", id(), project,
                ResourceCommandContext.user(director, null)));
        var tooLong = new H3References.Slice(source, descriptor, 1, 168, 225);
        assertThatThrownBy(() -> references.submit(scope(director), tooLong)).hasMessageContaining("上限");
        var shortClip = new H3References.Slice(source, descriptor, 1, 168, 224);
        var request = scope(director);
        var job = references.submit(request, shortClip);
        assertThat(references.submit(request, shortClip)).isEqualTo(job);
        worker.process(awaitClaim());
        var rows = json.object(references.history(scope(director), source.mediaId(), Integer.MAX_VALUE)).get("items");
        assertThat(rows.size()).isOne();
        assertThat(rows.at("/0/state").textValue()).isEqualTo("READY");
        var output = rows.at("/0/output/mediaId").textValue();
        var file = files.resolve("reference-selected.mp4");
        reader.copy(output, director, file, 1024 * 1024);
        var raw = files.resolve("selected.gray");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-i", file.toString(), "-vf", "scale=1:1",
                "-pix_fmt", "gray", "-f", "rawvideo", raw.toString()).inheritIO().start().waitFor()).isZero();
        var bytes = Files.readAllBytes(raw);
        assertThat(bytes).hasSize(56);
        for (byte value : bytes) {
            assertThat(Byte.toUnsignedInt(value)).isGreaterThan(240);
        }
        assertThat(mediaQueries.get(output, director).content().hasAudio()).isFalse();
        assertThat(Source.from(mediaQueries.get(source.mediaId(), director))).isEqualTo(source);
    }

    // 9 秒稿面、10 秒回片。严禁按稿面强制裁剪，空洞须有明确的弃用区间，审批前后不得偷换片段。
    @Test
    void actualFramesAndApproval() throws Exception {
        var ref = setupScene();
        var v = new Version(ref.id(), ref.version());
        activateAll();
        var original = files.resolve("ten.mp4");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=128x72:r=24:d=10",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:d=10", "-c:v", "libx264", "-c:a", "aac",
                original.toString()).inheritIO().start().waitFor()).isZero();
        var source = Source.from(media.result(original, "原片.mp4", "video/mp4", id(), project,
                ResourceCommandContext.user(director, null)));
        var request = scope(director);
        var input = new ImportTake(v, source, null);
        var first = json.object(plans.register(request, input));
        assertThat(json.object(plans.register(request, input))).isEqualTo(first);
        assertThat(first.get("stale").asBoolean()).isFalse();
        String id = first.get("takeId").asText();
        var job = awaitClaim();
        assertThat(queue.claim()).isNull();
        // 本地分析中断后只能重新领取同一条记录。原租约不可继续写入，重复回执不产生新候选。
        queue.fail(job);
        var failed = json.object(inbox.detail(scope(director), id));
        assertThat(failed.path("state").asText()).isEqualTo("ANALYSIS_FAILED");
        var retry = new Version(id, failed.get("revision").asInt());
        var retryKey = scope(director);
        var resumed = json.object(plans.retryAnalysis(retryKey, retry));
        assertThat(json.object(plans.retryAnalysis(retryKey, retry))).isEqualTo(resumed);
        assertThatThrownBy(() -> plans.retryAnalysis(scope(director), retry)).isInstanceOf(BusinessException.class);
        var next = awaitClaim();
        assertThat(next.getId()).isEqualTo(id);
        assertThatThrownBy(() -> queue.renew(job)).isInstanceOf(CancellationException.class);
        worker.process(next);
        var ready = json.object(inbox.detail(scope(director), id));
        assertThat(ready.path("state").asText()).isEqualTo("READY");
        assertThat(ready.path("sourceFrames").asInt()).isEqualTo(240);
        var scene = scenes.snapshot(scope(director), v);
        var regions = new ArrayList<Region>();
        for (var shot : scene.shots()) {
            int start = 72 * regions.size();
            regions.add(new Region(regions.size() + 1, start, start + 72, List.of(shot.shot().id()), null));
        }
        int rev = ready.path("revision").asInt();
        assertThatThrownBy(() -> selections.cuts(scope(director), id, new Cuts(rev, source, 240, 24, 1, regions,
                List.of()))).isInstanceOf(BusinessException.class);
        var cuts = new Cuts(rev, source, 240, 24, 1, regions, List.of(new Exclusion(216, 240, "去除尾帧")));
        var map = json.object(selections.cuts(scope(director), id, cuts));
        var mapping = new Version(map.at("/cutMap/id").asText(), 1);
        // 一次试剪只改变第一镜内部的 24 帧，沿用原声。跨越实际切点或修改已锁镜头都必须失败。
        String regionId = map.at("/regionIds/0").asText();
        // 过期状态不能取消运行中的作业。新状态取消后，旧工作器无法续租或覆盖结果。
        var target = new RegionTracking.Request(mapping, regionId, 12, 36, 16, 16,
                List.of(new PixelRepair.Key(12, 2, 2)), null);
        var posted = json.object(repairs.track(scope(director), id, target));
        var trackJob = awaitClaim();
        assertThat(trackJob.getId()).isEqualTo(posted.required("id").asText());
        assertThatThrownBy(() -> offlineJobs.cancel(scope(director), new Version(trackJob.getId(), 1)))
                .isInstanceOf(BusinessException.class);
        offlineJobs.cancel(scope(director), new Version(trackJob.getId(), 2));
        assertThatThrownBy(() -> queue.renew(trackJob)).isInstanceOf(CancellationException.class);
        assertThat(json.object(repairs.tracking(scope(director), id, Integer.MAX_VALUE)).at("/items/0/state").asText())
                .isEqualTo("CANCELLED");
        var ocr = new RegionTracking.Request(mapping, regionId, 12, 36, 16, 16,
                target.keys(), new RegionTracking.Recognition("c".repeat(64), 4));
        assertThatThrownBy(() -> repairs.track(scope(director), id, ocr)).hasMessageContaining("离线工具不可用");
        var outside = new TakeRepairs.Replace(regionId, 60, 80, source, 0, null, null, null);
        assertThatThrownBy(() -> repairs.repair(scope(director), id,
                new TakeRepairs.Request(mapping, List.of(outside)))).isInstanceOf(BusinessException.class);
        var patch = new TakeRepairs.Request(mapping, List.of(new TakeRepairs.Replace(regionId, 12, 36, source, 120, null, null, null)));
        // 本地修复不能借窗口读取相邻帧，也不能冒用不同入点或补拍授权。可与普通替换一次合成。
        for (var invalid : List.of(
                new TakeRepairs.Replace(regionId, 40, 44, source, 40, null, 5, null),
                new TakeRepairs.Replace(regionId, 40, 60, source, 42, null, 5, null),
                new TakeRepairs.Replace(regionId, 40, 60, source, 40, mapping, 5, null),
                new TakeRepairs.Replace(regionId, 4, 64, source, 4, null, 32, null),
                new TakeRepairs.Replace(regionId, 4, 64, source, 4, null, 1, null))) {
            assertThatThrownBy(() -> repairs.repair(scope(director), id,
                    new TakeRepairs.Request(mapping, List.of(invalid)))).hasMessageContaining("去闪烁");
        }
        var filtered = new TakeRepairs.Replace(regionId, 40, 60, source, 40, null, 5, null);
        var mixed = new TakeRepairs.Request(mapping, List.of(patch.edits().getFirst(), filtered));
        var repairKey = scope(director);
        var candidate = json.object(repairs.repair(repairKey, id, mixed));
        assertThat(json.object(repairs.repair(repairKey, id, mixed))).isEqualTo(candidate);
        assertThatThrownBy(() -> repairs.repair(repairKey, id, patch)).hasMessageContaining("请求编号");
        worker.process(awaitClaim());
        var revised = json.object(inbox.detail(scope(director), candidate.get("takeId").asText()));
        assertThat(revised.path("state").asText()).isEqualTo("READY");
        assertThat(revised.path("sourceFrames").asInt()).isEqualTo(240);
        assertThat(revised.at("/source/sha256").asText()).isNotEqualTo(source.sha256());
        var view = json.object(inbox.list(scope(director), v, 1, 1)).at("/takes/0/repair");
        assertThat(view.at("/original/sha256").asText()).isEqualTo(source.sha256());
        assertThat(view.at("/edits/1/deflickerFrames").intValue()).isEqualTo(5);
        var changes = new ArrayList<Change>();
        for (var shot : scene.shots()) {
            var part = new Part(mapping, map.at("/regionIds/" + changes.size()).asText(), 1);
            changes.add(new Change(shot.shot(), 0, List.of(part), "KEEP_CONTIGUOUS"));
        }
        // 退回绑定第三镜原片帧。分页、重新分段和另送新版都不能改变意见指向。
        var third = changes.getLast();
        var selected = json.object(selections.select(scope(director), new Selection(List.of(third))));
        var origin = selected.at("/selections/0/id").asText();
        selections.review(scope(director), new Review(new Version(origin, 1), "SUBMIT", "送审", null, 0));
        var pending = new Version(origin, 2);
        for (var invalid : List.of(new FrameAnchor(1, 143), new FrameAnchor(1, 216), new FrameAnchor(2, 160))) {
            assertThatThrownBy(() -> selections.review(scope(director), new Review(pending, "RETURN", "越界", invalid, 1)))
                    .isInstanceOf(BusinessException.class);
        }
        var anchor = new FrameAnchor(1, 160);
        assertThatThrownBy(() -> selections.review(scope(director), new Review(pending, "APPROVE", "通过", anchor, 1)))
                .isInstanceOf(BusinessException.class);
        var decision = new Review(pending, "RETURN", "复核转身", anchor, 1);
        var key = scope(director);
        var returned = json.object(selections.review(key, decision));
        assertThat(json.object(selections.review(key, decision))).isEqualTo(returned);
        changes.set(2, new Change(third.shot(), 1, third.parts(), third.audioPolicy()));
        var drafts = json.object(selections.select(scope(director), new Selection(changes)));
        selections.cuts(scope(director), id, cuts);
        var preview = json.object(selections.preview(scope(director), origin, 1));
        assertThat(preview.at("/region/inFrame").asInt()).isEqualTo(144);
        assertThat(preview.at("/media/source/sha256").asText()).isEqualTo(source.sha256());
        var desk = json.object(inbox.list(scope(director), v, 2, 1));
        assertThat(desk.required("takes").size()).isZero();
        var note = desk.required("selections").findValue("feedback");
        assertThat(note.required("reason").asText()).isEqualTo("复核转身");
        assertThat(note.required("takeId").asText()).isEqualTo(id);
        assertThat(note.at("/anchor/frame").asInt()).isEqualTo(160);
        assertThat(note.required("pts")).isEqualTo(preview.at("/media/index/pts/160"));
        var another = account();
        assertThatThrownBy(() -> selections.preview(scope(another), origin, 1)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> inbox.mapping(scope(director), candidate.required("takeId").asText(), mapping.id()))
                .isInstanceOf(BusinessException.class);
        assertThat(json.object(inbox.mapping(scope(director), id, mapping.id())).at("/body/regionIds/0").asText())
                .isEqualTo(regionId);
        var artist = account();
        members.insert(ProjectMember.builder().projectId(project).userId(artist.userId()).role(3).build());
        var clips = new ArrayList<Clip>();
        for (var item : drafts.path("selections")) {
            var selectionId = item.path("id").asText();
            int version = clips.size() == 2 ? 2 : 0;
            var submitter = version == 2 ? director : artist;
            selections.review(scope(submitter), new Review(new Version(selectionId, 1), "SUBMIT",
                    version == 2 ? "已调整转身" : "送审", null, version));
            var approve = new Review(new Version(selectionId, 2), "APPROVE", "通过", null, version + 1);
            assertThatThrownBy(() -> selections.review(scope(artist), approve)).isInstanceOf(BusinessException.class);
            selections.review(scope(director), approve);
            selections.review(scope(director), new Review(new Version(selectionId, 3), "LOCK", "定稿", null, version + 2));
            clips.add(new Clip(clips.size() + 1, new Version(selectionId, 4), 1,
                    changes.get(clips.size()).parts().getFirst().regionId()));
        }
        assertThatThrownBy(() -> repairs.repair(scope(director), id, new TakeRepairs.Request(mapping, List.of(filtered))))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> repairs.repair(scope(director), id, patch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("解锁");
        // 旧合成不得先创建作业再等执行器发现选片锁。新版仍可读取同一批锁定版本生成签署清单。
        assertThatThrownBy(() -> legacyCompose.submitCompose(scene.episode().number(), scene.episode().version(),
                id(), ResourceCommandContext.user(director, null), false)).hasMessageContaining("已锁定");
        var locked = changes.getFirst();
        var open = json.object(Map.of("projectId", String.valueOf(project), "sceneId", ref.id(),
                "shotId", locked.shot().id(), "requestId", id(), "expectedVersion", locked.shot().version(),
                "baseId", source.mediaId(), "baseVersion", source.mediaVersion(), "work", Map.of("start", 0, "end", 24),
                "cuts", List.of()));
        assertThatThrownBy(() -> legacyRetakes.execute(RetakeOperation.OPEN, open, director)).hasMessageContaining("已锁定");
        var batch = new StoryboardBatchPatchCommand(id(), boards.project(project, director).path("id").longValue(),
                List.of(new StoryboardBatchPatchCommand.Entry(SHOT, locked.shot().number(), locked.shot().version(),
                        json.object(Map.of("remark", "修改旧分镜")))));
        assertThatThrownBy(() -> business.execute(batch, ResourceCommandContext.user(director, null)))
                .hasMessageContaining("已锁定");
        var replace = new Change(locked.shot(), 1, locked.parts(), locked.audioPolicy());
        assertThatThrownBy(() -> selections.select(scope(director), new Selection(List.of(replace))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("解锁");

        var timeline = new Timeline(scene.episode(), 0, clips, List.of(), List.of(), "H264_720P_48K", null, null, 1);
        // 试播与签署共用连续原声。重复试播不能占用下一版，也不能拆成三次播放。
        var playback = json.object(timelines.preview(scope(director), timeline));
        assertThat(playback.path("spans").size()).isOne();
        assertThat(playback.at("/spans/0/audioOut").longValue()).isEqualTo(432000);
        assertThat(playback.at("/spans/0/keepAudio").asBoolean()).isTrue();
        var saved = json.object(timelines.save(scope(director), timeline));
        assertThat(saved.path("manifestDigest")).isEqualTo(playback.get("digest"));
        assertThatThrownBy(() -> timelines.preview(scope(director), timeline)).hasMessageContaining("已更新");
        var version = new Version(saved.at("/timeline/id").asText(), 1);
        var digest = saved.get("manifestDigest").asText();
        var export = new Export(version, digest, "MASTER");
        assertThatThrownBy(() -> timelines.export(scope(director), export)).isInstanceOf(BusinessException.class);
        timelines.sign(scope(director), new Signoff(version, digest, "APPROVE", "审定"));
        var delivery = json.object(timelines.export(scope(director), export));
        var render = awaitClaim();
        worker.process(render);
        var result = json.object(inbox.list(scope(director), v, 1, 1));
        assertThat(result.at("/exports/0/state").asText()).isEqualTo("READY");
        assertThat(result.at("/exports/0/body/manifest/spans").size()).isOne();
        var editTicket = new DeliverySnapshotService.Ticket(saved.at("/deliverySnapshot/deliverySnapshotId").asLong(),
                saved.at("/deliverySnapshot/snapshotDigest").asText());
        long episodeId = Long.parseLong(scene.episode().id());
        var output = result.at("/exports/0/output/mediaId").asText();
        assertThat(output).isNotBlank();
        assertThatThrownBy(() -> snapshots.publish(project, episodeId, editTicket, digest, output))
                .extracting("code", "errorCode").containsExactly(409, "DELIVERY_QC_BLOCKED");
        assertThat(snapshots.inspect(project, episodeId, editTicket.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");
        String hash = result.at("/exports/0/output/sha256").asText();
        String exportId = delivery.get("id").asText();
        assertThatThrownBy(() -> timelines.accept(scope(director), exportId,
                new Accept(2, source.sha256(), digest, "ACCEPT", "旧片"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> timelines.accept(scope(director), exportId,
                new Accept(2, hash, source.sha256(), "ACCEPT", "旧清单"))).isInstanceOf(BusinessException.class);
        var accepted = timelines.accept(scope(director), exportId, new Accept(2, hash, digest, "ACCEPT", "验收通过"));
        assertThat(json.object(accepted).get("state").asText()).isEqualTo("ACCEPTED");
        // 试点按首次送审计数，并锁定已签收的母版摘要，不能把制片核对报告开放给普通成员。
        var report = json.object(trial.report(scope(director), scene.episode())).path("report");
        assertThat(report.at("/delivered/outputDigest").asText()).isEqualTo(hash);
        assertThat(report.path("firstReviews").size()).isEqualTo(3);
        // 第三镜首版被退回，重送后通过不能计作首轮通过。
        assertThat(report.path("firstPassed").asInt()).isEqualTo(2);
        assertThat(report.path("pending").asInt()).isZero();
        assertThatThrownBy(() -> trial.report(scope(artist), scene.episode())).isInstanceOf(BusinessException.class);
        // 导出剪辑清单后翻页仍应能查回母版的签收人和意见。
        timelines.export(scope(director), new Export(version, digest, "EDL"));
        worker.process(awaitClaim());
        var latest = json.object(inbox.history(scope(artist), scene.episode(), "EXPORT", 3));
        assertThat(latest.at("/items/0/state").asText()).isEqualTo("READY");
        assertThat(latest.at("/items/0/body/request/format").asText()).isEqualTo("EDL");
        var reviewed = json.object(inbox.history(scope(artist), scene.episode(), "EXPORT", 2));
        assertThat(reviewed.at("/items/0/decision/reason").asText()).isEqualTo("验收通过");
        assertThat(reviewed.at("/items/0/decision/actorId").asText()).isEqualTo(String.valueOf(director.userId()));
        assertThat(result.at("/timelines/0/decision/reason").asText()).isEqualTo("审定");
        // 三个锁定镜头共享九秒原片，声音交付不得为每个镜头重复整条原声。
        timelines.export(scope(director), new Export(version, digest, "WAV_ORIGINAL"));
        worker.process(awaitClaim());
        var audioOnly = json.object(inbox.list(scope(director), v, 1, 1)).at("/exports/0");
        assertThat(audioOnly.path("state").asText()).isEqualTo("READY");
        var originalAudio = files.resolve("original.wav");
        reader.copy(audioOnly.at("/output/mediaId").asText(), director, originalAudio, 2 * 1024 * 1024);
        var mono = files.resolve("original.pcm");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-i", originalAudio.toString(), "-ac", "1",
                "-f", "s16le", mono.toString()).inheritIO().start().waitFor()).isZero();
        assertThat(Files.size(mono)).isEqualTo(9L * 48000 * 2);
        assertThat(level(ByteBuffer.wrap(Files.readAllBytes(mono)).order(ByteOrder.LITTLE_ENDIAN), 143900)).isPositive();
        // 只解锁第一镜，再把第二镜画面改绑给第一镜。即使换了分段表也须保留原区间锁。
        selections.review(scope(director), new Review(clips.getFirst().selection(), "UNLOCK", "调整开头", null, 3));
        var remapped = json.object(selections.cuts(scope(director), id, new Cuts(rev, source, 240, 24, 1,
                List.of(new Region(1, 0, 240, List.of(locked.shot().id()), null)), List.of())));
        var newMap = new Version(remapped.at("/cutMap/id").asText(), 1);
        var newRegion = remapped.at("/regionIds/0").asText();
        var overlap = new TakeRepairs.Replace(newRegion, 71, 73, source, 0, null, null, null);
        assertThatThrownBy(() -> repairs.repair(scope(director), id, new TakeRepairs.Request(newMap, List.of(overlap))))
                .hasMessageContaining("区间重叠");
        var adjacent = new TakeRepairs.Replace(newRegion, 48, 72, source, 0, null, null, null);
        var queued = json.object(repairs.repair(scope(director), id, new TakeRepairs.Request(newMap, List.of(adjacent))));
        selections.review(scope(director), new Review(new Version(clips.getFirst().selection().id(), 5),
                "LOCK", "重新定稿", null, 3));
        worker.process(awaitClaim());
        assertThat(json.object(inbox.detail(scope(director), queued.required("takeId").asText())).path("state").asText())
                .isEqualTo("FAILED");
        assertThatThrownBy(() -> records.reconcile(scope(director), null)).hasMessageContaining("暂停");
        var state = json.object(access.permissions(scope(director)));
        var installed = new HashMap<String, String>();
        state.required("releases").properties().forEach(item -> installed.put(item.getKey(), item.getValue().asText()));
        access.install(scope(director), new Install(state.required("epoch").asInt(), "FROZEN", installed));
        assertThatThrownBy(() -> records.reconcile(scope(artist), null)).isInstanceOf(BusinessException.class);
        var audit = json.object(records.reconcile(scope(director), null));
        assertThat(audit.required("hasMore").asBoolean()).isTrue();
        assertThat(audit.required("items").size()).isEqualTo(20);
        assertThat(audit.toString()).doesNotContain("验收通过", "复核转身", "grantId");
        var rest = json.object(records.reconcile(scope(director), audit.required("cursor").asText()));
        assertThat(rest.required("items")).isNotEmpty();
        // 签收母版必须进入恢复端的实体文件检查，不能只有已签收状态。
        var acceptedRow = Stream.concat(audit.required("items").valueStream(), rest.required("items").valueStream())
                .filter(row -> row.required("id").asText().equals(exportId)).findFirst().orElseThrow();
        assertThat(acceptedRow.at("/media/0/sha256").asText()).isEqualTo(hash);
        assertThat(acceptedRow.at("/media/0/mediaId")).isEqualTo(result.at("/exports/0/output/mediaId"));
    }

    @Autowired DeviceGroups groups;
    @Autowired MediaJobMapper mediaJobs;
    @Autowired ComfyUiTestRunMapper trialRuns;

    // 试跑和正式任务共用物理设备。未知提交即使本地许可释放也不得放行同卡的新请求。
    @Test
    @Transactional
    void trialOccupiesAllEndpointsOnTheSameDevice() {
        var job = new MediaJobEntity();
        job.setId(id());
        job.setKind("COMFY_WORKFLOW_TEST");
        job.setActorUserId(account().userId());
        job.setRequestId(id());
        job.setContextJson("{}");
        job.setInputJson("{}");
        job.setCheckpointJson("{}");
        job.setRequestHash("a".repeat(64));
        job.setDeadlineAt(now().plusMinutes(5));
        job.setStatus("RUNNING");
        mediaJobs.insert(job);
        var trial = ComfyUiTestRunEntity.builder().apiConfigId(11L).workflowId(3L).versionId(4L).jobId(job.getId())
                .apiConfigHash("b".repeat(64)).workflowHash("c".repeat(64)).permitHeld(true).build();
        trialRuns.insert(trial);
        assertThat(groups.occupied(12)).isTrue();
        assertThat(groups.occupied(13)).isFalse();
        trial.setPermitHeld(false);
        trialRuns.updateById(trial);
        job.setStatus("UNKNOWN_SUBMISSION");
        mediaJobs.updateById(job);
        assertThat(groups.occupied(12)).isTrue();
        var board = json.object(groups.board("gpu-a", 1));
        var task = board.at("/jobs/0");
        assertThat(task.path("jobId").textValue()).isEqualTo(job.getId());
        assertThat(task.path("state").textValue()).isEqualTo("UNKNOWN_SUBMISSION");
        long admin = account().userId();
        var hold = new DeviceGroups.Decision("gpu-a", id(), board.get("version").asText(), true, "外部算图");
        var event = json.object(groups.decide(admin, hold));
        assertThat(json.object(groups.decide(admin, hold))).isEqualTo(event);
        var confirm = new DeviceGroups.Evidence("gpu-a", "COMFY_TEST", job.getId(), id(),
                task.get("revision").longValue(), job.getId(), null, "已核对试跑进程退出");
        var receipt = groups.confirm(admin, confirm);
        assertThat(groups.confirm(admin, confirm)).isEqualTo(receipt);
        assertThat(groups.occupied(12)).isTrue();
        assertThat(mediaJobs.selectById(job.getId()).getStatus()).isEqualTo("UNKNOWN_SUBMISSION");
        groups.decide(admin, new DeviceGroups.Decision("gpu-a", id(), event.required("version").asText(), false, "外部任务结束"));
        assertThat(groups.occupied(12)).isFalse();
        job.setRevision(task.get("revision").longValue() + 1);
        mediaJobs.updateById(job);
        assertThat(groups.occupied(12)).isTrue();
    }

    // 退回按镜头连续计数，断网重放不重复计数，旧发单授权不得越过暂停或在放行后恢复。
    @Test
    void assignmentAndFiveReturns() throws Exception {
        var ref = setupScene();
        activateAll();
        var scene = scenes.snapshot(scope(director), new Version(ref.id(), ref.version()));
        var artist = account();
        var outsider = account();
        members.insert(ProjectMember.builder().projectId(project).userId(artist.userId()).role(3).build());
        var file = files.resolve("returns.png");
        ImageIO.write(new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        var source = Source.from(media.result(file, "返修.png", "image/png", id(), project,
                ResourceCommandContext.user(director, null)));
        var still = new Still(source, null, 100, 72, null);
        var simulation = new SimulatedH3(production, scenes, inbox, workflow, reviews, repairs, agents);
        var plan = json.object(simulation.plan(scope(director), scene, source));
        var preview = new Preview(new Version(plan.at("/plan/id").asText(), 1), plan.required("snapshotDigest").asText(),
                plan.required("previewReceipt").asText(), 1, true, null);
        var grant = json.object(simulation.plans().confirm(scope(director), preview));
        var submit = new Submit(preview.plan(), preview.snapshotDigest(), grant.required("grantId").asText());
        var shot = scene.shots().getFirst().shot();
        int version = 0;
        for (int i = 0; i < 5; i++) {
            var draft = json.object(selections.still(scope(director), new StillSelection(shot, i, still)));
            var id = draft.at("/selections/0/id").asText();
            var target = new Version(id, 1);
            if (i == 0) {
                var invalid = new StageAction(target, 0, "ASSIGN", new Assignment(String.valueOf(outsider.userId()),
                        String.valueOf(director.userId())), "外部账号");
                assertThatThrownBy(() -> stages.manage(scope(director), invalid)).isInstanceOf(BusinessException.class);
                var assignment = new StageAction(target, 0, "ASSIGN", new Assignment(String.valueOf(artist.userId()),
                        String.valueOf(director.userId())), "交给美术修改");
                stages.manage(scope(director), assignment);
                assertThatThrownBy(() -> stages.manage(scope(director), assignment)).isInstanceOf(BusinessException.class);
                version++;
            }
            var review = new Review(target, "SUBMIT", "调整第 " + (i + 1) + " 版", null, version++);
            assertThatThrownBy(() -> selections.review(scope(director), review)).isInstanceOf(BusinessException.class);
            selections.review(scope(artist), review);
            var decision = new Review(new Version(id, 2), "RETURN", "核对视线", null, version++);
            var request = scope(director);
            var result = selections.review(request, decision);
            assertThat(selections.review(request, decision)).isEqualTo(result);
            assertThatThrownBy(() -> selections.review(scope(director), decision)).isInstanceOf(BusinessException.class);
            if (i == 2) {
                var other = json.object(selections.still(scope(director),
                        new StillSelection(scene.shots().getLast().shot(), 0, still))).at("/selections/0/id").asText();
                selections.review(scope(director), new Review(new Version(other, 1), "SUBMIT", "送审", null, 0));
                selections.review(scope(director), new Review(new Version(other, 2), "RETURN", "构图", null, 1));
            }
        }
        var draft = json.object(selections.still(scope(artist), new StillSelection(shot, 5, still)));
        var target = new Version(draft.at("/selections/0/id").asText(), 1);
        var paused = new Review(target, "SUBMIT", "调整视线", null, version);
        assertThatThrownBy(() -> selections.review(scope(artist), paused)).hasMessageContaining("五次");
        assertThatThrownBy(() -> simulation.plan(scope(director), scene, source)).hasMessageContaining("暂停");
        assertThatThrownBy(() -> simulation.plans().submit(scope(director), submit)).hasMessageContaining("暂停");
        var release = new StageAction(target, version, "RELEASE", null, "已核对角色参考图");
        assertThatThrownBy(() -> stages.manage(scope(artist), release)).isInstanceOf(BusinessException.class);
        stages.manage(scope(director), release);
        assertThatThrownBy(() -> simulation.plans().submit(scope(director), submit)).hasMessageContaining("预检");
        assertThat(simulation.submissions()).isZero();
        for (int i = 0; i < 10; i++) {
            simulation.plan(scope(director), scene, source);
        }
        var history = json.object(inbox.list(scope(director), scene.scene(), 1, 1));
        assertThat(history.path("planHasMore").asBoolean()).isTrue();
        assertThat(history.path("hasMore").asBoolean()).isFalse();
        var earlier = json.object(inbox.list(scope(director), scene.scene(), 1, 2));
        assertThat(earlier.at("/plans/0/id").asText()).isEqualTo(preview.plan().id());
        assertThat(earlier.path("planHasMore").asBoolean()).isFalse();
        assertThatThrownBy(() -> selections.review(scope(artist), paused)).hasMessageContaining("更新");
        selections.review(scope(artist), new Review(target, "SUBMIT", "按新参考图调整", null, version + 1));
        selections.review(scope(director), new Review(new Version(target.id(), 2), "RETURN", "再调构图", null, version + 2));
        var log = json.object(stages.history(scope(artist), target.id(), Integer.MAX_VALUE));
        assertThat(log.at("/items/0/returns").asInt()).isOne();
        assertThat(log.at("/items/0/cycle").asInt()).isEqualTo(2);
        assertThat(log.at("/items/1/action").asText()).isEqualTo("REPLY");
        assertThat(log.at("/items/2/reason").asText()).isEqualTo("已核对角色参考图");
        assertThat(log.at("/items/3/returns").asInt()).isEqualTo(5);
        assertThatThrownBy(() -> stages.history(scope(outsider), target.id(), Integer.MAX_VALUE))
                .isInstanceOf(BusinessException.class);
    }

    // 模拟生成受理端第一次失败。事务回滚后可以重试原授权，跨请求号重复确认或重复消费必须失败。
    @Test
    void singleUseConfirmation() throws Exception {
        var ref = setupScene();
        var v = new Version(ref.id(), ref.version());
        activateAll();
        var file = files.resolve("ref.png");
        ImageIO.write(new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        var source = Source.from(media.result(file, "场景.png", "image/png", id(), project,
                ResourceCommandContext.user(director, null)));
        var simulation = new SimulatedH3(production, scenes, inbox, workflow, reviews, repairs, agents);
        var scene = scenes.snapshot(scope(director), v);
        simulation.rejectNext();
        var result = json.object(simulation.plan(scope(director), scene, source));
        var subject = new Version(result.at("/plan/id").asText(), 1);
        var preview = new Preview(subject, result.get("snapshotDigest").asText(),
                result.get("previewReceipt").asText(), 1, true, null);
        var service = simulation.plans();
        var colleague = account();
        members.insert(ProjectMember.builder().projectId(project).userId(colleague.userId()).role(3).build());
        assertThatThrownBy(() -> service.confirm(scope(colleague), preview)).isInstanceOf(BusinessException.class);
        var key = scope(director);
        var grant = json.object(service.confirm(key, preview));
        assertThat(json.object(service.confirm(key, preview))).isEqualTo(grant);
        assertThatThrownBy(() -> service.confirm(scope(director), preview)).isInstanceOf(BusinessException.class);
        var request = new Submit(subject, preview.snapshotDigest(), grant.get("grantId").asText());
        var submitKey = scope(director);
        assertThatThrownBy(() -> service.submit(submitKey, request)).isInstanceOf(IllegalStateException.class)
                .hasMessage("模拟受理失败");
        var accepted = json.object(service.submit(submitKey, request));
        assertThat(simulation.requestId()).isEqualTo("production:" + subject.id());
        assertThat(accepted.required("submissionId").asText()).isNotBlank();
        assertThat(json.object(service.submit(submitKey, request))).isEqualTo(accepted);
        assertThatThrownBy(() -> service.submit(scope(director), request)).isInstanceOf(BusinessException.class);
        assertThat(simulation.submissions()).isEqualTo(2);
        assertThat(json.object(inbox.list(scope(director), v, 1, 1)).get("takes").size()).isOne();
        // 模拟提交没有上游回片，收尾后不能再被原片分析器领取。
        var waiting = awaitClaim();
        assertThat(waiting.getId()).isEqualTo(accepted.get("takeId").asText());
        queue.fail(waiting);
        var retry = new Version(waiting.getId(), 2);
        assertThatThrownBy(() -> service.retryAnalysis(scope(colleague), retry)).isInstanceOf(BusinessException.class);
        var resumed = json.object(service.retryAnalysis(scope(director), retry));
        assertThat(resumed.required("submissionId")).isEqualTo(accepted.required("submissionId"));
        assertThat(simulation.submissions()).isEqualTo(2);
        queue.fail(awaitClaim());
        assertThat(queue.claim()).isNull();
    }

    @MockitoSpyBean GenerationJobRepository remote;
    @MockitoBean RemoteGenerationWorker remoteWorker;
    @Autowired RemoteGenerationJobMapper generationRows;
    @Autowired VideoTaskMapper taskRows;
    @Autowired VideoItemMapper itemRows;
    @Autowired GenerationAttemptRepository attempts;
    @Autowired GenerationJobLifecycle lifecycle;
    @Autowired GenerationJobCommands jobCommands;
    @Autowired GenerationSubmissionService generationService;

    // 手动驱动真实领取和回执，断线、取消及转存失败都只恢复同一个执行和提交意图。
    @Test
    void reconcileOriginalReceipt() throws Exception {
        var ref = setupScene();
        var releases = activateAll();
        var scene = scenes.snapshot(scope(director), new Version(ref.id(), ref.version()));
        var frame = files.resolve("receipt.png");
        ImageIO.write(new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB), "png", frame.toFile());
        var context = ResourceCommandContext.user(director, null);
        var image = Source.from(media.result(frame, "场景.png", "image/png", id(), project, context));
        var h3 = new SimulatedH3(production, scenes, inbox, workflow, reviews, repairs, agents);
        var submit = authorize(h3.plans(), h3.plan(scope(director), scene, image));
        var accepted = json.object(h3.plans().submit(scope(director), submit));
        String take = accepted.required("takeId").asText();
        String submission = accepted.required("submissionId").asText();
        var task = VideoTask.builder().taskId(accepted.required("publicTaskId").asText())
                .userId(director.userId()).projectId(project).status(0).count(1).successCount(0)
                .executionContextJson(json.write(GenerationExecutionIdentity.worker(context))).build();
        taskRows.insert(task);
        var item = VideoItem.builder().taskId(task.getId()).status(0).build();
        itemRows.insert(item);
        submissions.insertQueued(GenerationSubmissionEntity.builder().id(submission).requestId(h3.requestId())
                .scopeKey(json.hash(context)).requestHash(json.hash(submit)).kind("VIDEO").taskId(task.getId())
                .publicTaskId(task.getTaskId()).actorUserId(director.userId()).projectId(project)
                .contextJson(json.write(context)).modelSnapshotJson("{\"id\":7}").apiConfigId(11L)
                .apiConfigHash("a".repeat(64)).build());
        String jobId = id();
        generationRows.insertQueued(RemoteGenerationJobEntity.builder().id(jobId).submissionId(submission)
                .actorUserId(director.userId()).projectId(project).itemId(item.getId()).itemIndex(0).modelId(7L)
                .inputJson(json.write(Map.of("_resultItemIds", List.of(item.getId())))).build());
        generationRows.update(Wrappers.<RemoteGenerationJobEntity>lambdaUpdate().eq(RemoteGenerationJobEntity::getId, jobId)
                .set(RemoteGenerationJobEntity::getState, "READY"));
        var first = remote.claim("first").orElseThrow().claim();
        lifecycle.start(first);
        var original = attempts.begin(first, GenerationPreparedRequest.ordinary());
        lifecycle.fail(first, "UNKNOWN_SUBMISSION", "UNKNOWN_SUBMISSION", "等待核对");
        worker.process(awaitClaim());
        var missing = json.object(inbox.detail(scope(director), take));
        assertThat(missing.required("state").asText()).isEqualTo("UNKNOWN_SUBMISSION");
        assertThat(missing.has("recovery")).isFalse();
        Boolean occupied = transaction.execute(status -> groups.occupied(12));
        assertThat(occupied).isTrue();
        var check = new RecoverTake(new Version(take, 2), remote.get(jobId).revision(), Recovery.RECHECK);
        assertThatThrownBy(() -> plans.recover(scope(director), check)).hasMessageContaining("回执");
        // 核实只解除设备占用。迟到回执仍绑定原尝试，若新任务已占用该组就不能直接拿回许可。
        long administrator = account().userId();
        var evidence = new DeviceGroups.Evidence("gpu-a", "GENERATION", jobId, id(), remote.get(jobId).revision(),
                original.id(), null, "核对原队列无执行任务");
        groups.confirm(administrator, evidence);
        assertThat(json.object(groups.board("gpu-a", 1)).at("/confirmations/0/jobId").asText()).isEqualTo(jobId);
        var hold = json.object(groups.decide(administrator, new DeviceGroups.Decision("gpu-a", id(),
                json.object(groups.board("gpu-a", 1)).path("version").textValue(), true, "同卡外部任务运行")));
        attempts.acknowledge(original.id(), GenerationProviderReceipt.accepted("only-once"));
        assertThatThrownBy(() -> plans.recover(scope(director), check)).hasMessageContaining("占用");
        groups.decide(administrator, new DeviceGroups.Decision("gpu-a", id(), hold.get("version").asText(), false,
                "已核实外部任务结束"));
        var colleague = account();
        members.insert(ProjectMember.builder().projectId(project).userId(colleague.userId()).role(3).build());
        assertThat(json.object(inbox.detail(scope(colleague), take)).has("recovery")).isFalse();
        assertThatThrownBy(() -> plans.recover(scope(colleague), check)).isInstanceOf(BusinessException.class);
        assertThat(json.object(inbox.detail(scope(director), take)).at("/recovery/action").asText()).isEqualTo("RECHECK");
        var key = scope(director);
        var resumed = json.object(plans.recover(key, check));
        assertThat(json.object(plans.recover(key, check))).isEqualTo(resumed);
        assertThatThrownBy(() -> plans.recover(scope(director), check)).isInstanceOf(BusinessException.class);
        assertThat(remote.get(jobId).permitHeld()).isTrue();
        var poll = remote.claim("second").orElseThrow().claim();
        assertThat(attempts.applyReceipt(poll).providerTaskId()).isEqualTo("only-once");
        assertThatThrownBy(() -> attempts.begin(poll, GenerationPreparedRequest.ordinary()))
                .isInstanceOf(BusinessException.class);
        var video = files.resolve("late.mp4");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=128x72:r=24:d=2",
                "-c:v", "libx264", video.toString()).inheritIO().start().waitFor()).isZero();
        var source = Source.from(media.result(video, "回片.mp4", "video/mp4", id(), project, context));
        var output = RemoteGenerationResult.Output.video(MediaReference.of(source.mediaId()), null, 2);
        plans.cancel(scope(director), take, new Cancel(resumed.required("revision").asInt(), "现场取消"));
        lifecycle.cancellationSent(poll);
        remote.remoteResult(poll, RemoteGenerationResult.success(List.of(output)));
        lifecycle.fail(poll, "CANCELLED", "GENERATION_CANCELLED", "已取消");
        worker.process(awaitClaim());
        var late = json.object(inbox.detail(scope(director), take));
        assertThat(late.required("state").asText()).isEqualTo("LATE_RESULT");
        assertThat(late.has("source")).isFalse();
        assertThat(queue.claim()).isNull();
        var revision = remote.get(jobId).revision();
        var version = new Version(take, late.required("revision").asInt());
        assertThatThrownBy(() -> plans.recover(scope(director), new RecoverTake(version, revision - 1, Recovery.RECEIVE_LATE)))
                .isInstanceOf(BusinessException.class);
        plans.recover(scope(director), new RecoverTake(version, revision, Recovery.RECEIVE_LATE));
        assertThat(remote.get(jobId).cancelSent()).isTrue();
        var transfer = remote.claim("third").orElseThrow();
        assertThat(transfer.phase()).isEqualTo("INGESTING");
        assertThat(transfer.permitHeld()).isFalse();
        lifecycle.fail(transfer.claim(), "FAILED", "STORAGE", "转存中断");
        worker.process(awaitClaim());
        var interrupted = json.object(inbox.detail(scope(director), take));
        assertThat(interrupted.required("state").asText()).isEqualTo("INGEST_FAILED");
        assertThat(interrupted.at("/recovery/action").asText()).isEqualTo("RETRY_INGEST");
        var recover = new RecoverTake(new Version(take, interrupted.required("revision").asInt()),
                interrupted.at("/recovery/jobRevision").asLong(), Recovery.RETRY_INGEST);
        plans.recover(scope(director), recover);
        var retry = remote.claim("fourth").orElseThrow();
        assertThat(retry.phase()).isEqualTo("INGESTING");
        assertThat(retry.result().outputs()).containsExactly(output);

        // 第二次转存中断后从任务中心恢复，制作台也必须接回原候选，不能再次生成或继续显示旧操作。
        lifecycle.fail(retry.claim(), "FAILED", "STORAGE", "对象存储断开");
        worker.process(awaitClaim());
        var lastFailure = json.object(inbox.detail(scope(director), take));
        var ticket = new GenerationJobCommands.Review(lastFailure.at("/recovery/jobRevision").asLong(),
                GenerationJobCommands.Action.RETRY_INGEST, "存储已恢复");
        jobCommands.review(jobId, ticket, director);
        assertThat(json.object(inbox.detail(scope(director), take)).has("recovery")).isFalse();
        var finish = remote.claim("fifth").orElseThrow();
        assertThat(finish.phase()).isEqualTo("INGESTING");
        assertThat(finish.result().outputs()).containsExactly(output);
        try (var lease = GenerationLeaseScope.enter(finish.claim())) {
            lifecycle.succeed(finish.claim(), finish.result().outputs());
        }
        // 已经恢复的回片在暂停后仍须交回原候选。不能通过切换比对模式开放旧入口写权限。
        access.install(scope(director), new Install(1, "FROZEN", releases));
        assertThatThrownBy(() -> access.install(scope(director), new Install(2, "SHADOW_READ", releases)))
                .hasMessageContaining("已有制作或审核记录");
        var woken = Awaitility.await().atMost(15, TimeUnit.SECONDS).until(queue::claim, Objects::nonNull);
        assertThat(woken.getId()).isEqualTo(take);
        worker.process(woken);
        var received = json.object(inbox.detail(scope(director), take));
        assertThat(received.required("state").asText()).isEqualTo("READY");
        assertThat(received.at("/source/sha256").asText()).isEqualTo(source.sha256());
        assertThat(received.required("sourceFrames").asInt()).isEqualTo(48);
        assertThat(remote.jobs(submission)).hasSize(1);
        assertThat(attempts.forJob(jobId)).singleElement().satisfies(a -> assertThat(a.id()).isEqualTo(original.id()));
        assertThat(h3.submissions()).isOne();
        assertThat(queue.claim()).isNull();

        // 暂停后仍能从制作核对中追溯每种恢复。相同请求的重放不能多出一笔记录。
        var history = new ArrayList<String>();
        String cursor = null;
        do {
            var audit = json.object(records.reconcile(scope(director), cursor));
            for (var entry : audit.required("items")) {
                if (entry.required("kind").asText().equals("TAKE_RECOVERY")) {
                    history.add(entry.required("state").asText());
                    assertThat(entry.required("inFlight").asBoolean()).isFalse();
                    assertThat(entry.required("sha256").asText()).matches("[0-9a-f]{64}");
                }
            }
            cursor = audit.required("hasMore").asBoolean() ? audit.required("cursor").asText() : null;
        } while (cursor != null);
        assertThat(history).containsExactlyInAnyOrder("UNKNOWN_SUBMISSION", "LATE_RESULT", "INGEST_FAILED");
    }

    @Autowired MediaIndex mediaIndex;

    // 两份 VFR 原片的展示时间戳完全相同，仅末帧时长相差 1 ms。按平均帧率或前一帧推算会误判短尾。
    @Test
    void measuresTheLastVideoPacketWithoutAddingAnExtraFrame() throws Exception {
        for (int duration : List.of(109, 110)) {
            var file = files.resolve("tail-" + duration + ".mp4");
            var source = "color=s=96x54:r=25:d=0.2,geq=lum='if(lt(N,2),16,170)':cb=128:cr=128";
            var timestamps = "settb=1/1000,setpts='if(eq(N,0),0,if(eq(N,1),120,if(eq(N,2),350,if(eq(N,3),430,590))))'";
            assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i", source,
                    "-vf", timestamps, "-fps_mode", "passthrough", "-enc_time_base:v", "1:1000",
                    "-c:v", "libx264", "-bf", "0", "-bsf:v", "setts=duration=" + duration,
                    "-video_track_timescale", "1000", file.toString()).inheritIO().start().waitFor()).isZero();
            var measured = mediaIndex.measure(file, () -> {
            });
            assertThat(measured.pts()).containsExactly("0", "120", "350", "430", "590");
            assertThat(measured.cuts()).isEqualTo(duration == 110 ? List.of(2) : List.of());
        }
    }

    private ObjectNode previewCamera(Ref ref, int view) throws Exception {
        var request = new Open("fusion.previs", "0.9.0", ref, "scene", "edit", "locked", null, null, null);
        var opened = json.object(documents.open(scope(director), request));
        var session = bound(director, opened);
        var head = json.read(opened.required("snapshot").toString(), Snapshot.class);
        var body = draft(session, head);
        for (var position : body.required("positions")) {
            ((ObjectNode) position).putObject("staging").put("view", view).put("extras", 1);
        }
        var saved = save(session, head, body);
        var v = new Version(ref.id(), ref.version());
        var options = json.object(plans.previsOptions(scope(director), v, null));
        assertThat(options.required("items").size()).isOne();
        var link = (ObjectNode) options.at("/items/0");
        assertThat(link.required("contentDigest").asText()).isEqualTo(saved.contentDigest());
        return link;
    }

    private PlanRequest linked(PlanRequest request, ObjectNode link) {
        var input = json.object(request).set("previsRevisionId", link.required("revisionId"));
        return json.read(input.toString(), PlanRequest.class);
    }

    // 预检、授权、登记须复核最新共享版本。已经发出的回片始终指向原修订，不能换成同镜新机位。
    @Test
    void frozenCameraAfterHeadChanges() throws Exception {
        var ref = setupScene();
        var v = new Version(ref.id(), ref.version());
        var releases = activateAll();
        var key = scope(director);
        var scene = scenes.snapshot(key, v);
        var camera = previewCamera(ref, 3);
        var branch = new Branch(camera.required("documentId").asText(), 1, null, null, null, null);
        var privateDoc = json.object(documents.open(scope(director),
                new Open("fusion.previs", "0.9.0", ref, "scene", "edit", "locked", null, branch, null)));
        var personal = privateDoc.at("/snapshot/documentId").asText();
        var share = new Branch(personal, 0, camera.required("contentDigest").asText(), null, null, null);
        documents.open(scope(director), new Open("fusion.previs", "0.9.0", ref, "scene", "edit", "locked", null, share, null));
        var page = json.object(plans.previsOptions(key, v, null)).required("items");
        assertThat(page.size()).isEqualTo(2);
        assertThat(page.get(0).required("documentId").asText()).isNotEqualTo(personal);
        assertThat(json.object(plans.previsOptions(key, v, page.get(0).required("revisionId").asText()))
                .required("items")).containsExactly(camera);
        var other = account();
        assertThatThrownBy(() -> plans.previsOptions(scope(other), v, null)).isInstanceOf(BusinessException.class);

        var image = files.resolve("previs.png");
        ImageIO.write(new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB), "png", image.toFile());
        var source = Source.from(media.result(image, "站台.png", "image/png", id(), project,
                ResourceCommandContext.user(director, null)));
        var h3 = new SimulatedH3(production, scenes, inbox, workflow, reviews, repairs, agents);
        var service = h3.plans();
        assertThat(json.object(documents.summary(key, branch.documentId(), 1)).required("previsRevisionId"))
                .isEqualTo(camera.required("revisionId"));
        var request = linked(h3.request(scene, source, null), camera);
        var plan = json.object(service.plan(key, request));
        assertThat(plan.required("previs")).isEqualTo(camera);
        var first = authorize(service, plan);
        var second = authorize(service, service.plan(scope(director), request));
        var pending = service.plan(scope(director), request);
        var accepted = json.object(service.submit(scope(director), first));
        assertThat(accepted.required("previs")).isEqualTo(camera);
        var job = awaitClaim();
        assertThat(job.getId()).isEqualTo(accepted.required("takeId").asText());
        queue.fail(job);
        var opened = json.object(documents.open(scope(director),
                new Open("fusion.previs", "0.9.0", ref, "scene", "edit", "locked",
                        camera.required("documentId").asText(), null, null)));
        var session = bound(director, opened);
        var old = documents.read(session, branch.documentId(), 1);
        var body = draft(session, old);
        ((ObjectNode) body.required("positions").elements().next().required("staging")).put("view", 7);
        save(session, old, body);
        assertThatThrownBy(() -> service.plan(scope(director), request)).hasMessageContaining("共享锁时预演");
        assertThatThrownBy(() -> authorize(service, pending)).hasMessageContaining("共享锁时预演");
        assertThatThrownBy(() -> service.submit(scope(director), second)).hasMessageContaining("共享锁时预演");
        assertThat(h3.submissions()).isOne();
        assertThat(json.object(inbox.detail(scope(director), accepted.required("takeId").asText()))
                .required("previs")).isEqualTo(camera);
        access.install(scope(director), new Install(1, "FROZEN", releases));
        assertThat(json.object(records.reconcile(scope(director), null)).required("items").size()).isEqualTo(4);
    }

    private Submit authorize(ProductionPlans service, Object response) {
        var data = json.object(response);
        var plan = json.read(data.required("plan").toString(), Version.class);
        var digest = data.required("snapshotDigest").asText();
        var input = new Preview(plan, digest, data.required("previewReceipt").asText(), 1, true, null);
        var grant = json.object(service.confirm(scope(director), input));
        return new Submit(plan, digest, grant.required("grantId").asText());
    }

    // 两个原片区间独立发单。未知回执不允许重发，明确失败后重试只消费一个新授权，成功段仍能参与无损试剪。
    @Test
    void independentSegments() throws Exception {
        var ref = setupScene();
        var v = new Version(ref.id(), ref.version());
        activateAll();
        var ctx = ResourceCommandContext.user(director, null);
        var original = files.resolve("segments.mp4");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=128x72:r=24:d=9",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:d=9", "-c:v", "libx264", "-c:a", "aac",
                original.toString()).inheritIO().start().waitFor()).isZero();
        var video = Source.from(media.result(original, "三镜.mp4", "video/mp4", id(), project, ctx));
        var image = files.resolve("segments.png");
        ImageIO.write(new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB), "png", image.toFile());
        var source = Source.from(media.result(image, "参考.png", "image/png", id(), project, ctx));
        var originalCamera = previewCamera(ref, 2);
        var input = new ImportTake(v, video, originalCamera.required("revisionId").asText());
        var registered = json.object(plans.register(scope(director), input));
        var retakeCamera = previewCamera(ref, 6);
        assertThatThrownBy(() -> plans.register(scope(director), input)).hasMessageContaining("共享锁时预演");
        String takeId = registered.required("takeId").asText();
        worker.process(awaitClaim());
        var scene = scenes.snapshot(scope(director), v);
        var region = new Region(1, 0, 216, scene.shots().stream().map(item -> item.shot().id()).toList(), null);
        var cuts = new Cuts(2, video, 216, 24, 1, List.of(region), List.of());
        var mapped = json.object(selections.cuts(scope(director), takeId, cuts));
        var map = new Version(mapped.at("/cutMap/id").asText(), 1);
        String part = mapped.at("/regionIds/0").asText();
        var h3 = new SimulatedH3(production, scenes, inbox, workflow, reviews, repairs, agents);
        var service = h3.plans();
        var first = new Segment(takeId, map, part, 12, 36, null);
        var second = new Segment(takeId, map, part, 72, 96, null);
        var initial = authorize(service, service.plan(scope(director),
                linked(h3.request(scene, source, first), retakeCamera)));
        var submitted = json.object(service.submit(scope(director), initial));
        assertThat(submitted.required("reviewExpected").asBoolean()).isFalse();
        assertThat(h3.criteria()).isNull();
        var overlap = h3.request(scene, source, new Segment(takeId, map, part, 35, 42, null));
        assertThatThrownBy(() -> service.plan(scope(director), overlap)).hasMessageContaining("已有补拍");
        var next = authorize(service, service.plan(scope(director), h3.request(scene, source, second)));
        var accepted = json.object(service.submit(scope(director), next));
        var firstJob = awaitClaim();
        assertThat(firstJob.getId()).isEqualTo(submitted.required("takeId").asText());
        var bytes = mediaIndex.analyze(video.editor(), director, () -> queue.renew(firstJob));
        var measured = new ProductionInbox.Measured(video, 216, 24, 1,
                json.read(new String(bytes, StandardCharsets.UTF_8), MediaIndex.Index.class));
        queue.finish(firstJob, measured, video, "VIDEO");
        var candidate = new Version(firstJob.getId(), 2);
        assertThatThrownBy(() -> service.retrySegment(scope(director), candidate)).hasMessageContaining("失败");
        assertThatThrownBy(() -> selections.cuts(scope(director), candidate.id(), cuts)).isInstanceOf(BusinessException.class);
        var remoteJob = mock(RemoteGenerationJob.class);
        when(remoteJob.state()).thenReturn("UNKNOWN_SUBMISSION");
        doReturn(List.of(remoteJob)).when(remote).jobs(accepted.required("submissionId").asText());
        var secondJob = awaitClaim();
        worker.process(secondJob);
        assertThat(json.object(inbox.detail(scope(director), secondJob.getId())).path("state").asText())
                .isEqualTo("UNKNOWN_SUBMISSION");
        assertThatThrownBy(() -> service.retrySegment(scope(director), new Version(secondJob.getId(), 2)))
                .hasMessageContaining("失败");
        assertThatThrownBy(() -> service.plan(scope(director), h3.request(scene, source, second)))
                .hasMessageContaining("已有补拍");
        when(remoteJob.state()).thenReturn("FAILED");
        var poll = queue.claim();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        while (poll == null && System.nanoTime() < deadline) {
            Thread.sleep(200);
            poll = queue.claim();
        }
        assertThat(poll.getId()).isEqualTo(secondJob.getId());
        worker.process(poll);
        var failed = new Version(secondJob.getId(), 3);
        var retry = authorize(service, service.retrySegment(scope(director), failed));
        var key = scope(director);
        var again = json.object(service.submit(key, retry));
        assertThat(json.object(service.submit(key, retry))).isEqualTo(again);
        assertThat(again.at("/segment/retryOf/id").asText()).isEqualTo(failed.id());
        assertThatThrownBy(() -> service.retrySegment(scope(director), failed)).isInstanceOf(BusinessException.class);
        assertThat(h3.submissions()).isEqualTo(3);
        var thirdJob = awaitClaim();
        queue.finish(thirdJob, measured, video, "VIDEO");
        var result = json.object(inbox.segments(scope(director), takeId, 1)).required("items");
        assertThat(result.valueStream().toList()).extracting(row -> row.path("state").asText()).containsExactly("READY", "RETRIED", "READY");
        assertThat(json.object(inbox.list(scope(director), v, 1, 1)).get("takes").size()).isOne();
        var replacement = new TakeRepairs.Replace(part, 12, 36, video, 120, candidate, null, null);
        var wrongTarget = new TakeRepairs.Replace(part, 72, 96, video, 144, candidate, null, null);
        assertThatThrownBy(() -> repairs.repair(scope(director), takeId, new TakeRepairs.Request(map, List.of(wrongTarget))))
                .hasMessageContaining("不一致");
        assertThatThrownBy(() -> repairs.repair(scope(director), takeId, new TakeRepairs.Request(map,
                List.of(replacement, replacement)))).hasMessageContaining("重叠");
        var other = new TakeRepairs.Replace(part, 72, 96, video, 144, new Version(thirdJob.getId(), 2), null, null);
        var external = new TakeRepairs.Replace(part, 48, 56, video, 24, null, null, null);
        var filtered = new TakeRepairs.Replace(part, 60, 71, video, 60, null, 3, null);
        var patch = new TakeRepairs.Request(map, List.of(replacement, external, filtered, other));
        var output = json.object(repairs.repair(scope(director), takeId, patch)).required("takeId").asText();
        worker.process(awaitClaim());
        assertThat(json.object(inbox.detail(scope(director), output)).path("state").asText()).isEqualTo("READY");
        assertThat(json.object(inbox.detail(scope(director), takeId)).at("/source/sha256").asText()).isEqualTo(video.sha256());

        // 在试剪片上重新分段，以取用帧而非区间中点追溯补拍、手工替换和去闪烁。
        var revised = json.object(inbox.detail(scope(director), output));
        var revisedSource = json.read(revised.required("source").toString(), Source.class);
        var nextCuts = new Cuts(revised.required("revision").intValue(), revisedSource, 216, 24, 1, List.of(region), List.of());
        var saved = json.object(selections.cuts(scope(director), output, nextCuts));
        var edited = new Part(new Version(saved.at("/cutMap/id").asText(), 1), saved.at("/regionIds/0").asText(), 1);
        var shot = scene.shots().get(1).shot();
        var choice = new Change(shot, 0, List.of(edited), "KEEP_CONTIGUOUS");
        var selected = json.object(selections.select(scope(director), new Selection(List.of(choice))));
        var selection = selected.at("/selections/0/id").asText();
        previewCamera(ref, 8);
        for (int frame : List.of(11, 36, 60, 70, 96)) {
            var history = json.object(selections.previs(scope(director), selection, 1, frame));
            assertThat(history.required("kind").asText()).isEqualTo("IMPORT");
            assertThat(history.required("previs")).isEqualTo(originalCamera);
        }
        var start = json.object(selections.previs(scope(director), selection, 1, 12));
        assertThat(start.required("previs")).isEqualTo(retakeCamera);
        assertThat(start.required("kind").asText()).isEqualTo("SEGMENT");
        assertThat(start.required("shotId").asText()).isEqualTo(shot.id());
        assertThat(start.required("sourceFrame").intValue()).isEqualTo(120);
        assertThat(json.object(selections.previs(scope(director), selection, 1, 35))
                .required("sourceFrame").intValue()).isEqualTo(143);
        var manual = json.object(selections.previs(scope(director), selection, 1, 48));
        assertThat(manual.has("previs")).isFalse();
        assertThat(manual.required("kind").asText()).isEqualTo("MEDIA");
        assertThat(json.object(selections.previs(scope(director), selection, 1, 72)).has("previs")).isFalse();
        assertThatThrownBy(() -> selections.previs(scope(director), selection, 1, 216)).hasMessageContaining("选片区间");
        var outsider = account();
        assertThatThrownBy(() -> selections.previs(scope(outsider), selection, 1, 12)).isInstanceOf(BusinessException.class);
    }

    @Autowired McpProjectCredentials credentials;

    // 邀请按页面和能力隔离。建议重放不能新增写入，用户采纳不等于保存工程或审批。
    @Test
    void pageSuggestionsNeedExplicitScopeAndLiveCredentials() throws Exception {
        var scene = setupScene();
        activateAll();
        var input = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null, null, null);
        var opened = json.object(documents.open(scope(director), input));
        var session = bound(director, opened);
        var doc = opened.at("/snapshot/documentId").asText();
        var seed = documents.read(session, doc, 0);
        var shot = seed.baseRefs().get(1).id();
        var draft = draft(session, seed);
        ((ObjectNode) draft.path("positions").get(shot)).putObject("staging").put("view", 2).put("extras", 0);
        save(session, seed, draft);
        String projectId = String.valueOf(project);
        String credential = credentials.issue(projectId, director, "导演助理", "read_write", 600).credentialId();
        var restricted = new StudioAgents.Invite(credential, shot, 1, 2, null);
        String onlyCamera = json.object(agents.invite(key(session), doc, restricted)).required("pageId").asText();
        var staging = new StudioAgents.Camera(7, 3, "TURN", "WARM");
        assertThatThrownBy(() -> agents.suggest(scope(director), credential, onlyCamera, 1, staging))
                .isInstanceOf(BusinessException.class);
        agents.close(key(session), onlyCamera, false);
        var allowed = new StudioAgents.Invite(credential, shot, 1, 2, "STAGING");
        var page = json.object(agents.invite(key(session), doc, allowed));
        String target = page.required("pageId").asText();
        var key = scope(director);
        var suggestion = agents.suggest(key, credential, target, 1, staging);
        assertThat(agents.suggest(key, credential, target, 1, staging)).isEqualTo(suggestion);
        assertThatThrownBy(() -> agents.suggest(scope(director), credential, target, 1, staging))
                .hasMessageContaining("已使用");
        assertThat(json.object(agents.heartbeat(session, target)).at("/suggestedStaging/extras").asInt()).isEqualTo(3);
        agents.close(key(session), target, true);
        assertThat(editorRows.selectById(doc).getHeadRev()).isEqualTo(1);
        var revoked = json.object(agents.invite(key(session), doc, allowed)).required("pageId").asText();
        agents.suggest(scope(director), credential, revoked, 1, staging);
        credentials.revoke(projectId, credential, director);
        assertThatThrownBy(() -> agents.close(key(session), revoked, true)).isInstanceOf(BusinessException.class);
        agents.close(key(session), revoked, false);
    }

    // 委托必须由发起人在主站确认，绑定确切凭证、版本、摘要和一次预算。冻结后保留受理记录和原任务对账。
    @Test
    void scopedExecutionAndRevocation() throws Exception {
        var scene = setupScene();
        var releases = activateAll();
        var projectId = Long.toString(project);
        String agent = credentials.issue(projectId, director, "制片", "read_write", 600).credentialId();
        String second = credentials.issue(projectId, director, "剪辑", "read_write", 600).credentialId();
        String readerId = credentials.issue(projectId, director, "只读", "read", 600).credentialId();
        var v = new Version(scene.id(), scene.version());
        var snapshot = scenes.snapshot(scope(director), v);
        var file = files.resolve("delegate.png");
        ImageIO.write(new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        var source = Source.from(media.result(file, "场景.png", "image/png", id(), project,
                ResourceCommandContext.user(director, null)));
        var h3 = new SimulatedH3(production, scenes, inbox, workflow, reviews, repairs, agents);
        var service = h3.plans();
        // 审查模型在预检后变更必须重新确认。最终提交只使用用户挑选并冻结的审查模型。
        var model = new GenerationContentReview.Model(22, "隔离审查", "pinned");
        doReturn(model).when(reviewModels).freeze(22, GenerationKind.VIDEO);
        var planData = json.object(h3.request(snapshot, source, null)).put("reviewModelId", "22");
        var reviewed = json.read(planData.toString(), PlanRequest.class);
        var preview = json.object(service.plan(scope(director), reviewed));
        var plan = new Version(preview.at("/plan/id").asText(), 1);
        String digest = preview.required("snapshotDigest").asText();
        String receipt = preview.required("previewReceipt").asText();
        assertThatThrownBy(() -> service.execute(scope(director), plan, digest, agent)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.confirm(scope(director), new Preview(plan, digest, receipt, 1, true, readerId)))
                .isInstanceOf(BusinessException.class);
        doReturn(new GenerationContentReview.Model(22, "隔离审查", "changed"))
                .when(reviewModels).freeze(22, GenerationKind.VIDEO);
        assertThatThrownBy(() -> service.confirm(scope(director), new Preview(plan, digest, receipt, 1, true, agent)))
                .hasMessageContaining("重新预检");
        doReturn(model).when(reviewModels).freeze(22, GenerationKind.VIDEO);
        var approval = json.object(service.confirm(scope(director), new Preview(plan, digest, receipt, 1, true, agent)));
        assertThat(approval.has("grantId")).isFalse();
        assertThatThrownBy(() -> service.execute(scope(director), plan, digest, second)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.execute(scope(director), plan, "a".repeat(64), agent)).isInstanceOf(BusinessException.class);
        service.revoke(scope(director), plan);
        assertThat(service.status(scope(director), plan.id())).isEqualTo(Map.of("state", "REVOKED"));
        assertThatThrownBy(() -> service.execute(scope(director), plan, digest, agent)).isInstanceOf(BusinessException.class);
        assertThat(h3.submissions()).isZero();
        var fresh = json.object(service.plan(scope(director), reviewed));
        var current = new Version(fresh.at("/plan/id").asText(), 2);
        var approved = new Preview(current, digest, fresh.required("previewReceipt").asText(), 1, true, agent);
        service.confirm(scope(director), approved);
        var request = scope(director);
        var output = json.object(service.execute(request, current, digest, agent));
        assertThat(json.object(service.execute(request, current, digest, agent))).isEqualTo(output);
        assertThatThrownBy(() -> service.execute(scope(director), current, digest, agent)).isInstanceOf(BusinessException.class);
        assertThat(h3.submissions()).isOne();
        assertThat(service.status(scope(director), current.id())).isEqualTo(Map.of("state", "CONSUMED"));
        assertThat(output.required("reviewExpected").asBoolean()).isTrue();
        assertThat(h3.criteria().model()).isEqualTo(model);
        assertThat(h3.criteria().target()).isEqualTo(GenerationContentReview.Target.TAKE);
        assertThat(h3.criteria().context().path("计划镜头毫秒区间").size()).isEqualTo(3);
        credentials.revoke(projectId, agent, director);
        assertThatThrownBy(() -> service.execute(request, current, digest, agent)).isInstanceOf(BusinessException.class);
        access.install(scope(director), new Install(1, "FROZEN", releases));
        var job = mock(RemoteGenerationJob.class);
        when(job.state()).thenReturn("CANCELLED");
        doReturn(List.of(job)).when(remote).jobs(output.required("submissionId").asText());
        worker.process(awaitClaim());
        var candidate = json.object(inbox.detail(scope(director), output.required("takeId").asText()));
        assertThat(candidate.required("state").asText()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> h3.plan(scope(director), snapshot, source)).isInstanceOf(BusinessException.class);
    }

    @Autowired PrevisContinuity continuity;
    @Autowired PrevisShares shares;

    // 接镜只读相邻主工程边界，个人分支修改不能泄露或影响其他场次。视频附件按解码结果校验原镜时长及轨道。
    @Test
    void continuityAndMotionAttachments() throws Exception {
        var scene = setupScene();
        activateAll();
        long board = boards.project(project, director).get("id").longValue();
        var episode = boards.children(STORYBOARD_EPISODE, STORYBOARD, board, director).getFirst();
        long episodeId = episode.required("id").longValue();
        var asset = create(ASSET, project, Map.of("type", "scene", "name", "出口")).at("/items/0/id").longValue();
        var next = json.object(Map.of("sceneNumber", "02", "shots", List.of(
                Map.of("content", "离开", "duration", 3, "sceneAssetItemId", asset))));
        var context = ResourceCommandContext.user(director, null);
        business.execute(new StoryboardChildrenCommand(id(), STORYBOARD_EPISODE, episodeId, episode.required("version").intValue(),
                StoryboardChildrenCommand.Mode.APPEND, List.of(next), List.of()), context);
        var second = boards.children(STORYBOARD_SCENE, STORYBOARD_EPISODE, episodeId, director).getLast();
        var target = new Ref("storyboardScene", second.required("id").asText(), second.required("version").intValue());
        var open = new Open("fusion.previs", "0.9.0", scene, "scene", "edit", "locked", null, null, null);
        var session = bound(director, json.object(documents.open(scope(director), open)));
        var doc = access.session(session, false).getDocId();
        var missing = json.object(continuity.inspect(session, doc, 0));
        assertThat(missing.at("/items/0/state").asText()).isEqualTo("MISSING");
        var other = new Open("fusion.previs", "0.9.0", target, "scene", "edit", "locked", null, null, null);
        var opened = json.object(documents.open(scope(director), other));
        var otherId = opened.at("/snapshot/documentId").asText();
        var otherSession = bound(director, opened);
        var initial = documents.read(otherSession, otherId, 0);
        String shot = initial.baseRefs().get(1).id();
        var draft = draft(otherSession, initial);
        ((ObjectNode) draft.path("positions").get(shot)).putObject("staging").put("view", 6).put("extras", 1)
                .put("motion", "TURN").put("light", "COOL");
        var saved = save(otherSession, initial, draft);
        var fork = new Open("fusion.previs", "0.9.0", target, "scene", "edit", "locked", null,
                new Branch(otherId, 1, null, null, null, null), null);
        var privateCopy = json.object(documents.open(scope(director), fork));
        var own = bound(director, privateCopy);
        ((ObjectNode) draft.path("positions").get(shot).get("staging")).put("view", 9);
        save(own, documents.read(own, privateCopy.at("/snapshot/documentId").asText(), 0), draft);
        var edge = json.object(continuity.inspect(session, doc, 0)).at("/items/0");
        assertThat(edge.at("/point/staging/view").asInt()).isEqualTo(6);
        assertThat(edge.path("action").asText()).isEqualTo("离开");
        var before = json.object(continuity.inspect(otherSession, otherId, 1)).at("/items/0");
        assertThat(before.path("previous").asBoolean()).isTrue();
        assertThat(before.path("action").asText()).isEqualTo("迈步");
        // 同版同镜的字幕审阅片可单独下载，不能将同一附件改标为动作参考。
        for (String name : List.of("audio", "short", "review", "valid")) {
            var output = files.resolve(name + ".mp4");
            var args = new ArrayList<>(List.of(ffmpeg, "-v", "error", "-f", "lavfi", "-i",
                    "color=" + (name.equals("review") ? "blue" : "gray") + ":s=1280x720:r=24:d=" + (name.equals("short") ? 1 : 3)));
            if (name.equals("audio")) {
                args.addAll(List.of("-f", "lavfi", "-i", "sine=d=3", "-c:a", "aac"));
            }
            args.addAll(List.of("-c:v", "libx264", "-preset", "ultrafast", output.toString()));
            assertThat(new ProcessBuilder(args).inheritIO().start().waitFor()).isZero();
            var bytes = Files.readAllBytes(output);
            var digest = ArtifactStore.digest(bytes);
            var upload = new Stage("attachment", "video/mp4", bytes.length, 1, digest);
            var objectId = json.object(store.start(key(otherSession), upload)).required("objectId").asText();
            store.upload(key(otherSession), objectId, 0, digest, bytes);
            if (name.equals("audio")) {
                assertThatThrownBy(() -> store.seal(key(otherSession), objectId, new Seal(digest, 1)))
                        .hasMessageContaining("无声");
                continue;
            }
            store.seal(key(otherSession), objectId, new Seal(digest, 1));
            String purpose = name.equals("review") ? "REVIEW" : "MOTION";
            var request = new PrevisFrames.Request(1, saved.contentDigest(), shot, purpose, objectId, digest);
            if (name.equals("short")) {
                assertThatThrownBy(() -> frames.bind(key(otherSession), otherId, request)).hasMessageContaining("时长");
                continue;
            }
            var receipt = json.object(frames.bind(key(otherSession), otherId, request));
            var file = frames.read(otherSession, otherId, receipt.required("id").asText());
            assertThat(file.mime()).isEqualTo("video/mp4");
            assertThat(file.bytes()).isEqualTo(bytes);
            if (name.equals("review")) {
                var asMotion = new PrevisMaterials.Approval(1, saved.contentDigest(), digest, shot, "MOTION", "动作参考");
                assertThatThrownBy(() -> materials.approve(key(otherSession), otherId, receipt.required("id").asText(), asMotion))
                        .hasMessageContaining("无字幕附件");
                var mislabeled = new PrevisFrames.Request(1, saved.contentDigest(), shot, "MOTION", objectId, digest);
                assertThatThrownBy(() -> frames.bind(key(otherSession), otherId, mislabeled)).hasMessageContaining("分别导出");
            }
            assertThatThrownBy(() -> frames.bind(key(otherSession), otherId,
                    new PrevisFrames.Request(1, saved.contentDigest(), shot, "KEYFRAME", objectId, digest)))
                    .hasMessageContaining("PNG");
        }
    }


    @Autowired PrevisFrames frames;
    @Autowired Artwork art;
    @Autowired MediaContentReader reader;
    @Autowired MediaResourceRepository mediaRows;

    // 模拟已转存后、制作记录提交前丢失租约。媒体不可单独就绪，同一任务重试只能绑定一个结果。
    @Test
    void failedPublicationCannotExposeAnUnboundImage() throws Exception {
        setupScene();
        activateAll();
        var context = ResourceCommandContext.user(director, null);
        var file = files.resolve("binding.png");
        ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        var source = media.result(file, "原件.png", "image/png", id(), project, context);
        var asset = create(ASSET, project, Map.of("type", "prop", "name", "纸张",
                "initialItem", Map.of("imageUrl", MediaReference.of(source.id()))));
        var ref = new Ref("assetItem", asset.at("/items/0/id").asText(), asset.at("/items/0/version").asInt());
        var opened = json.object(documents.open(scope(director),
                new Open("fusion.art", "0.5.0", ref, "asset", "edit", "locked", null, null, null)));
        var session = bound(director, opened);
        var snapshot = documents.read(session, opened.at("/snapshot/documentId").asText(), 0);
        art.submit(key(session), snapshot.documentId(), new Artwork.Export(0, snapshot.contentDigest()));
        var job = awaitClaim();
        assertThatThrownBy(() -> media.result(file, "美术衍生图.png", "image/png", job.getId(), project, context,
                register -> queue.publish(job, register, "IMAGE", output -> {
                    throw new CancellationException();
                }))).isInstanceOf(CancellationException.class);
        var failed = mediaRows.request(director.userId(), job.getId()).orElseThrow().resource();
        assertThat(failed.state()).isEqualTo("FAILED");
        var accepted = media.result(file, "美术衍生图.png", "image/png", job.getId(), project, context,
                register -> queue.publish(job, register, "IMAGE", output -> output));
        assertThat(accepted.id()).isEqualTo(failed.id());
        var item = json.object(art.history(session, snapshot.documentId(), 0)).at("/items/0");
        assertThat(item.path("state").asText()).isEqualTo("READY");
        assertThat(item.at("/output/mediaId").asText()).isEqualTo(accepted.id());
        assertThatThrownBy(() -> media.result(file, "美术衍生图.png", "image/png", job.getId(), project, context,
                register -> queue.publish(job, register, "IMAGE", output -> output)))
                .isInstanceOf(CancellationException.class);
    }

    // 原件仅能从已绑定的版本读取。移除图层、关闭会话和回收暂存后，旧版和经确认的分享仍应完整。
    @Test
    void layeredArtworkKeepsOnlyTheConfirmedSourcesAndRendersInOrder() throws Exception {
        setupScene();
        activateAll();
        var artist = account();
        members.insert(ProjectMember.builder().projectId(project).userId(artist.userId()).role(3).build());
        var file = files.resolve("layers.png");
        var original = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        original.setRGB(20, 20, 0xff88ff88);
        ImageIO.write(original, "png", file.toFile());
        var source = media.result(file, "前景.png", "image/png", id(), project, ResourceCommandContext.user(director, null));
        var asset = create(ASSET, project, Map.of("type", "prop", "name", "站牌",
                "initialItem", Map.of("imageUrl", MediaReference.of(source.id()))));
        var ref = new Ref("assetItem", asset.at("/items/0/id").asText(), asset.at("/items/0/version").asInt());
        var input = new Open("fusion.art", "0.5.0", ref, "asset", "edit", "locked", null, null, null);
        var opened = json.object(documents.open(scope(director), input));
        String doc = opened.at("/snapshot/documentId").asText();
        var old = editorRows.selectById(doc);
        var edit = new Open("fusion.art", "0.5.0", ref, "asset", "edit", "locked", doc, null, null);
        for (String version : List.of("0.1.0", "0.2.0")) {
            old.setEditorVersion(version);
            editorRows.updateById(old);
            assertThatThrownBy(() -> documents.open(scope(director), edit)).hasMessageContaining("不可编辑");
        }
        var read = new Open("fusion.art", "0.5.0", ref, "asset", "read", "locked", doc, null, null);
        var viewer = bound(artist, json.object(documents.open(scope(artist), read)));
        var branch = new Open("fusion.art", "0.5.0", ref, "asset", "edit", "locked", null,
                new Branch(doc, 0, null, null, null, null), null);
        var mine = json.object(documents.open(scope(director), branch));
        var author = bound(director, mine);
        String own = mine.at("/snapshot/documentId").asText();
        var base = documents.read(author, own, 0);
        var body = draft(author, base);
        var pixel = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        pixel.setRGB(0, 0, 0xff3366cc);
        ImageIO.write(pixel, "png", file.toFile());
        var bytes = Files.readAllBytes(file);
        String blue = ArtifactStore.digest(bytes);
        var rows = body.putArray("layers");
        var sky = rows.addObject().put("kind", "background").put("sha256", blue).put("opacity", 100)
                .put("visible", true).put("x", 0).put("y", 0).put("w", 64).put("h", 64);
        // 即使知道同项目中其他工程的摘要和对象编号，也不能借用其上传或读取暂存文件。
        var foreign = bound(artist, json.object(documents.open(scope(artist), branch)));
        var staged = stage(foreign, "art-layer", "image/png", bytes);
        assertThatThrownBy(() -> save(author, base, body)).hasMessageContaining("缺少");
        assertThatThrownBy(() -> store.range(author, staged.get("objectId").asText(), "bytes=0-512"))
                .isInstanceOf(BusinessException.class);
        var first = stage(author, "art-layer", "image/png", bytes);
        pixel.setRGB(0, 0, 0xffff0000);
        ImageIO.write(pixel, "png", file.toFile());
        var second = stage(author, "art-layer", "image/png", Files.readAllBytes(file));
        String red = second.get("sha256").asText();
        rows.add(sky.deepCopy().put("sha256", red).put("w", 32));
        var label = rows.addObject().put("kind", "text").put("sha256", blue).put("opacity", 100)
                .put("visible", true).put("x", 0).put("y", 0).put("w", 16).put("h", 16);
        var caption = label.putObject("caption").put("text", "https://invalid.test").put("color", "#3366cc").put("size", 24);
        assertThatThrownBy(() -> save(author, base, body)).hasMessageContaining("文字图层");
        caption.put("text", "站");
        var mark = sky.deepCopy().put("kind", "image").put("sha256", red).put("x", 32).put("w", 32);
        rows.add(mark);
        mark.putArray("mask").addObject().put("size", 60).put("erase", false)
                .putArray("points").addArray().add(5000).add(5000);
        var saved = save(author, base, body);
        assertThat(saved.layerFiles()).extracting(LayerFile::sha256).containsExactly(blue, red);
        String object = first.get("objectId").asText();
        assertThatThrownBy(() -> store.range(viewer, object, "bytes=0-512")).isInstanceOf(BusinessException.class);
        var incomplete = new Branch(own, 1, saved.contentDigest(), null, null, List.of(blue));
        assertThatThrownBy(() -> documents.open(scope(director), new Open("fusion.art", "0.5.0", ref, "asset",
                "edit", "locked", null, incomplete, null))).hasMessageContaining("确认分享");
        var removed = save(author, saved, draft(author, base));
        assertThat(removed.layerFiles()).isEmpty();
        ageUploads(object, staged.get("objectId").asText());
        documents.change(key(author), new SessionOp(author.epoch(), "CLOSE"));
        documents.change(key(foreign), new SessionOp(foreign.epoch(), "CLOSE"));
        maintenance.sweep(project);
        assertThat(artifactRows.selectById(staged.get("objectId").asText())).isNull();
        assertThat(artifactRows.selectById(object)).isNotNull();
        var share = new Branch(own, 1, saved.contentDigest(), null, null, List.of(blue, red));
        var shared = json.object(documents.open(scope(director), new Open("fusion.art", "0.5.0", ref, "asset",
                "edit", "locked", null, share, null)));
        String copy = shared.at("/snapshot/documentId").asText();
        var other = bound(artist, json.object(documents.open(scope(artist), new Open("fusion.art", "0.5.0", ref, "asset",
                "edit", "locked", copy, null, null))));
        assertThat(store.range(other, object, "bytes=0-512").content()).isEqualTo(bytes);
        body.putObject("crop").put("x", 4).put("y", 4).put("w", 60).put("h", 60);
        var revised = save(other, documents.read(other, copy, 0), body);
        art.submit(key(other), copy, new Artwork.Export(1, revised.contentDigest()));
        worker.process(awaitClaim());
        var exported = json.object(art.history(other, copy, 0)).at("/items/0");
        assertThat(exported.path("state").asText()).isEqualTo("READY");
        var out = files.resolve("layered.png");
        reader.copy(exported.at("/output/mediaId").asText(), director, out, 1024 * 1024);
        var image = ImageIO.read(out.toFile());
        assertThat(image.getRGB(2, 2)).isEqualTo(0xff3366cc);
        assertThat(image.getRGB(16, 16)).isEqualTo(0xff88ff88);
        assertThat(image.getRGB(16, 30)).isEqualTo(0xffff0000);
        assertThat(image.getRGB(44, 28)).isEqualTo(0xffff0000);
        assertThat(image.getRGB(55, 55)).isEqualTo(0xff3366cc);
    }

    // 输出按已保存图层和裁区计算像素，采用时仅追加子资产。另一个导出不能越过父版本竞争。
    @Test
    void artworkUsesSavedCropAndCreatesVariant() throws Exception {
        var sceneRef = setupScene();
        activateAll();
        var file = files.resolve("art.png");
        ImageIO.write(new BufferedImage(256, 128, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        var source = media.result(file, "底图.png", "image/png", id(), project, ResourceCommandContext.user(director, null));
        var asset = create(ASSET, project, Map.of("type", "prop", "name", "道具",
                "initialItem", Map.of("imageUrl", MediaReference.of(source.id()))));
        var ref = new Ref("assetItem", asset.at("/items/0/id").asText(), asset.at("/items/0/version").asInt());
        var input = new Open("fusion.art", "0.5.0", ref, "asset", "edit", "locked", null, null, null);
        var opened = json.object(documents.open(scope(director), input));
        var s = bound(director, opened);
        String doc = opened.at("/snapshot/documentId").asText();
        var base = documents.read(s, doc, 0);
        var draft = json.object(Map.of("schema", 1, "width", 256, "height", 128,
                "crop", Map.of("x", 64, "y", 0, "w", 128, "h", 96), "layers", List.of(
                Map.of("kind", "fill", "visible", true, "opacity", 100, "color", "#ff7700",
                        "x", 64, "y", 0, "w", 10, "h", 10),
                Map.of("kind", "fill", "visible", true, "opacity", 100, "color", "#0066ff",
                        "x", 64, "y", 0, "w", 128, "h", 96, "mask", List.of(
                        Map.of("size", 20, "erase", false, "points", List.of(List.of(1000, 5000), List.of(9000, 5000))),
                        Map.of("size", 30, "erase", true, "points", List.of(List.of(5000, 5000))))))));
        var invalid = draft.deepCopy();
        ((ArrayNode) invalid.at("/layers/1/mask/0/points/0")).set(0, invalid.numberNode(10001));
        assertThatThrownBy(() -> stage(s, "document", invalid)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("超出图层");
        var payload = stage(s, "document", draft);
        var commit = new Commit(0, s.key(), base.baseRefs(), payload.get("objectId").asText(), payload.get("sha256").asText());
        documents.commit(s, doc, commit);
        var request = new Artwork.Export(1, commit.contentDigest());
        art.submit(key(s), doc, request);
        worker.process(awaitClaim());
        var items = json.object(art.history(s, doc, 0)).get("items");
        assertThat(items.get(0).path("state").asText()).isEqualTo("READY");
        var picture = files.resolve("derived.png");
        reader.copy(items.at("/0/output/mediaId").asText(), director, picture, 1024 * 1024);
        var derived = ImageIO.read(picture.toFile());
        assertThat(derived.getWidth()).isEqualTo(128);
        assertThat(derived.getHeight()).isEqualTo(96);
        assertThat(derived.getRGB(1, 1)).isEqualTo(0xffff7700);
        assertThat(derived.getRGB(11, 1)).isEqualTo(0xff000000);
        // 画笔范围跟随裁区平移。擦除只露出下层，不得清空原图或把色块铺满整层。
        assertThat(derived.getRGB(25, 48)).isEqualTo(0xff0066ff);
        assertThat(derived.getRGB(64, 48)).isEqualTo(0xff000000);
        assertThat(derived.getRGB(25, 30)).isEqualTo(0xff000000);
        // 贴图在同版裁剪与合层后生成。原片无半透明边缘时不产生空转的成功记录。
        var settings = json.object(Map.of("mode", "seamlessTile", "band", 12));
        var tile = new Artwork.Texture(request, settings);
        var textureKey = key(s);
        var receipt = art.texture(textureKey, doc, tile);
        assertThat(art.texture(textureKey, doc, tile)).isEqualTo(receipt);
        worker.process(awaitClaim());
        var history = json.object(art.history(s, doc, 0)).at("/items/0");
        assertThat(history.get("texture")).isEqualTo(settings);
        assertThat(history.path("sourceDigest").asText()).isEqualTo(commit.contentDigest());
        var texture = files.resolve("texture.png");
        reader.copy(history.at("/output/mediaId").asText(), director, texture, 1024 * 1024);
        var pixels = ImageIO.read(texture.toFile());
        assertThat(pixels.getRGB(0, 0)).isEqualTo(0xff401e00);
        assertThat(pixels.getRGB(127, 95)).isEqualTo(0xff401e00);
        var matte = json.object(Map.of("mode", "removeMatte", "matte", "white"));
        art.texture(key(s), doc, new Artwork.Texture(request, matte));
        worker.process(awaitClaim());
        var missing = json.object(art.history(s, doc, 0)).at("/items/0");
        assertThat(missing.path("state").asText()).isEqualTo("NO_SOFT_EDGE");
        assertThat(missing.has("output")).isFalse();
        var publish = new Artwork.Publish(2, items.at("/0/output/sha256").asText(), "橙色版", null);
        // 导出之后的新修订不能沿用旧像素，即使原资产和父版本均未变化。
        ((ObjectNode) draft.at("/layers/0")).put("color", "#ffffff");
        var revised = stage(s, "document", draft);
        var next = key(s);
        var update = new Commit(1, next.key(), base.baseRefs(), revised.get("objectId").asText(),
                revised.get("sha256").asText());
        documents.commit(next, doc, update);
        assertThatThrownBy(() -> art.texture(key(s), doc, tile)).hasMessageContaining("最新共享图片工程");
        assertThatThrownBy(() -> art.publish(key(s), items.at("/0/id").asText(), publish))
                .isInstanceOf(BusinessException.class).hasMessageContaining("工程已更新");
        var current = new Artwork.Export(2, update.contentDigest());
        for (int i = 0; i < 2; i++) {
            art.submit(key(s), doc, current);
            worker.process(awaitClaim());
        }
        var outputs = json.object(art.history(s, doc, 0)).get("items");
        var approval = new Artwork.Publish(2, outputs.at("/0/output/sha256").asText(), "白色版", null);
        // 不能把未发布的美术候选或另一造型作为正式输入。裁区随实传的图位冻结，发布源也能反查计划。
        var h3 = new SimulatedH3(production, scenes, inbox, workflow, reviews, repairs, agents);
        var activeScene = scenes.snapshot(s, new Version(sceneRef.id(), sceneRef.version()));
        var pictureSource = json.read(outputs.at("/0/output").toString(), Source.class);
        var raw = h3.request(activeScene, pictureSource, null);
        assertThatThrownBy(() -> h3.plans().plan(key(s), raw)).hasMessageContaining("发布");
        var versionKey = key(s);
        var variant = json.object(art.publish(versionKey, outputs.at("/0/id").asText(), approval));
        assertThat(json.object(art.publish(versionKey, outputs.at("/0/id").asText(), approval))).isEqualTo(variant);
        var selected = json.object(raw);
        var slot = (ObjectNode) selected.at("/inputs/0");
        slot.set("assetItem", json.object(new Version(ref.id(), ref.version())));
        assertThatThrownBy(() -> h3.plans().plan(key(s), json.read(selected.toString(), PlanRequest.class)))
                .hasMessageContaining("造型");
        var itemVersion = new Version(variant.required("id").asText(), variant.required("version").intValue());
        slot.set("assetItem", json.object(itemVersion));
        var plan = json.object(h3.plans().plan(key(s), json.read(selected.toString(), PlanRequest.class)));
        assertThat(plan.at("/portMap/0/origin/crop/x").asInt()).isEqualTo(64);
        assertThat(plan.at("/portMap/0/origin/crop/height").asInt()).isEqualTo(96);
        assertThat(plan.at("/portMap/0/appearance/itemId").asText()).isEqualTo(itemVersion.id());
        assertThat(json.object(inbox.usage(s, itemVersion, 1)).at("/items/0/kind").asText()).isEqualTo("PLAN");
        assertThat(json.object(inbox.usage(s, new Version(ref.id(), ref.version()), 1))
                .at("/items/0/itemVersion").asInt()).isEqualTo(ref.version());
        assertThat(json.object(inbox.runs(s, Long.toString(s.user()), null, "PUBLISHED", null, null, 1))
                .at("/items/0/id").asText()).isEqualTo(outputs.at("/0/id").asText());
        assertThatThrownBy(() -> inbox.usage(scope(account()), itemVersion, 1)).isInstanceOf(BusinessException.class);
        assertThat(variant.get("id").asText()).isNotEqualTo(ref.id());
        assertThat(access.subject(s, ref).get("imageUrl").asText()).isEqualTo(MediaReference.of(source.id()));
        assertThatThrownBy(() -> art.publish(key(s), outputs.at("/1/id").asText(), approval))
                .isInstanceOf(BusinessException.class).hasMessageContaining("更新");
        // 同一造型发布一次后，父资产会升版。核对父版本后保留图层，旧导出仍不能直接复用。
        var oldParent = base.baseRefs().getLast();
        var parent = documents.artParent(s, doc).parent();
        assertThat(parent.id()).isEqualTo(oldParent.id());
        assertThat(parent.version()).isGreaterThan(oldParent.version());
        var stale = new ArtParentUpdate(2, update.contentDigest(), oldParent);
        assertThatThrownBy(() -> documents.updateArtParent(key(s), doc, stale)).hasMessageContaining("父资产");
        var accept = new ArtParentUpdate(2, update.contentDigest(), parent);
        var operation = key(s);
        var refreshed = documents.updateArtParent(operation, doc, accept);
        assertThat(documents.updateArtParent(operation, doc, accept)).isEqualTo(refreshed);
        assertThatThrownBy(() -> documents.updateArtParent(key(s), doc, accept)).hasMessageContaining("已有新版本");
        var nextBase = documents.read(s, doc, 3);
        assertThat(nextBase.baseRefs()).containsExactly(ref, parent);
        assertThat(nextBase.payloadId()).isEqualTo(documents.read(s, doc, 2).payloadId());
        assertThat(documents.read(s, doc, 2).baseRefs().getLast()).isEqualTo(oldParent);
        assertThatThrownBy(() -> art.publish(key(s), outputs.at("/1/id").asText(), approval))
                .hasMessageContaining("工程已更新");
        art.submit(key(s), doc, new Artwork.Export(3, update.contentDigest()));
        worker.process(awaitClaim());
        var fresh = json.object(art.history(s, doc, 0)).at("/items/0");
        var another = json.object(art.publish(key(s), fresh.get("id").asText(), approval));
        assertThat(another.get("id")).isNotEqualTo(variant.get("id"));
    }

    // 同一造型的原图、选区和候选图按版本绑定。选区外或已擦除的候选像素不得写入衍生图。
    @Test
    void retouchReviewsOutsidePixelsAndPublishesOnlyTheConfirmedCandidate() throws Exception {
        setupScene();
        activateAll();
        var file = files.resolve("background.png");
        var image = new BufferedImage(100, 80, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(13, 22, 0x12123456);
        ImageIO.write(image, "png", file.toFile());
        var source = media.result(file, "透明底图.png", "image/png", id(), project, ResourceCommandContext.user(director, null));
        var asset = create(ASSET, project, Map.of("type", "prop", "name", "标牌",
                "initialItem", Map.of("imageUrl", MediaReference.of(source.id()))));
        var ref = new Ref("assetItem", asset.at("/items/0/id").asText(), asset.at("/items/0/version").asInt());
        var opened = json.object(documents.open(scope(director),
                new Open("fusion.art", "0.5.0", ref, "asset", "edit", "locked", null, null, null)));
        var s = bound(director, opened);
        String doc = opened.at("/snapshot/documentId").asText();
        var base = documents.read(s, doc, 0);
        var drawing = draft(s, base);
        drawing.putObject("crop").put("x", 10).put("y", 20).put("w", 80).put("h", 40);
        var look = drawing.putArray("looks").addObject();
        look.set("crop", drawing.get("crop"));
        var angle = look.putObject("camera").put("azimuth", -180).put("elevation", 60).put("lens", 24).put("distance", 48);
        look.putObject("key").put("azimuth", -90).put("elevation", 35).put("brightness", 45).put("color", "#ff3300");
        angle.put("lens", 35);
        assertThatThrownBy(() -> stage(s, "document", drawing)).hasMessageContaining("焦距");
        angle.put("lens", 24);
        var strokes = drawing.putObject("retouch").put("prompt", "换成蓝底").putArray("mask");
        strokes.addObject().put("size", 30).put("erase", false).putArray("points")
                .addArray().add(5000).add(5000);
        strokes.addObject().put("size", 10).put("erase", true).putArray("points")
                .addArray().add(5000).add(5000);
        var saved = save(s, base, drawing);
        var mask = files.resolve("selection.png");
        Files.write(mask, art.mask(s, doc, 1));
        var selected = ImageIO.read(mask.toFile());
        assertThat(selected.getRGB(50, 40)).isEqualTo(0xff000000);
        assertThat(selected.getRGB(57, 40)).isEqualTo(0xffffffff);
        ImageIO.write(new BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        var wrong = stage(s, "art-patch", "image/png", Files.readAllBytes(file));
        assertThatThrownBy(() -> art.patch(key(s), doc, new Artwork.Patch(1, saved.contentDigest(),
                wrong.get("objectId").asText(), wrong.get("sha256").asText(), "reference"))).hasMessageContaining("尺寸");
        image.setRGB(50, 40, 0xffff0000);
        image.setRGB(57, 40, 0x800000ff);
        image.setRGB(2, 1, 0xff00ff00);
        ImageIO.write(image, "png", file.toFile());
        var candidate = Files.readAllBytes(file);
        var upload = stage(s, "art-patch", "image/png", candidate);
        String hash = upload.get("sha256").asText();
        var input = new Artwork.Patch(1, saved.contentDigest(), upload.get("objectId").asText(), hash, "reference");
        var command = key(s);
        var receipt = json.object(art.patch(command, doc, input));
        assertThat(json.object(art.patch(command, doc, input))).isEqualTo(receipt);
        // 排队中没有打开的会话，已登记补绘仍须可处理，校验未通过的独立上传可回收。
        ageUploads(wrong.get("objectId").asText(), input.objectId());
        documents.change(key(s), new SessionOp(s.epoch(), "CLOSE"));
        maintenance.sweep(project);
        assertThat(artifactRows.selectById(wrong.get("objectId").asText())).isNull();
        assertThat(artifactRows.selectById(input.objectId())).isNotNull();
        worker.process(awaitClaim());
        var resumed = bound(director, json.object(documents.open(scope(director), new Open("fusion.art",
                "0.5.0", ref, "asset", "edit", "locked", doc, null, null))));
        var history = json.object(art.history(resumed, doc, 0)).path("items");
        assertThat(history.size()).isOne();
        var item = history.get(0);
        assertThat(item.at("/difference/outsideChanged").asInt()).isEqualTo(2);
        assertThat(item.at("/difference/insideChanged").asInt()).isOne();
        assertThat(item.at("/difference/cropChanged").asInt()).isOne();
        String id = item.get("id").asText();
        assertThat(art.candidate(resumed, id)).isEqualTo(candidate);
        var own = bound(director, json.object(documents.open(scope(director), new Open("fusion.art", "0.5.0", ref,
                "asset", "edit", "locked", null, new Branch(doc, 1, null, null, null, null), null))));
        assertThatThrownBy(() -> art.candidate(own, id)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> stage(own, "art-patch", "image/png", candidate)).hasMessageContaining("共享");
        var derived = files.resolve("patch.png");
        reader.copy(item.at("/output/mediaId").asText(), director, derived, 1024 * 1024);
        var result = ImageIO.read(derived.toFile());
        assertThat(result.getRGB(3, 2)).isEqualTo(0x12123456);
        assertThat(result.getRGB(40, 20)).isZero();
        assertThat(result.getRGB(47, 20)).isEqualTo(0x800000ff);
        String exportHash = item.at("/output/sha256").asText();
        assertThatThrownBy(() -> art.publish(key(resumed), id, new Artwork.Publish(2, exportHash, "蓝底", null)))
                .hasMessageContaining("选区外");
        assertThatThrownBy(() -> art.publish(key(resumed), id, new Artwork.Publish(2, exportHash, "蓝底", exportHash)))
                .hasMessageContaining("选区外");
        var publish = new Artwork.Publish(2, exportHash, "蓝底", hash);
        var variant = json.object(art.publish(key(resumed), id, publish));
        assertThat(variant.get("id").asText()).isNotEqualTo(ref.id());
        assertThat(access.subject(s, ref).get("imageUrl").asText()).isEqualTo(MediaReference.of(source.id()));
        assertThatThrownBy(() -> art.publish(key(resumed), id, publish)).isInstanceOf(BusinessException.class);
    }

    @Autowired GenerationSubmissionMapper submissions;

    private Clip approveStill(Version shot, Still still, int order) {
        var result = json.object(selections.still(scope(director), new StillSelection(shot, 0, still)));
        var id = result.at("/selections/0/id").asText();
        selections.review(scope(director), new Review(new Version(id, 1), "SUBMIT", "核对静帧", null, 0));
        selections.review(scope(director), new Review(new Version(id, 2), "APPROVE", "通过", null, 1));
        return new Clip(order, new Version(id, 3), 1, id);
    }

    // 47 帧正好覆盖 94000 个采样，整毫秒会丢掉最后 16 个。只在这 16 个采样中放置信号，防止用静音补齐。
    @Test
    void fullLengthVoiceRetainsItsLastSamplesAndRejectsOneSampleOverruns(@TempDir Path work) throws Exception {
        var ref = setupScene();
        var v = new Version(ref.id(), ref.version());
        activateAll();
        var scene = scenes.snapshot(scope(director), v);
        var context = ResourceCommandContext.user(director, null);
        var file = work.resolve("still.png");
        ImageIO.write(new BufferedImage(128, 72, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        var background = Source.from(media.result(file, "静帧.png", "image/png", id(), project, context));
        var clips = new ArrayList<Clip>();
        for (var shot : scene.shots()) {
            var still = new Still(background, null, 100, clips.isEmpty() ? 15 : 16, null);
            clips.add(approveStill(shot.shot(), still, clips.size() + 1));
        }
        var voice = work.resolve("tail.wav");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i",
                "aevalsrc='if(gte(n,93984),0.75,0)':s=48000:d=2,atrim=end_sample=94000", voice.toString())
                .inheritIO().start().waitFor()).isZero();
        var audio = Source.from(media.result(voice, "片尾.wav", "audio/wav", id(), project, context));
        var pastSource = new Audio(audio, 1L, 94001L, 0L, 48000, null);
        var pastTimeline = new Audio(audio, 0L, 94000L, 1L, 48000, null);
        for (var track : List.of(pastSource, pastTimeline)) {
            var invalid = new Timeline(scene.episode(), 0, clips, List.of(track), List.of(),
                    "H264_720P_48K", null, null, 1);
            assertThatThrownBy(() -> timelines.save(scope(director), invalid))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("音轨");
        }
        var exact = new Audio(audio, 0L, 94000L, 0L, 48000, null);
        var timeline = new Timeline(scene.episode(), 0, clips, List.of(exact), List.of(),
                "H264_720P_48K", null, null, 1);
        assertThatThrownBy(() -> transaction.execute(status -> timelines.save(scope(director), timeline)))
                .isInstanceOf(IllegalTransactionStateException.class);
        var preview = json.object(timelines.preview(scope(director), timeline));
        var save = scope(director);
        var saved = json.object(timelines.save(save, timeline));
        assertThat(timelines.save(save, timeline)).isEqualTo(saved);
        var version = new Version(saved.at("/timeline/id").asText(), 1);
        var digest = saved.required("manifestDigest").asText();
        assertThat(digest).isEqualTo(preview.required("digest").asText());
        timelines.sign(scope(director), new Signoff(version, digest, "APPROVE", "审定"));
        for (var format : List.of("MASTER", "WAV_MIX")) {
            timelines.export(scope(director), new Export(version, digest, format));
            worker.process(awaitClaim());
            var output = json.object(inbox.list(scope(director), v, 1, 1)).at("/exports/0");
            assertThat(output.required("state").asText()).isEqualTo("READY");
            var rendered = work.resolve(format);
            reader.copy(output.at("/output/mediaId").asText(), director, rendered, 1024 * 1024);
            // AAC 解码含末包填充，必须同时核对有效展示时长和片尾信号。
            var info = work.resolve(format + ".txt");
            assertThat(new ProcessBuilder(ffprobe, "-v", "error", "-select_streams", "a:0", "-show_entries",
                    "stream=time_base,duration_ts", "-of", "default=nw=1", rendered.toString())
                    .redirectOutput(info.toFile()).start().waitFor()).isZero();
            assertThat(Files.readAllLines(info)).contains("time_base=1/48000", "duration_ts=94000");
            var pcm = work.resolve(format + ".pcm");
            assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-i", rendered.toString(), "-ac", "1",
                    "-f", "s16le", pcm.toString()).inheritIO().start().waitFor()).isZero();
            var samples = ByteBuffer.wrap(Files.readAllBytes(pcm)).order(ByteOrder.LITTLE_ENDIAN);
            assertThat(level(samples, 90000)).isLessThan(10);
            for (int i = 93984; i < 94000; i++) {
                assertThat(samples.getShort(i * 2)).as("%s 第 %d 个采样", format, i).isGreaterThan((short) 8000);
            }
        }
    }

    // 两层静帧使用批准的帧数和不透明度，与对白及字幕一起导出，不能创建任何模型提交。
    @Test
    void layeredStillWithVoiceAndCaptions() throws Exception {
        long submitted = submissions.selectCount(null);
        var ref = setupScene();
        var v = new Version(ref.id(), ref.version());
        activateAll();
        var scene = scenes.snapshot(scope(director), v);
        var context = ResourceCommandContext.user(director, null);
        var image = new BufferedImage(128, 72, BufferedImage.TYPE_INT_RGB);
        var file = files.resolve("black.png");
        ImageIO.write(image, "png", file.toFile());
        var background = Source.from(media.result(file, "背板.png", "image/png", id(), project, context));
        for (int y = 0; y < 72; y++) {
            for (int x = 0; x < 128; x++) {
                image.setRGB(x, y, x >= 90 ? 0x00ff00 : 0xff0000);
            }
        }
        var front = files.resolve("red.png");
        ImageIO.write(image, "png", front.toFile());
        var overlay = Source.from(media.result(front, "前景.png", "image/png", id(), project, context));
        var voice = files.resolve("voice.wav");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i",
                "sine=frequency=440:sample_rate=48000:d=3", voice.toString()).inheritIO().start().waitFor()).isZero();
        var audio = Source.from(media.result(voice, "对白.wav", "audio/wav", id(), project, context));
        var title = Files.writeString(files.resolve("titles.txt"), "1\n00:00:00,300 --> 00:00:01,500\n进站\n\n");
        var sub = Source.from(media.result(title, "字幕.txt", "text/plain", id(), project, context));
        var clips = new ArrayList<Clip>();
        for (var shot : scene.shots()) {
            var still = new Still(background, overlay, 50, 12 + 12 * clips.size(),
                    clips.size() == 1 ? new CameraMove("RIGHT", 200) : null);
            clips.add(approveStill(shot.shot(), still, clips.size() + 1));
        }
        assertThat(json.object(inbox.list(scope(director), v, 1, 1)).at("/sequence/clips").size()).isEqualTo(3);
        var invalid = new Audio(audio, 0L, 48000L, 0L, 48000, new Envelope(100, 24000L, 24001L, null));
        assertThatThrownBy(() -> timelines.save(scope(director),
                new Timeline(scene.episode(), 0, clips, List.of(invalid), List.of(sub), "H264_720P_48K", null, null, 1)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("淡入");
        var voiceA = new Audio(audio, 0L, 48000L, 24000L, 48000, new Envelope(100, 12000L, 12000L, null));
        var voiceB = new Audio(audio, 48000L, 96000L, 96000L, 48000, new Envelope(50, 0L, 0L, List.of(
                new GainPoint(18000L, 50), new GainPoint(30000L, 0), new GainPoint(36000L, 0),
                new GainPoint(42000L, 100))));
        var dip = new Dip(clips.getFirst().regionId(), clips.get(1).regionId(), 6);
        var overlap = new Dip(clips.get(1).regionId(), clips.getLast().regionId(), 19);
        assertThatThrownBy(() -> timelines.save(scope(director), new Timeline(scene.episode(), 0, clips,
                List.of(), List.of(), "H264_720P_48K", List.of(dip, overlap), null, 1))).hasMessageContaining("交叠");
        var tooShort = new Audio(audio, 48000L, 90000L, 96000L, 48000, voiceB.envelope());
        assertThatThrownBy(() -> timelines.save(scope(director), new Timeline(scene.episode(), 0, clips,
                List.of(tooShort), List.of(), "H264_720P_48K", null, null, 1))).hasMessageContaining("关键点");
        var timeline = new Timeline(scene.episode(), 0, clips, List.of(voiceA, voiceB), List.of(sub),
                "H264_720P_48K", List.of(dip), null, 1);
        var playback = json.object(timelines.preview(scope(director), timeline));
        assertThat(playback.at("/fades/0/cutFrame").intValue()).isEqualTo(12);
        assertThat(playback.at("/cues/0/startMs").intValue()).isEqualTo(300);
        assertThat(playback.at("/spans/1/still/move/direction").textValue()).isEqualTo("RIGHT");
        var saved = json.object(timelines.save(scope(director), timeline));
        var version = new Version(saved.at("/timeline/id").asText(), 1);
        var digest = saved.get("manifestDigest").asText();
        timelines.sign(scope(director), new Signoff(version, digest, "APPROVE", "审定"));
        timelines.export(scope(director), new Export(version, digest, "MASTER"));
        worker.process(awaitClaim());
        var job = json.object(inbox.list(scope(director), v, 1, 1)).at("/exports/0");
        assertThat(job.path("state").asText()).isEqualTo("READY");
        var video = files.resolve("still.mp4");
        reader.copy(job.at("/output/mediaId").asText(), director, video, 1024 * 1024);
        // 解码母版，核对时间线静音区、音量和淡入淡出。仅校验存在音轨无法发现提前混入或参数丢失。
        var pcm = files.resolve("voice.pcm");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-i", video.toString(), "-map", "0:a:0",
                "-ac", "1", "-ar", "48000", "-f", "s16le", pcm.toString()).inheritIO().start().waitFor()).isZero();
        var samples = ByteBuffer.wrap(Files.readAllBytes(pcm)).order(ByteOrder.LITTLE_ENDIAN);
        double full = level(samples, 46000);
        assertThat(full).isGreaterThan(1000);
        assertThat(level(samples, 12000)).isLessThan(full * 0.01);
        assertThat(level(samples, 26000) / full).isBetween(0.15, 0.35);
        assertThat(level(samples, 68000) / full).isBetween(0.15, 0.35);
        assertThat(level(samples, 84000)).isLessThan(full * 0.01);
        assertThat(level(samples, 110000) / full).isBetween(0.45, 0.55);
        // 采样点相对裁切后片段起点，区间内线性插值，末点之后保持。不能按源文件或时间线原点计算。
        assertThat(level(samples, 119000) / full).isBetween(0.20, 0.30);
        assertThat(level(samples, 128000)).isLessThan(full * 0.01);
        assertThat(level(samples, 140000) / full).isBetween(0.95, 1.05);
        var sample = files.resolve("first.png");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-i", video.toString(), "-frames:v", "1",
                sample.toString()).inheritIO().start().waitFor()).isZero();
        var rgb = ImageIO.read(sample.toFile()).getRGB(640, 360);
        assertThat((rgb >> 16) & 255).isBetween(122, 133);
        assertThat(rgb & 255).isLessThan(6);
        // 第十二帧落黑，镜头右移后中心由红变绿，切入下一镜时恢复原构图，时间线长度不变。
        var frames = files.resolve("transition-%d.png");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-i", video.toString(), "-vf",
                "select='eq(n,12)+eq(n,18)+eq(n,35)+eq(n,36)'", "-fps_mode", "passthrough", frames.toString())
                .inheritIO().start().waitFor()).isZero();
        for (int n = 1; n <= 4; n++) {
            int pixel = ImageIO.read(files.resolve("transition-" + n + ".png").toFile()).getRGB(640, 360);
            assertThat((pixel >> 16) & 255).as("中心红色 %d", n).isCloseTo(n == 2 || n == 4 ? 128 : 0, within(7));
            assertThat((pixel >> 8) & 255).as("中心绿色 %d", n).isCloseTo(n == 3 ? 128 : 0, within(7));
        }
        // 按相同的签署清单单独核听 WAV，静音占位与关键点必须沿用实际时间。音频不能作为母版签收。
        assertThatThrownBy(() -> timelines.export(scope(director), new Export(version, digest, "WAV_ORIGINAL")))
                .hasMessageContaining("没有保留视频原声");
        var mix = json.object(timelines.export(scope(director), new Export(version, digest, "WAV_MIX")));
        worker.process(awaitClaim());
        var rendered = json.object(inbox.list(scope(director), v, 1, 1)).at("/exports/0");
        assertThat(rendered.required("id")).isEqualTo(mix.required("id"));
        assertThat(rendered.required("state").asText()).isEqualTo("READY");
        var wav = files.resolve("mix.wav");
        reader.copy(rendered.at("/output/mediaId").asText(), director, wav, 1024 * 1024);
        var track = files.resolve("mix.pcm");
        assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-i", wav.toString(), "-ac", "1", "-f", "s16le",
                track.toString()).inheritIO().start().waitFor()).isZero();
        var sound = ByteBuffer.wrap(Files.readAllBytes(track)).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(sound.capacity()).isEqualTo(3 * 48000 * 2);
        assertThat(level(sound, 12000)).isZero();
        assertThat(level(sound, 46000)).isGreaterThan(1000);
        assertThat(level(sound, 110000) / level(sound, 46000)).isBetween(0.45, 0.55);
        assertThat(level(sound, 128000)).isZero();
        var wrong = new Accept(rendered.required("revision").intValue(), rendered.at("/output/sha256").textValue(),
                digest, "ACCEPT", "不能替代母版");
        assertThatThrownBy(() -> timelines.accept(scope(director), mix.required("id").asText(), wrong))
                .hasMessageContaining("母版");
        // 仅一条单声道配音直连混音器时，也必须对双声道正确应用关键点。
        var solo = new Timeline(scene.episode(), 1, clips, List.of(voiceB), List.of(), "H264_720P_48K", null, null, 1);
        var second = json.object(timelines.save(scope(director), solo));
        // 旧窗口的母版和清单摘要即使均正确，也不能覆盖后来冻结的时间线。
        var late = new Accept(job.required("revision").asInt(), job.at("/output/sha256").asText(), digest, "ACCEPT", "迟到的签收");
        assertThatThrownBy(() -> timelines.accept(scope(director), job.required("id").asText(), late))
                .isInstanceOf(BusinessException.class).hasMessageContaining("清单已变化");
        var next = new Version(second.at("/timeline/id").asText(), 2);
        var nextHash = second.required("manifestDigest").asText();
        timelines.sign(scope(director), new Signoff(next, nextHash, "APPROVE", "单轨"));
        timelines.export(scope(director), new Export(next, nextHash, "VIEW"));
        worker.process(awaitClaim());
        var output = json.object(inbox.list(scope(director), v, 1, 1)).at("/exports/0");
        assertThat(output.path("state").asText()).isEqualTo("READY");
        var reviewFile = files.resolve("solo.mp4");
        reader.copy(output.at("/output/mediaId").asText(), director, reviewFile, 1024 * 1024);
        for (String channel : List.of("FL", "FR")) {
            var side = files.resolve(channel + ".pcm");
            assertThat(new ProcessBuilder(ffmpeg, "-v", "error", "-i", reviewFile.toString(), "-af",
                    "pan=mono|c0=" + channel, "-f", "s16le", side.toString()).inheritIO().start().waitFor()).isZero();
            var channelPcm = ByteBuffer.wrap(Files.readAllBytes(side)).order(ByteOrder.LITTLE_ENDIAN);
            assertThat(level(channelPcm, 140000)).isGreaterThan(1000);
            assertThat(level(channelPcm, 128000)).isLessThan(full * 0.01);
        }
        // 停用声音编辑后不允许用空轨请求清空已批准的配音，旧清单仍可核对。
        var pictureOnly = availableReleases();
        pictureOnly.remove("fusion.sound");
        access.install(scope(director), new Install(1, "STUDIO", pictureOnly));
        assertThatThrownBy(() -> timelines.save(scope(director), solo)).hasMessageContaining("启用范围");
        var erase = new Timeline(scene.episode(), 2, clips, List.of(), List.of(), "H264_720P_48K", null, null, 2);
        assertThatThrownBy(() -> timelines.save(scope(director), erase)).hasMessageContaining("未安装");
        assertThat(json.object(inbox.list(scope(director), v, 1, 1)).at("/timelines/0/digest").asText()).isEqualTo(nextHash);
        assertThat(submissions.selectCount(null)).isEqualTo(submitted);
    }

    private double level(ByteBuffer pcm, int start) {
        double sum = 0;
        for (int i = start; i < start + 2000; i++) {
            int value = pcm.getShort(i * 2);
            sum += value * value;
        }
        return Math.sqrt(sum / 2000);
    }
}
