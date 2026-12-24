package com.stonewu.fusion.common.security.ssrf;

import okhttp3.OkHttpClient;

import java.net.Proxy;
import java.net.UnknownHostException;

/** OkHttp 的应用拦截器与同步路由选择在同一线程。按请求绑定，禁止重定向携带认证头。 */
public final class OutboundHttp {
    private OutboundHttp() {
    }

    public static OkHttpClient publicResourceClient(OkHttpClient base) {
        return guard(base.newBuilder(), OutboundPolicy.PUBLIC_ONLY).build();
    }

    public static OkHttpClient.Builder guard(OkHttpClient.Builder builder, OutboundPolicy policy) {
        ThreadLocal<OutboundPolicy.Target> pinned = new ThreadLocal<>();
        return builder.followRedirects(false).followSslRedirects(false).proxy(Proxy.NO_PROXY)
                .dns(host -> {
                    var target = pinned.get();
                    if (target == null || !target.host().equals(OutboundPolicy.normalize(host))) {
                        throw new UnknownHostException("连接地址与已校验地址不一致");
                    }
                    return target.addresses();
                })
                .addInterceptor(chain -> {
                    var previous = pinned.get();
                    var request = chain.request();
                    pinned.set(policy.resolve(request.url().toString()));
                    try {
                        return chain.proceed(request);
                    } finally {
                        if (previous == null) {
                            pinned.remove();
                        } else {
                            pinned.set(previous);
                        }
                    }
                });
    }
}
