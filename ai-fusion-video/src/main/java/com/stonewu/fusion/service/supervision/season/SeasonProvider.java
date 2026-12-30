package com.stonewu.fusion.service.supervision.season;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;

import java.util.List;
import java.util.Map;

public interface SeasonProvider {
    enum Action {
        VIEW_AWARE_REF_PACK_COMPILE, STORYBOARD_FRAME_GENERATE, DIALOGUE_TTS_SUBMIT, VOCAL_ACTING_SCORE_UPSERT,
        VOCAL_PROSODY_EMOTION_GATE, SHOT_B_TIER_25D_RENDER, VIDEO_PROMPT_COMPILE, SHOT_TIER_CLASSIFY_AND_ROUTE,
        PERFORMANCE_DIALOGUE_ROUTE, PERFORMANCE_LIPSYNC_VERIFY,
        MEDIA_PRECHECK_RUN, VLM_CRITIC_EVALUATE, STORYBOARD_VIDEO_GENERATE, GENERATION_GET
    }

    Map<String, Long> models();

    String visionVersion();

    List<String> storyBlockers(long project, long script, StoryboardEpisode episode);

    void lockRoutes(long project, JsonNode artifacts);

    ObjectNode perform(long project, ExecutionPrincipal principal, Action action, ObjectNode args);
}
