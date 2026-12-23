package com.stonewu.fusion.dto.supervision.phase5a;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.stonewu.fusion.entity.supervision.phase5a.ActionSequenceStripEntity;
import com.stonewu.fusion.entity.supervision.phase5a.EpisodeScriptIrEntity;
import com.stonewu.fusion.entity.supervision.phase5a.ProviderGatewayHealthAuditEntity;
import com.stonewu.fusion.entity.supervision.phase5a.RunDeltaReviewPacketEntity;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public final class Phase5aContracts {
    private Phase5aContracts() {
    }

    // Jackson 默认会将 160.9 毫秒、5.5 轮转成整数，导致越界请求被接受。
    public static final class StrictInteger extends JsonDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                throw MismatchedInputException.from(parser, Integer.class, "请输入整数");
            }
            return parser.getIntValue();
        }
    }

    public static final class StrictLong extends JsonDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return parser.getLongValue();
            }
            // MCP 的 ID 在协议上是十进制字符串，禁止浮点截断和指数写法。
            if (parser.hasToken(JsonToken.VALUE_STRING) && parser.getText().matches("[1-9][0-9]{0,18}")) {
                try {
                    return Long.parseLong(parser.getText());
                } catch (NumberFormatException overflow) {
                    throw MismatchedInputException.from(parser, Long.class, "编号超过范围");
                }
            }
            throw MismatchedInputException.from(parser, Long.class, "请输入有效整数");
        }
    }

    public record AssetDeclaration(String type, String name) {
    }

    public record Block(String sceneCode, String blockType,
                        @JsonDeserialize(using = StrictLong.class) Long speakerCharacterId,
                        @JsonDeserialize(using = StrictLong.class) Long referencedSceneRigId,
                        List<AssetDeclaration> newAssetDeclarations, String visualActionText, String dialogueText,
                        @JsonDeserialize(using = StrictInteger.class) Integer estimatedDurationMs, String cliffhangerRefCode,
                        @JsonDeserialize(using = StrictInteger.class) Integer cliffhangerPayoffEpisodeNo) {
    }

    public record Compile(@JsonDeserialize(using = StrictLong.class) Long episodeId,
                          @JsonDeserialize(using = StrictInteger.class) Integer expectedVersion, Double targetDurationSec,
                          @JsonDeserialize(using = StrictInteger.class) Integer newCharacterBudgetMax,
                          @JsonDeserialize(using = StrictInteger.class) Integer newSceneBudgetMax,
                          @JsonDeserialize(using = StrictInteger.class) Integer newPropBudgetMax,
                          List<Block> blocks) {
    }

    public record Lock(@JsonDeserialize(using = StrictLong.class) Long episodeId,
                       @JsonDeserialize(using = StrictInteger.class) Integer scriptVersion) {
    }

    public record ScriptResult(EpisodeScriptIrEntity script, List<Block> blocks, List<String> violations,
                               List<AssetDeclaration> extractionDraft) {
    }

    public record Motion(@JsonDeserialize(using = StrictLong.class) Long shotId, String phase,
                         Double entryVectorDeg, Double exitVectorDeg,
                         Double momentumLevel, String cutBridgeType, String pose) {
    }

    public record TimeRemap(Double slowMoFactor, Double fastStepFactor, String animeStepCadence,
                            @JsonDeserialize(using = StrictInteger.class) Integer hitStopFreezeMs) {
    }

    public record Sequence(@JsonDeserialize(using = StrictLong.class) Long episodeId, String sequenceCode, String title,
                           List<Motion> shots, TimeRemap timeRemapSpec) {
    }

    public record Render(String sequenceCode, TimeRemap timeRemapSpec) {
    }

    public record Violation(Long fromShotId, Long toShotId, String reason, String suggestion) {
    }

    public record Review(@JsonDeserialize(using = StrictLong.class) Long runId,
                         @JsonDeserialize(using = StrictLong.class) Long workbenchSessionId, String stageCode,
                         @JsonDeserialize(using = StrictInteger.class) Integer roundNo,
                         String pinnedReviewerSessionId, Boolean resetReviewer, List<String> targetKeys,
                         String reviewVerdict) {
    }

    public record Evidence(List<String> unresolvedBlockers, Map<String, JsonNode> changedTargetsDiff,
                           Map<String, JsonNode> impactedLineageGateReceipts,
                           Map<String, String> unchangedPassedDigests) {
    }

    public record Gateway(String modality, String primaryProviderCode, String primaryModelCode,
                          String targetKind,
                          @JsonDeserialize(using = StrictLong.class) Long targetId,
                          @JsonDeserialize(using = StrictInteger.class) Integer attemptNo,
                          String outcomeType,
                          @JsonDeserialize(using = StrictLong.class) Long latencyMs,
                          String effectiveProviderCode, String effectiveModelCode,
                          @JsonDeserialize(using = StrictLong.class) Long retryModelId) {
    }

    public record Health(ProviderGatewayHealthAuditEntity audit, double rateLimitedRatio,
                         double safetyFalsePositiveRatio, long retryAfterMs, String retryTaskId) {
    }

    public record Overview(List<EpisodeScriptIrEntity> scripts, List<ActionSequenceStripEntity> sequences,
                           List<RunDeltaReviewPacketEntity> reviews, List<Health> channels) {
    }
}
