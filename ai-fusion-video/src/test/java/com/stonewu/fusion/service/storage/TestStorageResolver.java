package com.stonewu.fusion.service.storage;

import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;

import java.net.InetAddress;
import java.util.List;

/** 单元测试中的示例域名不依赖公网 DNS。真实出站路径由容器集成测试覆盖。 */
public final class TestStorageResolver {
    static final CredentialCipher CIPHER = new CredentialCipher(
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdee", true);
    public static final OutboundPolicy POLICY = new OutboundPolicy("127.0.0.1",
            host -> List.of(InetAddress.getByName("203.0.113.8")));

    private TestStorageResolver() {
    }

    public static ObjectStorageConfigResolver create() {
        return new ObjectStorageConfigResolver(new StorageProviderRegistry(), CIPHER, POLICY);
    }
}
