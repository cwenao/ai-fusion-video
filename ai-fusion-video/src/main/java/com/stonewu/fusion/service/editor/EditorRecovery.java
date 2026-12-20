package com.stonewu.fusion.service.editor;

import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

/** 仅向当前工程的可写会话提供密钥。回复不进入命令回执、工程、视图端口或持久化会话。 */
@Component
public final class EditorRecovery {
    private final EditorAccess access;
    private final Set<Long> allowed;
    private final SecretKeySpec master;

    EditorRecovery(EditorAccess access, @Value("${app.editor.recovery-projects:}") Set<Long> allowed,
                   @Value("${app.editor.recovery-secret:}") String encoded) {
        this.access = access;
        this.allowed = Set.copyOf(allowed);
        if (allowed.isEmpty()) {
            master = null;
            return;
        }
        byte[] bytes = Base64.getDecoder().decode(encoded);
        if (bytes.length != 32) {
            throw new IllegalArgumentException("启用草稿恢复需要配置独立的 32 字节密钥");
        }
        master = new SecretKeySpec(bytes, "HmacSHA256");
    }

    public Map<String, Object> grant(Scope scope, String docId) {
        var doc = access.bound(scope, docId, true);
        if (!allowed.contains(scope.project())) {
            return Map.of("enabled", false);
        }
        String identity = String.join("/", "fusion-recovery-v1", Long.toString(scope.project()),
                String.valueOf(scope.actor().teamId()), Long.toString(scope.user()), docId, doc.getEditorVersion());
        return Map.of("enabled", true, "bucket", derive("index/" + identity), "key", derive("data/" + identity));
    }

    private String derive(String context) {
        try {
            var hmac = Mac.getInstance("HmacSHA256");
            hmac.init(master);
            return Base64.getEncoder().encodeToString(hmac.doFinal(context.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException cause) {
            throw new IllegalStateException("无法读取本地恢复权限", cause);
        }
    }
}
