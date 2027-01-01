package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.kernel.BurnRateBreaker;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase4b.Phase4bOwnershipHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SeasonCockpit {
    private final Phase4bOwnershipHelper boards;
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final SeasonEpisodeDagNodeMapper nodes;
    private final ChargeReservationMapper charges;
    private final EpisodeBudgetBucketMapper wallets;
    private final ProjectBudgetMapper budgets;
    private final BurnRateBreaker breaker;
    private final HealthReviewBoundary compliance;
    private final MediaResourceMapper media;
    private final ProjectMapper projects;
    private final StoryboardItemMapper shotRows;

    public record Modality(long cloudVideoShots, long bTier25dShots, long unverifiedShots,
                           double cloudVideoSeconds, double bTier25dSeconds,
                           Double cloudVideoRatio, Double bTier25dRatio) {
    }

    public record Wallet(int episodeNumber, int allocated, int spent, int remaining, long settled, long accrued) {
    }

    public record Billing(Map<String, Long> watermark, List<Wallet> wallets, long allocated, long spent,
                          long remaining, Integer projectLimit, Integer unbucketedSpent, boolean conserved) {
    }

    public record Stage(String phase, String status) {
    }

    public record Episode(long episodeId, int episodeNumber, String title, Long batchId, List<Stage> stages,
                          String phase, long completed, long total, Wallet wallet, Modality modality) {
    }

    public record Pulse(List<Episode> episodes, Billing billing, BurnRateBreaker.Watermark hourlyBurn,
                        Modality modality, HealthReviewBoundary.Status compliance) {
    }

    record Season(List<StoryboardEpisode> episodes, List<StoryboardItem> shots, Map<String, MediaResourceEntity> media) {
    }

    static String source(StoryboardItem shot) {
        return mediaId(Phase2aManagedMediaHelper.shotVideoReference(shot));
    }

    private static String mediaId(String ref) {
        return MediaReference.managed(ref) ? MediaReference.id(ref) : ref;
    }

    Season load(long project) {
        access.requireProject(project, actors.current());
        var episodes = boards.listProjectEpisodes(project);
        var shots = new ArrayList<StoryboardItem>();
        for (var episode : episodes) {
            for (var shot : shotRows.episodeShots(episode.getId())) {
                if (episode.getStoryboardId().equals(shot.getStoryboardId())) {
                    shot.setStoryboardEpisodeId(episode.getId());
                    shots.add(shot);
                }
            }
        }
        var ids = shots.stream().map(SeasonCockpit::source).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<String, MediaResourceEntity> files = ids.isEmpty() ? Map.of() : media.selectList(
                Wrappers.<MediaResourceEntity>lambdaQuery().eq(MediaResourceEntity::getProjectId, project)
                        .eq(MediaResourceEntity::getState, "READY").in(MediaResourceEntity::getId, ids)).stream()
                .collect(Collectors.toMap(MediaResourceEntity::getId, Function.identity()));
        return new Season(episodes, shots, files);
    }

    static Modality modality(List<StoryboardItem> shots, Map<String, MediaResourceEntity> files, Set<String> cloudOutputs) {
        var cloudIds = cloudOutputs.stream().map(SeasonCockpit::mediaId).collect(Collectors.toSet());
        long cloud = 0;
        long local = 0;
        long cloudFrames = 0;
        long localFrames = 0;
        for (var shot : shots) {
            String ref = source(shot);
            var file = ref == null ? null : files.get(ref);
            if (file == null || !"VIDEO".equals(file.getMediaKind())
                    || shot.getDuration() == null && file.getDurationMs() == null) {
                continue;
            }
            double seconds = shot.getDuration() == null ? file.getDurationMs() / 1000.0 : shot.getDuration().doubleValue();
            if (seconds <= 0) {
                continue;
            }
            int frames = ShotFrames.of(seconds, 24).frames();
            if (file.getRequestId() != null && file.getRequestId().startsWith("p3b-25d-")) {
                local++;
                localFrames += frames;
            } else if (cloudIds.contains(ref)) {
                cloud++;
                cloudFrames += frames;
            }
        }
        double total = cloudFrames + localFrames;
        return new Modality(cloud, local, shots.size() - cloud - local, cloudFrames / 24.0, localFrames / 24.0,
                total == 0 ? null : cloudFrames / total, total == 0 ? null : localFrames / total);
    }

    private static long units(List<ChargeReservation> rows, String state) {
        return rows.stream().filter(r -> state.equals(r.getStatus())).mapToLong(r -> "SETTLED".equals(state)
                ? r.getActualUnits() : r.getAccruedUnits()).sum();
    }

    private Billing billing(long project) {
        var pool = budgets.selectOne(Wrappers.<ProjectBudgetEntity>lambdaQuery().eq(ProjectBudgetEntity::getProjectId, project));
        var rows = charges.selectList(Wrappers.<ChargeReservation>lambdaQuery()
                .select(ChargeReservation::getBucketId, ChargeReservation::getStatus,
                        ChargeReservation::getActualUnits, ChargeReservation::getAccruedUnits)
                .eq(ChargeReservation::getProjectId, project).in(ChargeReservation::getStatus, "SETTLED", ChargeLedgerService.ACCRUED));
        var grouped = rows.stream().filter(r -> r.getBucketId() != null).collect(Collectors.groupingBy(ChargeReservation::getBucketId));
        var items = wallets.selectList(Wrappers.<EpisodeBudgetBucket>lambdaQuery()
                .eq(EpisodeBudgetBucket::getProjectId, project).orderByAsc(EpisodeBudgetBucket::getEpisodeNumber))
                .stream().map(w -> {
                    var ledger = grouped.getOrDefault(w.getId(), List.of());
                    return new Wallet(w.getEpisodeNumber(), w.getAllocatedUnits(), w.getConsumedUnits(),
                            w.getAllocatedUnits() - w.getConsumedUnits(), units(ledger, "SETTLED"), units(ledger, ChargeLedgerService.ACCRUED));
                }).toList();
        long allocated = items.stream().mapToLong(Wallet::allocated).sum();
        long spent = items.stream().mapToLong(Wallet::spent).sum();
        long remaining = items.stream().mapToLong(Wallet::remaining).sum();
        boolean conserved = pool != null && allocated + pool.getConsumedUnits() <= pool.getMaxComputeUnits()
                && allocated == spent + remaining && items.stream().allMatch(w -> w.remaining() >= 0 && w.spent() >= 0)
                && allocated == wallets.allocated(project) && spent == wallets.spent(project);
        return new Billing(Map.of("SETTLED", units(rows, "SETTLED"), ChargeLedgerService.ACCRUED,
                units(rows, ChargeLedgerService.ACCRUED)), items, allocated, spent, remaining,
                pool == null ? null : pool.getMaxComputeUnits(), pool == null ? null : pool.getConsumedUnits(), conserved);
    }

    @Transactional(readOnly = true)
    public Pulse pulse(long project) {
        var season = load(project);
        var ledger = billing(project);
        var cloud = new HashSet<>(projects.cloudVideos(project));
        var phases = nodes.selectList(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaQuery()
                .eq(SeasonEpisodeDagNodeEntity::getProjectId, project).isNotNull(SeasonEpisodeDagNodeEntity::getEpisodeId)
                .orderByDesc(SeasonEpisodeDagNodeEntity::getBatchId).orderByAsc(SeasonEpisodeDagNodeEntity::getId))
                .stream().collect(Collectors.groupingBy(SeasonEpisodeDagNodeEntity::getEpisodeId));
        var shots = season.shots().stream().collect(Collectors.groupingBy(StoryboardItem::getStoryboardEpisodeId));
        var episodes = season.episodes().stream().map(ep -> {
            var dag = phases.getOrDefault(ep.getId(), List.of());
            Long batch = dag.isEmpty() ? null : dag.getFirst().getBatchId();
            var stages = dag.stream().filter(n -> batch.equals(n.getBatchId()))
                    .map(n -> new Stage(n.getStageCode(), n.getStatus())).toList();
            var pending = stages.stream().filter(s -> !"SUCCEEDED".equals(s.status())).toList();
            String phase = stages.isEmpty() ? "UNSCHEDULED" : pending.isEmpty() ? "SUCCEEDED" : pending.getFirst().phase();
            var wallet = ledger.wallets().stream().filter(w -> ep.getEpisodeNumber() == w.episodeNumber()).findFirst().orElse(null);
            return new Episode(ep.getId(), ep.getEpisodeNumber(), ep.getTitle(), batch, stages, phase,
                    stages.size() - pending.size(), stages.size(), wallet,
                    modality(shots.getOrDefault(ep.getId(), List.of()), season.media(), cloud));
        }).toList();
        return new Pulse(episodes, ledger, breaker.status(project), modality(season.shots(), season.media(), cloud),
                compliance.readOnly(project));
    }
}
