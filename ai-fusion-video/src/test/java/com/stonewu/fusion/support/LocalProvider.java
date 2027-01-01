package com.stonewu.fusion.support;

import com.stonewu.fusion.common.security.ssrf.OutboundHttp;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.ApiConfig;
import okhttp3.OkHttpClient;

/** 只有显式启动本地供应商或代理的测试才放行回环，普通引用下载不继承此策略。 */
public final class LocalProvider {
    private static final OutboundPolicy LOOPBACK = new OutboundPolicy("127.0.0.1/32,::1/128,localhost");

    private LocalProvider() {
    }

    public static ApiConfig.ApiConfigBuilder builder() {
        return ApiConfig.builder().outboundPolicy(LOOPBACK).comfyUiPolicy(LOOPBACK);
    }

    public static OkHttpClient client() {
        return OutboundHttp.guard(new OkHttpClient.Builder(), LOOPBACK).build();
    }
}
