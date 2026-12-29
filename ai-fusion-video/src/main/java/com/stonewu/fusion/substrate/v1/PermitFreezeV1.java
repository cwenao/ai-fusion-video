package com.stonewu.fusion.substrate.v1;

import java.util.*;

// 依据 yinghuo-substrate dce79e50 的 Java 参考实现适配。
public final class PermitFreezeV1 {
    public enum Mode { RECLAIMABLE_ON_EXPIRY, FREEZE_ON_UNKNOWN_OUTCOME }
    private final Mode mode;
    private final String key;
    private long epoch, expiry, posts;
    private String state = "EMPTY", params, receipt, permit;
    private boolean locked, send;

    public PermitFreezeV1(Mode mode, String key) {
        this.mode = mode;
        this.key = key;
    }

    private Map<String, Object> confirmation() {
        String digest = CanonV1.sha256(CanonV1.canonical(Map.of("key", key, "params", params, "epoch", epoch)));
        return Map.of("purpose", "reconcile", "audience", "mp-tietu",
            "subjectDigest", "sha256:" + digest,
            "policyRef", Map.of("version", "1.0", "minimum", SignOffV1.SINGLE));
    }

    public String apply(Map<String, Object> event, Map<String, Object> trust) {
        String op = (String)event.get("op");
        long now = CanonV1.integer(event.get("now")), next = CanonV1.integer(event.get("epoch"));
        if ("claim".equals(op)) {
            String input = Objects.requireNonNull((String)event.get("params"));
            if (params != null && !params.equals(input)) {
                return "REJECTED_CONFLICT";
            }
            if ("ACCEPTED".equals(state)) {
                return "REPLAY";
            }
            if ("CLOSED".equals(state)) {
                return "CLOSED";
            }
            if (epoch > 0 && mode == Mode.FREEZE_ON_UNKNOWN_OUTCOME) {
                return "FROZEN";
            }
            if (locked && now < expiry) {
                return "BUSY";
            }
            if (next != epoch + 1) {
                return "EXECUTION_SUPERSEDED";
            }
            long until = CanonV1.integer(event.get("until"));
            if (until <= now) {
                return "REJECTED_CONFLICT";
            }
            epoch = next;
            params = input;
            expiry = until;
            state = "IN_PROGRESS";
            locked = true;
            return "CLAIMED";
        }
        if (!locked || next != epoch) {
            return "EXECUTION_SUPERSEDED";
        }
        if (mode == Mode.RECLAIMABLE_ON_EXPIRY) {
            if ("accept".equals(op)) {
                receipt = Objects.requireNonNull((String)event.get("receipt"));
                locked = false;
                return state = "ACCEPTED";
            }
            if ("fail".equals(op)) {
                locked = false;
                return state = "FAILED";
            }
            return "REJECTED_CONFLICT";
        }
        switch (op) {
            case "intent" -> {
                if (state.equals("IN_PROGRESS")) {
                    permit = key + "." + epoch;
                    return state = "REGISTERED";
                }
            }
            case "consume" -> {
                if (permit != null && permit.equals(event.get("permit"))) {
                    permit = null;
                    send = true;
                    return state = "CONSUMED";
                }
            }
            case "post" -> {
                if (send) {
                    posts++;
                    send = false;
                    state = "IN_FLIGHT";
                    return "SENT";
                }
            }
            case "crash" -> {
                send = false;
                return "CRASHED";
            }
            case "restart", "5xx", "timeout", "unknown" -> {
                send = false;
                permit = null;
                state = "PENDING_RECONCILE";
                return "FROZEN";
            }
            case "confirm", "remote_match" -> {
                if (state.equals("PENDING_RECONCILE")) {
                    if (op.equals("confirm") && SignOffV1.authenticate(
                            CanonV1.map(event.getOrDefault("envelope", Map.of())), confirmation(), trust, now) == null) {
                        return "REJECTED_FORBIDDEN";
                    }
                    locked = false;
                    return state = "CLOSED";
                }
            }
        }
        return "REJECTED_CONFLICT";
    }

    public Map<String, Object> snapshot(String result) {
        var out = new HashMap<String, Object>();
        out.put("result", result);
        out.put("state", state);
        out.put("epoch", epoch);
        out.put("locked", locked);
        out.put("posts", posts);
        out.put("receipt", receipt);
        out.put("permit", permit);
        return out;
    }
}
