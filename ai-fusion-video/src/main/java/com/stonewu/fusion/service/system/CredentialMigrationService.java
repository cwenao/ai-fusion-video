package com.stonewu.fusion.service.system;

import java.nio.charset.StandardCharsets;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.mapper.system.CredentialMigrationMapper;
import com.stonewu.fusion.mapper.system.CredentialMigrationMapper.Field;
import com.stonewu.fusion.mapper.system.CredentialMigrationMapper.Entry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CredentialMigrationService {
    private final InteractiveAdmin admin;
    private final CredentialMigrationMapper mapper;
    private final CredentialCipher cipher;

    public static final class Counts {
        public long plaintext;
        public long encrypted;
        public long damaged;
        public long oversized;
        public long changed;
        public long conflicts;
    }

    @Transactional(propagation = Propagation.NEVER)
    public Map<String, Counts> migrate(boolean dryRun) {
        admin.require();
        if (!dryRun && !cipher.writeEnabled()) {
            throw new BusinessException(409, "请先启用配置加密写入");
        }
        var totals = new LinkedHashMap<String, Counts>();
        for (var field : Field.values()) {
            var counts = totals.computeIfAbsent(field.table, ignored -> new Counts());
            long after = Long.MIN_VALUE;
            while (true) {
                var rows = mapper.scan(field, after);
                for (var entry : rows) {
                    after = entry.id;
                    if (!entry.stored.isBlank() && (field != Field.SYSTEM || ConfigSecrets.sensitive(entry.configKey))) {
                        inspect(field, entry, counts, dryRun);
                    }
                }
                if (rows.size() < 100) {
                    break;
                }
            }
        }
        return totals;
    }

    private void inspect(Field field, Entry entry, Counts counts, boolean dryRun) {
        if (entry.stored.startsWith("enc:")) {
            try {
                cipher.read(entry.stored);
                counts.encrypted++;
            } catch (IllegalStateException invalid) {
                counts.damaged++;
            }
            return;
        }
        counts.plaintext++;
        if (entry.stored.getBytes(StandardCharsets.UTF_8).length
                > CredentialCipher.maxPlaintextBytes(field.capacity)) {
            counts.oversized++;
            return;
        }
        if (dryRun) {
            return;
        }
        String sealed = cipher.write(entry.stored);
        if (!entry.stored.equals(cipher.read(sealed))) {
            throw new BusinessException(500, "凭据加密校验失败");
        }
        if (mapper.replace(field, entry, sealed) != 1) {
            counts.conflicts++;
            return;
        }
        String stored = mapper.read(field, entry.id);
        if (!sealed.equals(stored)) {
            counts.conflicts++;
        } else if (!entry.stored.equals(cipher.read(stored))) {
            throw new BusinessException(500, "凭据回读校验失败");
        } else {
            counts.changed++;
        }
    }
}
