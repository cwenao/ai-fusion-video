package com.stonewu.fusion.controller.editor;

import com.stonewu.fusion.mapper.production.ProductionEntryMapper.TaskQuery;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.editor.*;
import com.stonewu.fusion.service.production.*;
import com.stonewu.fusion.service.production.ProductionProtocol.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@RestController
@RequestMapping("/api/production/v1/projects/{projectId}")
@RequiredArgsConstructor
public class EditorController {
    private final CanvasActorResolver actors;
    private final ProductionInbox inbox;
    private final ProductionRecords records;
    private final ProductionTrial trial;
    private final Artwork artwork;
    private final PrevisFrames frames;
    private final PrevisMaterials materials;
    private final PrevisRemap remap;
    private final PrevisShares shares;
    private final PrevisContinuity continuity;
    private final TakeRepairs repairs;
    private final LocalModelCatalog offline;
    private final OfflineJobs offlineJobs;
    private final StudioAgents agents;
    private final ProductionPlans plans;
    private final H3References references;
    private final ShotSelections selections;
    private final SelectionStages stages;
    private final ProductionStages workflow;
    private final ProductionTimelines timelines;
    private final SubtitleTrack subtitles;
    private final EditorAccess access;
    private final EditorRecovery recovery;
    private final EditorJobs jobs;
    private final EditorCommands commands;
    private final EditorDocuments documents;
    private final ArtifactStore store;
    private final EditorProposals proposals;
    private final WritingRevisions writing;
    private final ObjectProvider<HttpServletRequest> requests;

    private Scope scope(long projectId) {
        var request = requests.getObject();
        String epoch = request.getHeader("X-Editor-Epoch");
        if (epoch != null && !epoch.matches("[1-9][0-9]{0,8}")) {
            throw invalid("会话编号无效，请重新打开工程");
        }
        return new Scope(projectId, actors.current(), request.getHeader("Idempotency-Key"),
                request.getHeader("X-Editor-Session"), epoch == null ? null : Integer.parseInt(epoch));
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<?> failure(BusinessException error) {
        return ResponseEntity.status(error.getCode()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("code", "EDITOR_" + error.getCode(),
                "detail", error.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class, MissingRequestHeaderException.class})
    ResponseEntity<?> invalidRequest() {
        return failure(invalid("请检查编辑器请求参数"));
    }

    @ExceptionHandler(IOException.class)
    ResponseEntity<?> storage(IOException error, HttpServletResponse response) throws IOException {
        // 图片或视频响应已开始传输后，断开连接只能终止该响应，不能再附加 JSON。
        if (response.isCommitted()) {
            throw error;
        }
        return failure(new BusinessException(503, "暂时无法读写工程文件，请稍后重试"));
    }

    @GetMapping("/offline-tools")
    public Object offlineTools(@PathVariable long projectId) {
        access.project(scope(projectId), false);
        return offline.inventory();
    }

    @GetMapping("/offline-tools/jobs")
    public Object offlineHistory(@PathVariable long projectId, @RequestParam(defaultValue = "2147483647") int before) {
        return offlineJobs.history(scope(projectId), before);
    }

    @PostMapping("/offline-tools/jobs")
    public Object offlineSubmit(@PathVariable long projectId, @RequestBody @Valid OfflineJobs.Request input) {
        return offlineJobs.submit(scope(projectId), input);
    }

    @PostMapping("/offline-tools/jobs/cancel")
    public Object offlineCancel(@PathVariable long projectId, @RequestBody @Valid Version input) {
        return offlineJobs.cancel(scope(projectId), input);
    }

    @GetMapping("/editors")
    public Object catalog(@PathVariable long projectId) {
        return access.catalog(scope(projectId));
    }

    @GetMapping("/editor-installation")
    public Object permissions(@PathVariable long projectId) {
        return access.permissions(scope(projectId));
    }

    @GetMapping("/editor-installation/compatibility")
    public Object compatibility(@PathVariable long projectId) {
        return access.compatibility(scope(projectId));
    }

    @PostMapping("/editor-installation")
    public Object install(@PathVariable long projectId, @RequestBody @Valid Install input) {
        return access.install(scope(projectId), input);
    }

    @GetMapping("/documents/{id}/local-recovery")
    public ResponseEntity<?> recovery(@PathVariable long projectId, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(recovery.grant(scope(projectId), id));
    }

    @PostMapping("/editor-sessions")
    public Object open(@PathVariable long projectId, @RequestBody @Valid Open input) throws IOException {
        return documents.open(scope(projectId), input);
    }

    @PostMapping("/editor-sessions/{id}/actions")
    public Object session(@PathVariable long projectId, @PathVariable String id, @RequestBody @Valid SessionOp op) {
        var s = scope(projectId);
        return documents.change(new Scope(projectId, s.actor(), s.key(), id, op.epoch()), op);
    }

    @GetMapping("/documents")
    public Object documents(@PathVariable long projectId, @RequestParam(required = false) String subjectKind,
                            @RequestParam(required = false) Long subjectId, @RequestParam(required = false) String after) {
        return documents.list(scope(projectId), subjectKind, subjectId, after);
    }

    @GetMapping("/documents/{id}/revisions")
    public Object history(@PathVariable long projectId, @PathVariable String id,
                          @RequestParam(defaultValue = "-1") int after) {
        return documents.history(scope(projectId), id, after);
    }

    @GetMapping("/documents/{id}/revisions/{rev}")
    public Object read(@PathVariable long projectId, @PathVariable String id, @PathVariable int rev) {
        return documents.read(scope(projectId), id, rev);
    }

    @GetMapping("/documents/{id}/revisions/{rev}/truman/{slot}")
    public ResponseEntity<byte[]> trumanFile(@PathVariable long projectId, @PathVariable String id,
                                             @PathVariable int rev, @PathVariable int slot) throws IOException {
        var s = scope(projectId);
        var bytes = documents.sceneFile(s, id, rev, slot);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment").body(bytes);
    }

    @GetMapping("/documents/{id}/revisions/{rev}/truman-export")
    public ResponseEntity<byte[]> exportScene(@PathVariable long projectId, @PathVariable String id,
                                              @PathVariable int rev, @RequestParam boolean original) throws IOException {
        var s = scope(projectId);
        var bytes = documents.sceneArchive(s, id, rev, original);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=scene.zip").body(bytes);
    }

    @PostMapping("/documents/{id}/revisions")
    public Object commit(@PathVariable long projectId, @PathVariable String id,
                         @RequestBody @Valid Commit input) throws IOException {
        return documents.commit(scope(projectId), id, input);
    }

    @PostMapping("/editor-objects")
    public Object start(@PathVariable long projectId, @RequestBody @Valid Stage input) {
        return store.start(scope(projectId), input);
    }

    @PutMapping(value = "/editor-objects/{id}/parts/{index}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public Object upload(@PathVariable long projectId, @PathVariable String id, @PathVariable int index,
                         @RequestHeader("X-Part-SHA256") String digest) throws IOException {
        var s = scope(projectId);
        access.session(s, true);
        return store.upload(s, id, index, digest, requests.getObject().getInputStream().readNBytes(PART + 1));
    }

    @PostMapping("/editor-objects/{id}/seal")
    public Object seal(@PathVariable long projectId, @PathVariable String id,
                       @RequestBody @Valid Seal input) throws IOException {
        return store.seal(scope(projectId), id, input);
    }

    @GetMapping("/editor-objects/{id}/content")
    public ResponseEntity<byte[]> content(@PathVariable long projectId, @PathVariable String id,
                                          @RequestHeader("Range") String range) throws IOException {
        var slice = store.range(scope(projectId), id, range);
        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .cacheControl(CacheControl.noStore()).eTag(slice.digest())
                .header(HttpHeaders.CONTENT_RANGE, "bytes " + slice.start() + "-" + slice.end() + "/" + slice.total())
                .body(slice.content());
    }

    @PostMapping("/editor-proposals")
    public Object create(@PathVariable long projectId, @RequestBody @Valid Proposal input) throws IOException {
        return proposals.create(scope(projectId), input);
    }

    @GetMapping("/editor-proposals")
    public Object list(@PathVariable long projectId, @RequestParam(required = false) String documentId,
                       @RequestParam(required = false) String after) {
        return proposals.list(scope(projectId), documentId, after);
    }

    @GetMapping("/editor-proposals/{id}")
    public Object inspect(@PathVariable long projectId, @PathVariable String id) {
        return proposals.inspect(scope(projectId), id, false);
    }

    @GetMapping("/editor-proposals/{id}/diff")
    public Object diff(@PathVariable long projectId, @PathVariable String id) {
        return proposals.inspect(scope(projectId), id, true);
    }

    @PostMapping("/editor-proposals/{id}/decisions")
    public Object decide(@PathVariable long projectId, @PathVariable String id, @RequestBody @Valid Decision input) {
        return proposals.decide(scope(projectId), id, input);
    }

    @PostMapping("/editor-proposals/{id}/apply")
    public Object apply(@PathVariable long projectId, @PathVariable String id, @RequestBody @Valid Apply input) {
        return proposals.apply(scope(projectId), id, input);
    }

    @GetMapping("/editor-storage")
    public Object usage(@PathVariable long projectId) {
        return store.usage(scope(projectId));
    }

    @GetMapping("/previs-stages/{scene}")
    public Object stage(@PathVariable long projectId, @PathVariable long scene) {
        return proposals.stage(scope(projectId), scene, "PREVIS");
    }

    @PostMapping("/previs-stages/{scene}/release")
    public Object release(@PathVariable long projectId, @PathVariable long scene, @RequestBody @Valid Release input) {
        return proposals.release(scope(projectId), scene, "PREVIS", input);
    }

    @GetMapping("/writing-stages/{scene}/materials")
    public Object writingMaterials(@PathVariable long projectId, @PathVariable long scene, @RequestParam int version,
                                   @RequestParam(defaultValue = "0") int page) {
        return writing.materials(scope(projectId), scene, version, page);
    }

    @GetMapping("/writing-stages/{scene}/windows")
    public Object writingWindows(@PathVariable long projectId, @PathVariable long scene, @RequestParam int version,
                                 @RequestParam(defaultValue = "0") int page) {
        return writing.windows(scope(projectId), scene, version, page);
    }

    @GetMapping("/writing-stages/{scene}")
    public Object writingStage(@PathVariable long projectId, @PathVariable long scene) {
        return proposals.stage(scope(projectId), scene, "WRITING");
    }

    @PostMapping("/writing-stages/{scene}/release")
    public Object releaseWriting(@PathVariable long projectId, @PathVariable long scene, @RequestBody @Valid Release input) {
        return proposals.release(scope(projectId), scene, "WRITING", input);
    }

    @GetMapping("/requests/{id}")
    public Object lookup(@PathVariable long projectId, @PathVariable String id) {
        return commands.lookup(scope(projectId), id);
    }

    @GetMapping("/editor-events")
    public Object events(@PathVariable long projectId, @RequestParam(defaultValue = "0") long after) {
        return commands.feed(scope(projectId), after);
    }

    @PostMapping("/editor-jobs/analysis")
    public Object analyze(@PathVariable long projectId, @RequestBody @Valid Analysis input) {
        return jobs.start(scope(projectId), input);
    }

    @GetMapping("/editor-jobs")
    public Object jobs(@PathVariable long projectId, @RequestParam(required = false) String documentId,
                       @RequestParam(required = false) String after) {
        return jobs.list(scope(projectId), documentId, after);
    }

    @GetMapping("/editor-jobs/{id}")
    public Object job(@PathVariable long projectId, @PathVariable String id) {
        return jobs.get(scope(projectId), id);
    }

    @PostMapping("/editor-jobs/{id}/cancel")
    public Object cancel(@PathVariable long projectId, @PathVariable String id, @RequestBody @Valid Cancel input) {
        return jobs.cancel(scope(projectId), id, input);
    }

    @GetMapping("/documents/{id}/continuity")
    public Object continuity(@PathVariable long projectId, @PathVariable String id, @RequestParam int revision)
            throws IOException {
        return continuity.inspect(scope(projectId), id, revision);
    }

    @PostMapping("/documents/{id}/previs-frames")
    public Object bindFrame(@PathVariable long projectId, @PathVariable String id,
                            @RequestBody @Valid PrevisFrames.Request input) throws IOException {
        return frames.bind(scope(projectId), id, input);
    }

    @GetMapping("/documents/{id}/share-attachments")
    public Object attachments(@PathVariable long projectId, @PathVariable String id, @RequestParam int revision) {
        return shares.options(scope(projectId), id, revision);
    }

    @GetMapping("/documents/{id}/previs-package")
    public Object frameManifest(@PathVariable long projectId, @PathVariable String id, @RequestParam int revision) {
        return frames.manifest(scope(projectId), id, revision);
    }

    @GetMapping("/documents/{id}/previs-frames")
    public Object frameHistory(@PathVariable long projectId, @PathVariable String id,
                               @RequestParam int revision, @RequestParam long shotId) {
        return frames.history(scope(projectId), id, revision, shotId);
    }

    @PostMapping("/documents/{id}/previs-frames/{frameId}/material")
    public Object approveFrame(@PathVariable long projectId, @PathVariable String id, @PathVariable String frameId,
                               @RequestBody @Valid PrevisMaterials.Approval input) {
        return materials.approve(scope(projectId), id, frameId, input);
    }

    @GetMapping("/documents/{id}/previs-frames/{frameId}")
    public ResponseEntity<byte[]> previewFrame(@PathVariable long projectId, @PathVariable String id,
                                                @PathVariable String frameId) throws IOException {
        var attachment = frames.read(scope(projectId), id, frameId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(attachment.mime())).body(attachment.bytes());
    }

    @GetMapping("/documents/{id}/art-parent")
    public Object artParent(@PathVariable long projectId, @PathVariable String id) {
        return documents.artParent(scope(projectId), id);
    }

    @PostMapping("/documents/{id}/art-parent")
    public Object updateArtParent(@PathVariable long projectId, @PathVariable String id,
                                  @RequestBody @Valid ArtParentUpdate input) {
        return documents.updateArtParent(scope(projectId), id, input);
    }

    @PostMapping("/documents/{id}/art")
    public Object artwork(@PathVariable long projectId, @PathVariable String id, @RequestBody @Valid Artwork.Export input) {
        return artwork.submit(scope(projectId), id, input);
    }

    @GetMapping("/documents/{id}/art")
    public Object artHistory(@PathVariable long projectId, @PathVariable String id,
                             @RequestParam(defaultValue = "0") int offset) {
        return artwork.history(scope(projectId), id, offset);
    }

    @PostMapping("/documents/{id}/art-textures")
    public Object texture(@PathVariable long projectId, @PathVariable String id, @RequestBody @Valid Artwork.Texture input) {
        return artwork.texture(scope(projectId), id, input);
    }

    @PostMapping("/documents/{id}/art-inpaint")
    public Object inpaint(@PathVariable long projectId, @PathVariable String id,
                          @RequestBody @Valid Artwork.Inpaint input) throws IOException {
        return artwork.inpaint(scope(projectId), id, input);
    }

    @PostMapping("/documents/{id}/art-patches")
    public Object patchArt(@PathVariable long projectId, @PathVariable String id,
                           @RequestBody @Valid Artwork.Patch input) throws IOException {
        return artwork.patch(scope(projectId), id, input);
    }

    @GetMapping("/documents/{id}/revisions/{rev}/art-mask")
    public ResponseEntity<byte[]> artMask(@PathVariable long projectId, @PathVariable String id,
                                           @PathVariable int rev) throws IOException {
        return artPng(artwork.mask(scope(projectId), id, rev));
    }

    @GetMapping("/art/{id}/candidate")
    public ResponseEntity<byte[]> artCandidate(@PathVariable long projectId, @PathVariable String id) throws IOException {
        return artPng(artwork.candidate(scope(projectId), id));
    }

    private ResponseEntity<byte[]> artPng(byte[] bytes) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment").body(bytes);
    }

    @PostMapping("/art/{id}/publish")
    public Object publish(@PathVariable long projectId, @PathVariable String id, @RequestBody @Valid Artwork.Publish input) throws IOException {
        return artwork.publish(scope(projectId), id, input);
    }

    @GetMapping("/production/scenes/{id}")
    public Object scene(@PathVariable long projectId, @PathVariable String id, @RequestParam int version,
                        @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "1") int planPage) {
        return inbox.list(scope(projectId), new Version(id, version), page, planPage);
    }

    @GetMapping("/production/media")
    public Object media(@PathVariable long projectId, @RequestParam(defaultValue = "1") int page) {
        return inbox.media(scope(projectId), page);
    }

    @GetMapping("/agent-credentials")
    public Object credentials(@PathVariable long projectId) {
        return agents.options(scope(projectId));
    }

    @GetMapping("/documents/{id}/previs-remap")
    public Object compareMapping(@PathVariable long projectId, @PathVariable String id,
                                 @RequestParam int revision) throws IOException {
        return remap.compare(scope(projectId), id, revision);
    }

    @PostMapping("/documents/{id}/previs-remap")
    public Object remap(@PathVariable long projectId, @PathVariable String id,
                        @RequestBody @Valid PrevisRemap.Confirm input) throws IOException {
        return remap.create(scope(projectId), id, input);
    }

    @PostMapping("/documents/{id}/camera-invites")
    public Object invite(@PathVariable long projectId, @PathVariable String id,
                         @RequestBody @Valid StudioAgents.Invite input) throws IOException {
        return agents.invite(scope(projectId), id, input);
    }

    @PostMapping("/camera-invites/{id}/heartbeat")
    public Object heartbeat(@PathVariable long projectId, @PathVariable String id) {
        return agents.heartbeat(scope(projectId), id);
    }

    @PostMapping("/camera-invites/{id}/close")
    public Object closeInvite(@PathVariable long projectId, @PathVariable String id, @RequestParam boolean accept) {
        return agents.close(scope(projectId), id, accept);
    }

    @PostMapping("/h3/revoke")
    public Object revoke(@PathVariable long projectId, @RequestBody @Valid Version plan) {
        return plans.revoke(scope(projectId), plan);
    }

    @GetMapping("/production/appearances/{id}/usage")
    public Object usage(@PathVariable long projectId, @PathVariable String id, @RequestParam int version,
                        @RequestParam(defaultValue = "1") int page) {
        return inbox.usage(scope(projectId), new Version(id, version), page);
    }

    @GetMapping("/production/runs")
    public Object runs(@PathVariable long projectId, @RequestParam(required = false) String actor,
                       @RequestParam(required = false) String scene, @RequestParam(required = false) String state,
                       @RequestParam(required = false) Instant start, @RequestParam(required = false) Instant end,
                       @RequestParam(defaultValue = "1") int page) {
        return inbox.runs(scope(projectId), actor, scene, state, start, end, page);
    }

    @GetMapping("/h3/capabilities")
    public Object capabilities(@PathVariable long projectId) {
        return plans.capabilities(scope(projectId));
    }

    @GetMapping("/h3/previs")
    public Object previsOptions(@PathVariable long projectId, @RequestParam String sceneId,
                                @RequestParam int version, @RequestParam(required = false) String before) {
        return plans.previsOptions(scope(projectId), new Version(sceneId, version), before);
    }

    @GetMapping("/h3/review-models")
    public Object reviewOptions(@PathVariable long projectId) {
        return plans.reviewOptions(scope(projectId));
    }

    @GetMapping("/h3/plans/{id}")
    public Object resume(@PathVariable long projectId, @PathVariable String id) {
        return plans.resume(scope(projectId), id);
    }

    @GetMapping("/h3/plans/{id}/status")
    public Object planStatus(@PathVariable long projectId, @PathVariable String id) {
        return plans.status(scope(projectId), id);
    }

    @PostMapping("/h3/reference-clips")
    public Object slice(@PathVariable long projectId, @RequestBody @Valid H3References.Slice input) {
        return references.submit(scope(projectId), input);
    }

    @GetMapping("/h3/reference-clips")
    public Object clips(@PathVariable long projectId, @RequestParam String media,
                        @RequestParam(defaultValue = "2147483647") int before) {
        return references.history(scope(projectId), media, before);
    }

    @PostMapping("/h3/plans")
    public Object plan(@PathVariable long projectId, @RequestBody @Valid PlanRequest input) {
        return plans.plan(scope(projectId), input);
    }

    @PostMapping("/h3/confirmations")
    public Object confirm(@PathVariable long projectId, @RequestBody @Valid Preview input) {
        return plans.confirm(scope(projectId), input);
    }

    @PostMapping("/h3/takes")
    public Object submit(@PathVariable long projectId, @RequestBody @Valid Submit input) {
        return plans.submit(scope(projectId), input);
    }

    @PostMapping("/h3/takes/import")
    public Object register(@PathVariable long projectId, @RequestBody @Valid ImportTake input) {
        return plans.register(scope(projectId), input);
    }

    @GetMapping("/h3/takes/{id}")
    public Object take(@PathVariable long projectId, @PathVariable String id) {
        return inbox.detail(scope(projectId), id);
    }

    @GetMapping("/h3/takes/{id}/segments")
    public Object segments(@PathVariable long projectId, @PathVariable String id,
                           @RequestParam(defaultValue = "1") int page) {
        return inbox.segments(scope(projectId), id, page);
    }

    @PostMapping("/h3/segments/retry-plan")
    public Object retrySegment(@PathVariable long projectId, @RequestBody @Valid Version failed) {
        return plans.retrySegment(scope(projectId), failed);
    }

    @PostMapping("/h3/takes/recover")
    public Object recoverTake(@PathVariable long projectId, @RequestBody @Valid RecoverTake input) {
        return plans.recover(scope(projectId), input);
    }

    @PostMapping("/h3/takes/retry-analysis")
    public Object retryAnalysis(@PathVariable long projectId, @RequestBody @Valid Version input) {
        return plans.retryAnalysis(scope(projectId), input);
    }

    @PostMapping("/h3/takes/{id}/cancel")
    public Object cancelTake(@PathVariable long projectId, @PathVariable String id,
                           @RequestBody @Valid Cancel input) {
        return plans.cancel(scope(projectId), id, input);
    }

    @GetMapping("/h3/takes/{id}/cut-maps/{mapId}")
    public Object mapping(@PathVariable long projectId, @PathVariable String id, @PathVariable String mapId) {
        return inbox.mapping(scope(projectId), id, mapId);
    }

    @PostMapping("/h3/takes/{id}/cut-maps")
    public Object cuts(@PathVariable long projectId, @PathVariable String id,
                           @RequestBody @Valid Cuts input) {
        return selections.cuts(scope(projectId), id, input);
    }

    @GetMapping("/h3/takes/{id}/tracks")
    public Object tracks(@PathVariable long projectId, @PathVariable String id,
                         @RequestParam(defaultValue = "2147483647") int before) {
        return repairs.tracking(scope(projectId), id, before);
    }

    @PostMapping("/h3/takes/{id}/tracks")
    public Object track(@PathVariable long projectId, @PathVariable String id,
                        @RequestBody @Valid RegionTracking.Request input) {
        return repairs.track(scope(projectId), id, input);
    }

    @PostMapping("/h3/takes/{id}/repairs")
    public Object repair(@PathVariable long projectId, @PathVariable String id,
                         @RequestBody @Valid TakeRepairs.Request input) {
        return repairs.repair(scope(projectId), id, input);
    }

    @PostMapping("/selections")
    public Object select(@PathVariable long projectId, @RequestBody @Valid Selection input) {
        return selections.select(scope(projectId), input);
    }

    @PostMapping("/still-selections")
    public Object still(@PathVariable long projectId, @RequestBody @Valid StillSelection input) {
        return selections.still(scope(projectId), input);
    }

    @GetMapping("/selections/{id}/parts/{order}")
    public Object preview(@PathVariable long projectId, @PathVariable String id, @PathVariable int order) {
        return selections.preview(scope(projectId), id, order);
    }

    @GetMapping("/selections/{id}/parts/{order}/previs")
    public Object previsOrigin(@PathVariable long projectId, @PathVariable String id, @PathVariable int order,
                               @RequestParam int frame) {
        return selections.previs(scope(projectId), id, order, frame);
    }

    @GetMapping("/selections/{id}/history")
    public Object selectionHistory(@PathVariable long projectId, @PathVariable String id,
                                   @RequestParam(defaultValue = "2147483647") int before) {
        return stages.history(scope(projectId), id, before);
    }

    @PostMapping("/selection-stages")
    public Object stageAction(@PathVariable long projectId, @RequestBody @Valid StageAction input) {
        return stages.manage(scope(projectId), input);
    }

    @PostMapping("/selection-reviews")
    public Object review(@PathVariable long projectId, @RequestBody @Valid Review input) {
        return selections.review(scope(projectId), input);
    }

    @GetMapping("/production/tasks")
    public Object tasks(@PathVariable long projectId, @RequestParam String mode,
                        @RequestParam(defaultValue = "false") boolean across,
                        @RequestParam(defaultValue = "") String phase, @RequestParam(required = false) Integer episode,
                        @RequestParam(defaultValue = "") String scene, @RequestParam(defaultValue = "") String block,
                        @RequestParam(defaultValue = "") String after) {
        return workflow.tasks(scope(projectId), new TaskQuery(mode, across, phase, episode, scene.strip(), block), after);
    }

    @GetMapping("/production/stages")
    public Object workStages(@PathVariable long projectId, @RequestParam(required = false) String scene,
                             @RequestParam(required = false) String episode) {
        return workflow.desk(scope(projectId), scene, episode);
    }

    @GetMapping("/production/stages/{subject}/history")
    public Object workHistory(@PathVariable long projectId, @PathVariable String subject, @RequestParam int before) {
        return workflow.history(scope(projectId), subject, before);
    }

    @PostMapping("/production/stages")
    public Object workAction(@PathVariable long projectId, @RequestBody @Valid ProductionStages.Action input) {
        return workflow.execute(scope(projectId), input);
    }

    @GetMapping("/production/reconciliation")
    public Object reconcile(@PathVariable long projectId, @RequestParam(required = false) String after) {
        return records.reconcile(scope(projectId), after);
    }

    @GetMapping("/production/episodes/{id}/trial")
    public Object trial(@PathVariable long projectId, @PathVariable String id, @RequestParam int version) {
        return trial.report(scope(projectId), new Version(id, version));
    }

    @GetMapping("/production/episodes/{id}/history")
    public Object deliveries(@PathVariable long projectId, @PathVariable String id, @RequestParam int version,
                             @RequestParam String kind, @RequestParam int before) {
        return inbox.history(scope(projectId), new Version(id, version), kind, before);
    }

    @PostMapping("/production/subtitle-preview")
    public Object subtitlePreview(@PathVariable long projectId, @RequestBody @Valid SubtitleTrack.Preview input) {
        return subtitles.preview(scope(projectId), input);
    }

    @PostMapping("/production/timeline-preview")
    public ResponseEntity<?> timelinePreview(@PathVariable long projectId, @RequestBody @Valid Timeline input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(timelines.preview(scope(projectId), input));
    }

    @PostMapping("/timelines")
    public Object timeline(@PathVariable long projectId, @RequestBody @Valid Timeline input) {
        return timelines.save(scope(projectId), input);
    }

    @PostMapping("/timeline-decisions")
    public Object sign(@PathVariable long projectId, @RequestBody @Valid Signoff input) {
        return timelines.sign(scope(projectId), input);
    }

    @PostMapping("/exports")
    public Object export(@PathVariable long projectId, @RequestBody @Valid Export input) {
        return timelines.export(scope(projectId), input);
    }

    @GetMapping("/exports/{id}")
    public Object delivery(@PathVariable long projectId, @PathVariable String id) {
        return timelines.detail(scope(projectId), id);
    }

    @PostMapping("/exports/{id}/acceptance")
    public Object accept(@PathVariable long projectId, @PathVariable String id,
                           @RequestBody @Valid Accept input) {
        return timelines.accept(scope(projectId), id, input);
    }
}
