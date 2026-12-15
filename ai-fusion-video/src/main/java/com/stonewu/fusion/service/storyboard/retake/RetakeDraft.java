package com.stonewu.fusion.service.storyboard.retake;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;

final class RetakeDraft {
    record Scope(long projectId, long sceneId, long shotId, CanvasActor actor) {
        ResourceCommandContext context() {
            return ResourceCommandContext.user(actor, null);
        }
    }

    record Source(String mediaId, int version) {
        static Source of(MediaResource media) {
            return new Source(media.id(), media.version());
        }

        String url() {
            return MediaReference.of(mediaId);
        }
    }

    record Candidate(String id, Range target, int inFrame, Source source, Index index, String submissionId,
                     String taskId, ObjectNode plan) {
    }

    record CutList(Source base, Range work, List<Integer> cuts, Map<String, Source> sources, List<Edit> edits) {
    }

    record Verified(Source master, Source preview, Source poster, int frames, int audioPackets, long composeMillis) {
    }

    public String draftId = UUID.randomUUID().toString();
    public int draftVersion;
    public Source base;
    public Index index;
    public int expectedVersion;
    public Source current;
    public Range work;
    public List<Integer> cuts;
    public List<Candidate> candidates = new ArrayList<>();
    public List<Edit> edits = List.of();
    public String previewId;
    public String appliedId;
    public int adoptedFrames;
    public List<String> previews = new ArrayList<>();

    Candidate candidate(String id) {
        return candidates.stream().filter(c -> c.id().equals(id)).findFirst()
                .orElseThrow(() -> new BusinessException("请选择当前草稿的候选"));
    }

    void requireCurrent(ResourceSnapshot shot, Source source) {
        if (expectedVersion != shot.header().version() || !current.equals(source)) {
            throw new BusinessException(409, "分镜或底片已更换，草稿已保留，请重新核对版本");
        }
    }
}
