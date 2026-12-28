package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.supervision.BusinessIntent;
import com.stonewu.fusion.mapper.supervision.BusinessIntentMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/** 唯一索引跨实例仲裁。本机并发调用共享已提交的回执，等待期间不占连接。 */
@Service
@RequiredArgsConstructor
public class BusinessIntentLedger {
    private final BusinessIntentMapper rows;
    private final CanvasJson json;
    private final Map<Key, CompletableFuture<Void>> pending = new ConcurrentHashMap<>();

    private record Key(long project, String intent) {
    }

    public static boolean paid(String operation) {
        return Set.of("fusion_storyboard_video_generate", "fusion_storyboard_video_batch_generate",
                "fusion_asset_image_generate", "fusion_asset_image_batch_generate",
                "fusion_dialogue_tts_submit", "fusion_storyboard_frame_generate",
                "fusion_storyboard_retake_generate", "fusion_production_execute").contains(operation);
    }

    private String digest(String operation, ObjectNode body) {
        var params = body.deepCopy();
        params.remove("businessIntentKey");
        String family = operation.replace("_batch_generate", "_generate");
        if (family.equals("fusion_storyboard_video_generate") || family.equals("fusion_asset_image_generate")) {
            String field = family.contains("video") ? "shotId" : "assetItemId";
            var targets = new TreeSet<String>();
            if (params.has(field)) {
                targets.add(params.remove(field).asText());
            } else {
                params.remove(field + "s").forEach(id -> {
                    if (!targets.add(id.asText())) {
                        throw SupervisionException.invalid("生成目标不能重复");
                    }
                });
            }
            params.put("regenerate", params.path("regenerate").asBoolean(false));
            return json.hash(targets.stream().map(id -> json.hash(List.of(family, id, params))).toList());
        }
        return json.hash(List.of(family, params));
    }

    public ObjectNode execute(long project, String principal, String operation, String request, ObjectNode body,
                              Supplier<ObjectNode> submit) {
        MediaIoBoundary.requireOutsideTransaction();
        var family = operation.replace("_batch_generate", "_generate");
        String key = body.has("businessIntentKey") ? body.get("businessIntentKey").asText()
                : "derived/" + json.hash(List.of(principal, family, request));
        var identity = new Key(project, key);
        String digest = digest(operation, body);
        var done = new CompletableFuture<Void>();
        var current = pending.putIfAbsent(identity, done);
        if (current != null) {
            try {
                current.get(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw busy();
            } catch (TimeoutException | ExecutionException timeout) {
                throw busy();
            }
            return replay(identity, principal, digest, operation, request, false, submit);
        }
        try {
            var row = new BusinessIntent();
            row.setBusinessIntentKey(key);
            row.setProjectId(project);
            row.setPrincipalKey(principal);
            row.setParamDigest(digest);
            row.setRequestDigest(json.hash(List.of(operation, request)));
            row.setStatus("IN_PROGRESS");
            row.setCreatedAt(LocalDateTime.now());
            row.setUpdatedAt(row.getCreatedAt());
            try {
                rows.insert(row);
            } catch (DuplicateKeyException duplicate) {
                return replay(identity, principal, digest, operation, request, true, submit);
            }
            return send(row, submit);
        } finally {
            done.complete(null);
            pending.remove(identity, done);
        }
    }

    private ObjectNode replay(Key key, String principal, String digest, String operation, String request,
                              boolean retry, Supplier<ObjectNode> submit) {
        var row = rows.selectOne(Wrappers.<BusinessIntent>lambdaQuery().eq(BusinessIntent::getProjectId, key.project())
                .eq(BusinessIntent::getBusinessIntentKey, key.intent()));
        // 并发首插可能在事务提交前失败，等待者此时尚无可重放的持久化回执。
        if (row == null) {
            throw busy();
        }
        if (!row.getParamDigest().equals(digest)) {
            String code = key.intent().startsWith("derived/") ? "IDEMPOTENCY_PARAM_DRIFT" : "BUSINESS_INTENT_CONFLICT";
            throw new SupervisionException(409, code, "业务意图参数已变化，请核对原提交", Map.of());
        }
        if (!row.getPrincipalKey().equals(principal)) {
            throw new SupervisionException(403, "ACCESS_DENIED", "请使用原提交身份查询回执", Map.of());
        }
        if ("ACCEPTED".equals(row.getStatus())) {
            var receipt = json.read(row.getReceiptJson(), ObjectNode.class);
            if (paid(operation)) {
                receipt.put("replayed", true);
            } else {
                ((ObjectNode) receipt.required("data")).put("replayed", true);
            }
            return receipt;
        }
        // 失败只能以同一原始入口、原请求号重入下层幂等协议，未知执行结果不自动接管。
        if (retry && "REJECTED".equals(row.getStatus())
                && row.getRequestDigest().equals(json.hash(List.of(operation, request)))
                && transition(row, "REJECTED", "IN_PROGRESS", null)) {
            return send(row, submit);
        }
        throw busy();
    }

    private ObjectNode send(BusinessIntent row, Supplier<ObjectNode> submit) {
        ObjectNode result;
        try {
            result = submit.get();
        } catch (RuntimeException failure) {
            // 仅已明确拒绝的业务请求可按原请求重入，网络中断和非预期异常保留占位。
            if (failure instanceof BusinessException rejected && rejected.getCode() < 500) {
                transition(row, "IN_PROGRESS", "REJECTED", null);
            }
            throw failure;
        }
        if (!transition(row, "IN_PROGRESS", "ACCEPTED", json.write(result))) {
            throw busy();
        }
        return result;
    }

    private boolean transition(BusinessIntent row, String from, String to, String receipt) {
        return rows.update(null, Wrappers.<BusinessIntent>lambdaUpdate().eq(BusinessIntent::getId, row.getId())
                .eq(BusinessIntent::getStatus, from).set(BusinessIntent::getStatus, to)
                .set(BusinessIntent::getUpdatedAt, LocalDateTime.now())
                .set(BusinessIntent::getReceiptJson, receipt)) == 1;
    }

    private SupervisionException busy() {
        return new SupervisionException(409, "REQUEST_IN_PROGRESS", "提交处理中，请稍后查询", Map.of());
    }
}
