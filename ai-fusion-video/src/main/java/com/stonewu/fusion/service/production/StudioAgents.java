package com.stonewu.fusion.service.production;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.ArtifactStore;
import com.stonewu.fusion.service.editor.EditorPayloads;
import com.stonewu.fusion.service.editor.EditorDocuments;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.mcp.McpProjectFailure;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.*;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class StudioAgents {
    private final ProductionStore db;
    private final EditorDocuments documents;
    private final ArtifactStore artifacts;
    private final EditorPayloads payloads;
    private final ObjectProvider<McpProjectCredentials> providers;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Invite(@NotBlank String credentialId, @NotBlank String shotId,
                         @NotNull @PositiveOrZero Integer revision, @NotNull @Min(0) @Max(11) Integer view,
                         @Pattern(regexp = "STAGING") String scope) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Page(String session, Invite invite, Camera staging) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Camera(int view, Integer extras, String motion, String light) {
        public Camera {
            if (view < 0 || view > 11 || extras != null && (extras < 0 || extras > 8)
                    || motion != null && !Set.of("WALK", "WAVE", "TURN").contains(motion)
                    || light != null && !Set.of("WARM", "COOL").contains(light)) {
                throw invalid("请核对机位、群演人数、动作与灯光");
            }
        }

        boolean expanded() {
            return extras != null || motion != null || light != null;
        }
    }

    public Object options(Scope s) {
        db.access.project(s, true);
        var service = providers.getIfAvailable();
        if (service == null) {
            return Map.of("enabled", false, "items", List.of());
        }
        var items = service.list(Long.toString(s.project()), s.actor()).stream()
                .filter(item -> McpProjectCredentials.READ_WRITE.equals(item.scope()) && item.revokedAt() == null
                        && (item.expiresAt() == null || item.expiresAt().isAfter(Instant.now()))
                        && item.userId().equals(Long.toString(s.user()))
                        && Objects.equals(item.teamId(), Objects.toString(s.actor().teamId(), null)))
                .map(item -> Map.of("value", item.credentialId(), "label", item.label() + " · "
                        + item.credentialId().substring(0, 8))).toList();
        return Map.of("enabled", true, "items", items);
    }

    void credential(Scope s, String credentialId) {
        var service = providers.getIfAvailable();
        if (service == null) {
            throw denied();
        }
        try {
            service.requireDelegation(credentialId, s.project(), s.actor());
        } catch (McpProjectFailure failure) {
            throw denied();
        }
    }

    public Object invite(Scope s, String docId, Invite input) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var source = db.access.bound(s, docId, true);
        if (source.getPrivateDraft() || !source.getEditorId().equals("fusion.previs")) {
            throw denied();
        }
        var snapshot = documents.snapshot(s, docId, input.revision());
        var draft = payloads.parse(artifacts.read(s.project(), snapshot.contentDigest()));
        var staging = draft.path("positions").path(input.shotId()).path("staging");
        if (staging.path("view").asInt(-1) != input.view()) {
            throw conflict("请先保存当前镜头的机位");
        }
        var page = new Page(s.session(), input,
                "STAGING".equals(input.scope()) ? db.json.read(staging.toString(), Camera.class) : null);
        return db.commands.write(s, "camera.invite/" + docId, page, () -> {
            db.access.action(s, docId, "ai.suggest");
            credential(s, input.credentialId());
        }, () -> {
            var doc = db.access.document(s, docId, true);
            if (!doc.getHeadRev().equals(input.revision())) {
                throw conflict("请从共享预演的最新镜头发起协作");
            }
            var row = db.draft(s, "CAMERA", docId, "OPEN", page);
            row.setExpiresAt(now().plusSeconds(20));
            return view(db.insert(row));
        });
    }

    private boolean owns(Scope s, ProductionEntry row) {
        return row.getActorId() == s.user() && Objects.equals(row.getTeamId(), s.actor().teamId());
    }

    private Object view(ProductionEntry row) {
        var page = db.read(row, Page.class);
        var input = page.invite();
        var result = db.json.object(Map.of("pageId", row.getId(), "revision", input.revision(), "shotId", input.shotId(),
                "view", input.view(), "state", row.getStateCode()));
        if (page.staging() != null) {
            result.set("staging", db.json.object(page.staging()));
        }
        if (row.getResultJson() != null) {
            var suggestion = db.json.read(row.getResultJson(), Camera.class);
            result.put("suggestedView", suggestion.view());
            if (suggestion.expanded()) {
                result.set("suggestedStaging", db.json.object(suggestion));
            }
        }
        return result;
    }

    public Object list(Scope s, String docId, String credentialId) {
        credential(s, credentialId);
        var doc = db.access.document(s, docId, true);
        if (doc.getPrivateDraft()) {
            throw denied();
        }
        var pages = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getSubjectId, docId)
                .eq(ProductionEntry::getKindCode, "CAMERA").eq(ProductionEntry::getActorId, s.user())
                .eq(ProductionEntry::getProjectEpoch, db.access.project(s, true).getEpoch())
                .in(ProductionEntry::getStateCode, "OPEN", "SUGGESTED").gt(ProductionEntry::getExpiresAt, now())
                .orderByDesc(ProductionEntry::getSequenceNo).last("LIMIT 50"));
        return Map.of("items", pages.stream().filter(row -> {
            var page = db.read(row, Page.class);
            return owns(s, row) && page.invite().credentialId().equals(credentialId)
                    && doc.getHeadRev().equals(page.invite().revision())
                    && db.access.live(s, page.session(), row.getProjectEpoch(), docId);
        }).map(this::view).toList());
    }

    // 每次邀请只接收一次建议。纯机位调用保留原幂等摘要，混合建议必须在邀请时获得扩展许可。
    public Object suggest(Scope s, String credentialId, String id, int revision, Camera suggestion) {
        Object payload = suggestion.expanded() ? suggestion : suggestion.view();
        return db.commands.write(s, "camera.suggest", List.of(id, revision, payload, credentialId), () -> {
            credential(s, credentialId);
            var row = db.get(s, "CAMERA", id);
            if (!owns(s, row) || !db.read(row, Page.class).invite().credentialId().equals(credentialId)) {
                throw denied();
            }
            db.access.document(s, row.getSubjectId(), true);
        }, () -> {
            var row = db.get(s, "CAMERA", id);
            var page = db.read(row, Page.class);
            var bound = new Scope(s.project(), s.actor(), null, page.session(), row.getProjectEpoch());
            requireLive(bound, row);
            if (!row.getStateCode().equals("OPEN") || page.invite().revision() != revision) {
                throw conflict("本次邀请已使用或版本不一致，请刷新页面状态");
            }
            if (suggestion.expanded() && page.staging() == null) {
                throw denied();
            }
            row.setResultJson(db.json.write(suggestion));
            db.move(row, "SUGGESTED");
            return view(row);
        });
    }

    private void requireLive(Scope s, ProductionEntry row) {
        var page = db.read(row, Page.class);
        var doc = db.access.action(s, row.getSubjectId(), "ai.suggest");
        if (!owns(s, row) || !page.session().equals(s.session()) || !row.getProjectEpoch().equals(s.epoch())) {
            throw denied();
        }
        if (!row.getExpiresAt().isAfter(now()) || !doc.getHeadRev().equals(page.invite().revision())
                || !Set.of("OPEN", "SUGGESTED").contains(row.getStateCode())) {
            throw conflict("页面已断开或工程有更新，请重新邀请");
        }
    }

    public Object heartbeat(Scope s, String id) {
        var row = db.get(s, "CAMERA", id);
        requireLive(s, row);
        credential(s, db.read(row, Page.class).invite().credentialId());
        var time = now();
        int updated = db.entries.update(null, Wrappers.<ProductionEntry>lambdaUpdate()
                .eq(ProductionEntry::getId, id).gt(ProductionEntry::getExpiresAt, time)
                .in(ProductionEntry::getStateCode, "OPEN", "SUGGESTED")
                .set(ProductionEntry::getExpiresAt, time.plusSeconds(20)));
        if (updated != 1) {
            throw conflict("页面已断开，请重新邀请");
        }
        return view(row);
    }

    public Object close(Scope s, String id, boolean accept) {
        return db.commands.write(s, "camera.close", List.of(id, accept), () -> {
            var row = db.get(s, "CAMERA", id);
            db.access.bound(s, row.getSubjectId(), true);
            var page = db.read(row, Page.class);
            if (!owns(s, row) || !page.session().equals(s.session())) {
                throw denied();
            }
            if (accept) {
                credential(s, page.invite().credentialId());
            }
        }, () -> {
            var row = db.get(s, "CAMERA", id);
            if (accept) {
                requireLive(s, row);
                if (!row.getStateCode().equals("SUGGESTED")) {
                    throw conflict("请等待机位建议");
                }
            } else if (!Set.of("OPEN", "SUGGESTED").contains(row.getStateCode())) {
                return view(row);
            }
            db.move(row, accept ? "ACCEPTED" : "CLOSED");
            return view(row);
        });
    }
}
