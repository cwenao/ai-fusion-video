package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionProtocol.*;
import static com.stonewu.fusion.service.production.ProductionStore.*;

@Component
@RequiredArgsConstructor
public class ProductionTimelines {
    @Autowired
    private ChargeLedgerService charges;

    @Autowired
    private DeliverySnapshotService snapshots;

    @Autowired
    private ArtifactProvenance provenance;

    private final HealthReviewBoundary health;
    private final ProductionStore db;
    private final ProductionScenes scenes;
    private final ShotSelections selections;
    private final ProductionStages stages;
    private final SubtitleTrack subtitles;
    private final TimelineAudio audioSources;
    private final TransactionTemplate transactions;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Span(Source source, int start, int end, long audioIn, long audioOut,
                       int fpsNum, int fpsDen, boolean keepAudio, Still still, String speed) {
        int frames() {
            int count = end - start;
            if (speed == null) {
                return count;
            }
            return switch (speed) {
                case "HALF" -> Math.multiplyExact(count, 2);
                case "DOUBLE" -> (count + 1) / 2;
                default -> throw invalid("请核对片段速度");
            };
        }

        long samples() {
            return speed == null ? audioOut - audioIn : Math.round(48000.0 * frames() * fpsDen / fpsNum);
        }

        Span retime(String value) {
            if (still != null || keepAudio) {
                throw invalid("仅独立配音的视频片段支持变速");
            }
            return new Span(source, start, end, audioIn, audioOut, fpsNum, fpsDen, false, null, value);
        }

        boolean adjacent(Span next) {
            return speed == null && next.speed == null && still == null && next.still == null && source.equals(next.source)
                    && end == next.start && keepAudio == next.keepAudio;
        }

        Span through(Span next) {
            return new Span(source, start, next.end, audioIn, next.audioOut, fpsNum, fpsDen, keepAudio, null, null);
        }
    }

    record Fade(int cutFrame, int frames) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Manifest(Timeline input, List<Version> approvals, List<Span> spans, List<Fade> fades,
                    String boardApproval, SubtitleTrack.Summary captions) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Delivery(Export request, Manifest manifest, PictureEdl.Listing listing, DeliverySnapshotService.Ticket ticket) {
        Delivery(Export request, Manifest manifest, PictureEdl.Listing listing) {
            this(request, manifest, listing, null);
        }
    }

    record Assembly(Manifest manifest, List<Span> edits) {
    }

    // PTS 以文件起点为零，轨道时间统一到 48 kHz。当前交付配置只接受恒定帧率的源。
    static Span span(ShotSelections.Resolved part, String policy) {
        var facts = part.measured();
        var region = part.region();
        var index = facts.index();
        String[] tb = index.timeBase().split("/");
        double tick = Double.parseDouble(tb[0]) / Double.parseDouble(tb[1]);
        double seconds = (double) facts.fpsDen() / facts.fpsNum();
        long origin = Long.parseLong(index.pts().getFirst());
        for (int i = region.inFrame(); i < region.outFrame(); i++) {
            long actual = Long.parseLong(index.pts().get(i)) - origin;
            if (Math.abs(actual * tick - i * seconds) > tick * 0.51) {
                throw invalid("当前交付配置仅支持恒定帧率原片");
            }
        }
        double offset = index.videoStartMs() / 1000;
        return new Span(facts.source(), region.inFrame(), region.outFrame(),
                Math.round(48000 * (offset + region.inFrame() * seconds)),
                Math.round(48000 * (offset + region.outFrame() * seconds)),
                facts.fpsNum(), facts.fpsDen(), !policy.equals("SEPARATE_TRACK") && !index.audioSampleRates().isEmpty(), null, null);
    }

    private Assembly build(Scope s, Timeline input, SubtitleTrack.Summary captions) {
        if (!input.profile().equals("H264_720P_48K")) {
            throw invalid("请选择可用的交付配置");
        }
        var shots = scenes.episodeShots(s, input.storyboardEpisode());
        if (shots.isEmpty()) {
            throw invalid("请先为本集添加镜头");
        }
        SelectionStages.gate(db, s, shots, true);
        var approvals = new ArrayList<Version>();
        var clips = new ArrayList<Clip>();
        var spans = new ArrayList<Span>();
        var originals = new HashMap<String, Span>();
        var used = new HashMap<String, Span>();
        var fixedSpeed = new HashSet<String>();
        for (String shot : shots) {
            var selected = db.latest(s, "SELECTION", shot, "APPROVED", "LOCKED");
            if (selected == null) {
                throw conflict("请完成本集全部镜头的审定");
            }
            approvals.add(ref(selected));
            var change = db.read(selected, Choice.class);
            var still = change.still();
            if (still != null) {
                selections.images(s, change);
                clips.add(new Clip(clips.size() + 1, ref(selected), 1, selected.getId()));
                originals.put(selected.getId(), new Span(still.background(), 0, still.frames(), 0, 2000L * still.frames(),
                        24, 1, false, still, null));
                continue;
            }
            for (var part : change.parts()) {
                var resolved = selections.part(s, change.shot(), part);
                if (!resolved.episode().id().equals(input.storyboardEpisode().id())) {
                    throw conflict("选片与目标集不一致");
                }
                var span = span(resolved, change.audioPolicy());
                if (!change.audioPolicy().equals("SEPARATE_TRACK")) {
                    fixedSpeed.add(part.regionId());
                }
                var previous = used.putIfAbsent(part.regionId(), span);
                if (previous != null) {
                    if (!previous.equals(span) || !clips.getLast().regionId().equals(part.regionId())) {
                        throw conflict("共享区间须相邻且使用相同的声音策略");
                    }
                    continue;
                }
                if (originals.values().stream().anyMatch(item -> item.source().equals(span.source())
                        && item.start() < span.end() && item.end() > span.start())) {
                    throw invalid("同一原片区间不可重复播放");
                }
                clips.add(new Clip(clips.size() + 1, ref(selected), part.partOrder(), part.regionId()));
                originals.put(part.regionId(), span);
            }
        }
        // 允许改变播放顺序，仍须逐项对应本集正式选段。同源共用范围只能在时间线上出现一次。
        if (input.videoSequence().stream().anyMatch(clip -> clip.speed() != null && fixedSpeed.contains(clip.regionId()))) {
            throw invalid("保留原声的选片不能变速，请先审定独立配音方案");
        }
        var edits = order(clips, originals, input.videoSequence());
        for (var span : edits) {
            if (!spans.isEmpty() && spans.getLast().adjacent(span)) {
                spans.add(spans.removeLast().through(span));
            } else {
                spans.add(span);
            }
        }
        if (spans.stream().anyMatch(item -> item.fpsNum() != spans.getFirst().fpsNum()
                || item.fpsDen() != spans.getFirst().fpsDen())) {
            throw invalid("请使用相同帧率的原片，静帧混剪需使用 24 帧每秒");
        }
        long length = spans.stream().mapToLong(Span::samples).sum();
        for (var audio : input.audioTracks()) {
            // 源出点已按该版本文件的实际采样校验。签署和交付时核对冻结的输入、媒体版本及内容摘要。
            db.verify(s, audio.media(), "AUDIO");
            provenance.requireFinal(audio.media().mediaId());
            if (audio.rate() != 48000 || audio.srcInSample() >= audio.srcOutSample()
                    || audio.timelineStartSample() > length - (audio.srcOutSample() - audio.srcInSample())) {
                throw invalid("请核对 48 kHz 音轨的取样和放置范围");
            }
            var envelope = audio.envelope();
            if (envelope != null && envelope.fadeInSamples() > audio.srcOutSample() - audio.srcInSample() - envelope.fadeOutSamples()) {
                throw invalid("淡入与淡出总长不能超过音轨片段");
            }
            if (envelope != null && envelope.points() != null) {
                long last = 0;
                for (var point : envelope.points()) {
                    if (point.offset() <= last || point.offset() >= audio.srcOutSample() - audio.srcInSample()) {
                        throw invalid("音量关键点须递增且位于所选音频片段内");
                    }
                    last = point.offset();
                }
            }
        }
        for (var sub : input.subtitles()) {
            if (!db.verify(s, sub, "TEXT").content().mimeType().equals("text/plain")) {
                throw invalid("请使用纯文本 SRT 或 WebVTT 字幕");
            }
        }
        if (input.subtitles().size() > 1 || spans.size() > 64) {
            throw invalid("当前交付配置支持一条字幕和最多 64 个连续片段");
        }
        if (captions != null && ((long) captions.lastMs() * 48 > length
                || input.subtitleSync() != null && input.subtitleSync().getLast().targetMs() * 48L >= length)) {
            throw invalid("字幕或画面锚点超出成片时长，请重新校时");
        }
        var lengths = edits.stream().map(Span::frames).toList();
        var fades = fades(input.dips(), input.videoSequence(), lengths);
        return new Assembly(new Manifest(input, approvals, spans, fades, stages.board(s), captions), edits);
    }

    static List<Span> order(List<Clip> approved, Map<String, Span> sources, List<Clip> order) {
        var remaining = new HashMap<String, Clip>();
        for (var clip : approved) {
            remaining.put(clip.regionId(), clip);
        }
        if (remaining.size() != approved.size() || order.size() != approved.size()) {
            throw conflict("请完整引用本集审定片段");
        }
        var result = new ArrayList<Span>();
        for (var clip : order) {
            var original = remaining.remove(clip.regionId());
            if (original == null || clip.order() != result.size() + 1 || !clip.selection().equals(original.selection())
                    || !clip.partOrder().equals(original.partOrder())) {
                throw conflict("播放顺序、片段或选片版本已变化，请重新编排");
            }
            var span = sources.get(clip.regionId());
            result.add(clip.speed() == null ? span : span.retime(clip.speed()));
        }
        return result;
    }

    // 转场按批准的原始片段边界定位。合并相邻同源片段只影响解码，不改变转场、字幕及音轨时间。
    private List<Fade> fades(List<Dip> dips, List<Clip> clips, List<Integer> lengths) {
        if (dips == null) {
            return null;
        }
        var result = new ArrayList<Fade>();
        int cut = 0;
        int previous = 0;
        for (int i = 0; i + 1 < clips.size() && result.size() < dips.size(); i++) {
            int before = lengths.get(i);
            cut += before;
            var dip = dips.get(result.size());
            if (!dip.fromRegion().equals(clips.get(i).regionId())) {
                previous = 0;
                continue;
            }
            if (!dip.toRegion().equals(clips.get(i + 1).regionId())
                    || previous + dip.frames() > before || dip.frames() >= lengths.get(i + 1)) {
                throw invalid("请核对相邻片段和转场长度，转场不可交叠");
            }
            result.add(new Fade(cut, dip.frames()));
            previous = dip.frames();
        }
        if (result.size() != dips.size()) {
            throw invalid("请按当前播放顺序选择不同的转场位置");
        }
        return result;
    }

    private void authorizeEdit(Scope s, Timeline input) {
        var project = db.access.project(s, true);
        if (!project.getEpoch().equals(input.editorEpoch())) {
            throw conflict("编辑器启用范围已变化，请重新打开时间线");
        }
        db.access.installed(project, "fusion.sequence", "proposal.create");
        if (!input.audioTracks().isEmpty()) {
            db.access.installed(project, "fusion.sound", "proposal.create");
        }
    }

    private void authorizePreview(Scope s, Timeline input) {
        var project = db.access.project(s, true);
        if (!project.getEpoch().equals(input.editorEpoch())) {
            throw conflict("编辑器启用范围已变化，请重新打开时间线");
        }
        db.access.installed(project, "fusion.sequence", "analysis.request");
        if (!input.audioTracks().isEmpty()) {
            db.access.installed(project, "fusion.sound", "analysis.request");
        }
    }

    // 只返回按交付规则合并的放映区间。音轨和字幕读取在事务外，预览不登记制品、清单、引用或工序流水。
    public Object preview(Scope s, Timeline input) {
        MediaIoBoundary.requireOutsideTransaction();
        authorizePreview(s, input);
        audioSources.validate(s, input.audioTracks());
        var cues = subtitles.cues(s, input);
        var captions = subtitles.summarize(cues);
        return transactions.execute(status -> {
            authorizePreview(s, input);
            requireRevision(s, input);
            var manifest = build(s, input, captions).manifest();
            return Map.of("digest", db.json.hash(manifest), "spans", manifest.spans(),
                    "fades", manifest.fades() == null ? List.of() : manifest.fades(), "cues", cues);
        });
    }

    private ProductionEntry requireRevision(Scope s, Timeline input) {
        var latest = db.latest(s, "TIMELINE", input.storyboardEpisode().id());
        if (sequence(latest) != input.expectedRevision()) {
            throw conflict("时间线已更新，请刷新");
        }
        return latest;
    }

    public Object save(Scope s, Timeline input) {
        if (!input.subtitles().isEmpty() || !input.audioTracks().isEmpty()) {
            MediaIoBoundary.requireOutsideTransaction();
            authorizeEdit(s, input);
            var previous = db.commands.replay(s, "timeline.save", input);
            if (previous.isPresent()) {
                return previous.get();
            }
        }
        audioSources.validate(s, input.audioTracks());
        var cues = subtitles.cues(s, input);
        var captions = subtitles.summarize(cues);
        return db.commands.write(s, "timeline.save", input, () -> authorizeEdit(s, input), () -> {
            String subject = input.storyboardEpisode().id();
            var latest = requireRevision(s, input);
            if (latest != null && input.audioTracks().isEmpty()
                    && !db.read(latest, Manifest.class).input().audioTracks().isEmpty()) {
                db.access.installed(db.access.project(s, true), "fusion.sound", "proposal.create");
            }
            var manifest = build(s, input, captions).manifest();
            health.observe(s.project(), "SUBTITLE", cues);
            var row = db.draft(s, "TIMELINE", subject, "PENDING", manifest);
            var ticket = snapshots.freezeEdit(s.project(), input.storyboardEpisode().number(), manifest);
            row.setDeliverySnapshotId(ticket.deliverySnapshotId());
            row.setSnapshotDigest(ticket.snapshotDigest());
            db.insert(row);
            stages.submitEdition(s, row, "EDIT", manifest.boardApproval());
            int slot = 0;
            for (var audio : input.audioTracks()) {
                db.pin(row, audio.media(), ++slot);
            }
            for (var sub : input.subtitles()) {
                db.pin(row, sub, ++slot);
            }
            return Map.of("timeline", new Version(row.getId(), row.getSequenceNo()), "manifestDigest", row.getDigest(),
                    "deliverySnapshot", Map.of("deliverySnapshotId", Long.toString(ticket.deliverySnapshotId()),
                            "snapshotDigest", ticket.snapshotDigest()), "blockingReasons", List.of());
        });
    }

    private record Verified(ProductionEntry row, Assembly assembly) {
    }

    private Verified verified(Scope s, Version ref, String digest, String state) {
        var row = db.get(s, "TIMELINE", ref.id());
        if (!row.getSequenceNo().equals(ref.version()) || !row.getDigest().equals(digest)
                || !row.getId().equals(db.latest(s, "TIMELINE", row.getSubjectId()).getId())) {
            throw conflict("交付清单已变化，请核对最新版");
        }
        if (!row.getStateCode().equals(state)) {
            throw conflict("请重新核对当前清单和签署状态");
        }
        var frozen = db.read(row, Manifest.class);
        var assembly = build(s, frozen.input(), frozen.captions());
        if (!db.json.hash(assembly.manifest()).equals(digest)) {
            throw conflict("交付清单已变化，请重新核对并签署");
        }
        return new Verified(row, assembly);
    }

    private DeliverySnapshotService.Ticket ticket(ProductionEntry row) {
        if (row.getDeliverySnapshotId() == null || row.getSnapshotDigest() == null) {
            throw new DeliverySnapshotService.Stale();
        }
        return new DeliverySnapshotService.Ticket(row.getDeliverySnapshotId(), row.getSnapshotDigest());
    }

    public Object sign(Scope s, Signoff input) {
        return db.commands.write(s, "timeline.sign", input, () -> db.access.manager(s), () -> {
            var prior = db.get(s, "TIMELINE", input.timeline().id());
            if ("APPROVE".equals(input.decision()) && "PENDING".equals(prior.getStateCode())) {
                snapshots.sign(s.project(), Long.parseLong(prior.getSubjectId()), ticket(prior),
                        input.manifestDigest(), s.user());
            }
            var row = verified(s, input.timeline(), input.manifestDigest(), "PENDING").row();
            stages.reviewEdition(s, row, "EDIT", input.decision(), input.reason());
            db.move(row, input.decision().equals("APPROVE") ? "SIGNED" : "RETURNED");
            return receipt(row);
        });
    }

    public Object export(Scope s, Export input) {
        return db.commands.write(s, "timeline.export", input, () -> db.access.manager(s), () -> {
            var prior = db.get(s, "TIMELINE", input.timeline().id());
            var ticket = snapshots.require(s.project(), Long.parseLong(prior.getSubjectId()), ticket(prior), input.manifestDigest());
            var checked = verified(s, input.timeline(), input.manifestDigest(), "SIGNED");
            var row = checked.row();
            var signed = stages.signed(s, row);
            var listing = listing(s, checked.assembly(), input);
            var delivery = db.draft(s, "EXPORT", row.getSubjectId(), "QUEUED",
                    new Delivery(input, checked.assembly().manifest(), listing, ticket));
            if (input.format().equals("MASTER")) {
                stages.submitEdition(s, delivery, "DELIVERY", signed);
            }
            delivery.setLeaseUntil(now());
            db.insert(delivery);
            if (listing != null && listing.master() != null) {
                // 槽位 1 由交付作业结算时绑定实际导出文件。
                db.pin(delivery, listing.master(), 2);
            }
            return receipt(delivery);
        });
    }

    private PictureEdl.Listing listing(Scope s, Assembly assembly, Export request) {
        Source master = null;
        if (request.format().equals("WAV_MIX") || request.format().equals("WAV_ORIGINAL")) {
            db.access.installed(db.access.project(s, true), "fusion.sound", "analysis.request");
            var manifest = assembly.manifest();
            var spans = manifest.spans();
            boolean mix = request.format().equals("WAV_MIX");
            if (spans.stream().noneMatch(Span::keepAudio) && (!mix || manifest.input().audioTracks().isEmpty())) {
                throw invalid(mix ? "签署清单中没有可混音的音轨" : "签署清单中没有保留视频原声的片段");
            }
            if (spans.stream().mapToLong(Span::samples).sum() > (MediaIntakeService.MAX_RESULT_BYTES - 4096) / 4) {
                throw invalid("双声道 WAV 超过交付文件大小限制，请缩短时间线");
            }
            return null;
        }
        if ("CMX_MASTER".equals(request.format())) {
            var row = db.latest(s, "EXPORT", assembly.manifest().input().storyboardEpisode().id(), "ACCEPTED");
            if (row == null || !db.read(row, Delivery.class).request().timeline().equals(request.timeline())) {
                throw conflict("请先签收本版母版");
            }
            master = db.json.read(row.getResultJson(), Source.class);
            db.verify(s, master, "VIDEO");
        } else if (!"CMX_SOURCE".equals(request.format())) {
            return null;
        }
        return PictureEdl.prepare(assembly, master);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = DeliverySnapshotService.Stale.class)
    public Delivery check(Scope s, ProductionEntry job) {
        charges.lockDispatch();
        db.access.manager(s);
        var data = db.read(job, Delivery.class);
        snapshots.require(s.project(), Long.parseLong(job.getSubjectId()), data.ticket(), data.request().manifestDigest());
        var timeline = verified(s, data.request().timeline(), data.request().manifestDigest(), "SIGNED");
        if (!data.manifest().equals(timeline.assembly().manifest())
                || !Objects.equals(listing(s, timeline.assembly(), data.request()), data.listing())) {
            throw conflict("清单或交付素材已变化，请重新导出");
        }
        var signed = stages.signed(s, timeline.row());
        if (signed != null && data.request().format().equals("MASTER")) {
            stages.verifyExport(s, job, signed);
        }
        return data;
    }

    public Object detail(Scope s, String id) {
        db.access.project(s, false);
        return receipt(db.get(s, "EXPORT", id));
    }

    public Object accept(Scope s, String id, Accept input) {
        return db.commands.write(s, "delivery.accept", List.of(id, input), () -> db.access.manager(s), () -> {
            var row = db.current(s, "EXPORT", new Version(id, input.revision()));
            var request = db.read(row, Delivery.class).request();
            if (!row.getStateCode().equals("READY") || !request.format().equals("MASTER")) {
                throw conflict("请选择已生成且待签收的母版");
            }
            var media = db.json.read(row.getResultJson(), Source.class);
            if (!media.sha256().equals(input.outputHash()) || !request.manifestDigest().equals(input.manifestDigest())) {
                throw conflict("请核对交付文件和清单摘要");
            }
            if (input.decision().equals("ACCEPT")) {
                check(s, row);
            }
            stages.reviewEdition(s, row, "DELIVERY", input.decision(), input.reason());
            if (input.decision().equals("ACCEPT")) {
                db.verify(s, media, "VIDEO");
                var previous = db.latest(s, "EXPORT", row.getSubjectId(), "ACCEPTED");
                if (previous != null) {
                    db.move(previous, "SUPERSEDED");
                }
                db.move(row, "ACCEPTED");
            } else {
                db.move(row, "RETURNED");
            }
            return receipt(row);
        });
    }
}
