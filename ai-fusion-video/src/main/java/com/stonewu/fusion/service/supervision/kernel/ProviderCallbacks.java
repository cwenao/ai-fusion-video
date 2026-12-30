package com.stonewu.fusion.service.supervision.kernel;

import org.springframework.dao.DuplicateKeyException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.entity.supervision.ProviderCallbackDedupe;
import com.stonewu.fusion.mapper.supervision.ProviderCallbackDedupeMapper;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class ProviderCallbacks {
    private final ChargeLedgerService charges;
    private final ProviderCallbackDedupeMapper receipts;
    private final SystemConfigMapper settings;
    private final CredentialCipher cipher;
    private final ProviderBilling billing;
    private final CanvasJson json;
    private final ObjectMapper mapper;

    public record Notice(String callbackId, String submissionKey, ChargeLedgerService.Bill bill) {
    }

    public Notice verify(String provider, String timestamp, String signature, String raw) {
        long seconds;
        try {
            seconds = Long.parseLong(timestamp);
        } catch (NumberFormatException invalid) {
            throw denied();
        }
        long now = Instant.now().getEpochSecond();
        if (!Long.toString(seconds).equals(timestamp) || signature == null || !provider.matches("api-[1-9][0-9]{0,18}") || seconds < now - 300 || seconds > now + 300
                || raw.length() > 16384 || !signature.matches("sha256=[0-9a-f]{64}")) {
            throw denied();
        }
        String key = "provider_callback_" + provider + "_secret";
        var row = settings.selectOne(Wrappers.<SystemConfig>lambdaQuery().eq(SystemConfig::getConfigKey, key));
        if (row == null || !key.equals(row.getConfigKey()) || row.getConfigValue() == null
                || !row.getConfigValue().startsWith("enc:v1:")) {
            throw denied();
        }
        String secret;
        try {
            secret = cipher.read(row.getConfigValue());
        } catch (IllegalStateException | IllegalArgumentException invalid) {
            throw denied();
        }
        if (secret.isBlank() || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw denied();
        }
        String expected = WebhookUrlValidator.signHmacSha256(secret, provider + "." + timestamp + "." + raw);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII))) {
            throw denied();
        }
        Notice notice;
        try {
            notice = mapper.readerFor(Notice.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .readValue(raw);
        } catch (JsonProcessingException invalid) {
            throw new BusinessException(400, "请核对回调正文格式");
        }
        if (notice == null || notice.callbackId() == null || !notice.callbackId().matches("[A-Za-z0-9._:-]{1,128}")
                || notice.submissionKey() == null || notice.submissionKey().isBlank() || notice.bill() == null) {
            throw new BusinessException(400, "请核对回调编号和账单");
        }
        return notice;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean accept(String provider, Notice notice) {
        charges.lockDispatch();
        var order = charges.find(notice.submissionKey());
        if (order == null || !provider.equals(order.getProviderCode())
                || !notice.submissionKey().equals(order.getSubmissionKey())) {
            throw denied();
        }
        // 与核销保持相同锁序。回调编号由数据库唯一键裁决，避免并发先查后插。
        charges.lockExisting(order);
        String digest = json.hash(notice);
        var record = new ProviderCallbackDedupe();
        record.setProviderCode(provider);
        record.setCallbackId(notice.callbackId());
        record.setSubmissionKey(order.getSubmissionKey());
        record.setPayloadDigest(digest);
        record.setReceivedAt(LocalDateTime.now());
        try {
            receipts.insert(record);
        } catch (DuplicateKeyException duplicate) {
            var prior = receipts.selectOne(Wrappers.<ProviderCallbackDedupe>lambdaQuery()
                    .eq(ProviderCallbackDedupe::getProviderCode, provider)
                    .eq(ProviderCallbackDedupe::getCallbackId, notice.callbackId()));
            if (!digest.equals(prior.getPayloadDigest())) {
                throw new BusinessException(409, "回调编号已关联其他账单");
            }
            return false;
        }
        billing.confirm(order.getProjectId(), order.getSubmissionKey(), notice.bill());
        return true;
    }

    private BusinessException denied() {
        return new BusinessException(403, "供应商回调校验失败");
    }
}
