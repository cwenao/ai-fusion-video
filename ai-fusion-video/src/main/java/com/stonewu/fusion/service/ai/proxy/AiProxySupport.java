package com.stonewu.fusion.service.ai.proxy;

import cn.hutool.core.util.StrUtil;
import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.javanet.ConnectionFactory;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.auth.http.HttpTransportFactory;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.security.ssrf.OutboundAddressResolver;
import com.stonewu.fusion.common.security.ssrf.OutboundHttp;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.service.generation.transport.GenerationHttpRequestFactory;
import com.stonewu.fusion.entity.ai.ApiConfig;
import io.agentscope.core.model.transport.HttpTransportConfig;
import io.agentscope.core.model.transport.OkHttpTransport;
import io.agentscope.core.model.transport.ProxyConfig;
import io.agentscope.core.model.transport.ProxyType;
import io.netty.channel.ChannelOption;
import okhttp3.OkHttpClient;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;
import reactor.netty.transport.ProxyProvider;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.time.Duration;
import java.util.Locale;
import java.util.Base64;
import java.nio.charset.StandardCharsets;

/**
 * AI 提供商出站代理工具。
 * <p>
 * 代理配置挂在 {@link ApiConfig} 上，便于按不同供应商使用不同线路。
 */
public final class AiProxySupport {

    public static final String TYPE_NONE = "none";
    public static final String TYPE_HTTP = "http";
    public static final String TYPE_SOCKS5 = "socks5";

    private AiProxySupport() {
    }

    public static String normalizeProxyType(String proxyType) {
        if (StrUtil.isBlank(proxyType)) {
            return TYPE_NONE;
        }
        String normalized = proxyType.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        return switch (normalized) {
            case "http", "https" -> TYPE_HTTP;
            case "socks", "socks5" -> TYPE_SOCKS5;
            case "none", "off", "disabled" -> TYPE_NONE;
            default -> normalized;
        };
    }

    public static boolean isSupportedProxyType(String proxyType) {
        String normalized = normalizeProxyType(proxyType);
        return TYPE_HTTP.equals(normalized) || TYPE_SOCKS5.equals(normalized);
    }

    public static boolean isEnabled(ApiConfig apiConfig) {
        return resolveNullable(apiConfig) != null;
    }

    public static Proxy javaProxyOrNull(ApiConfig apiConfig) {
        ProxySettings settings = resolveNullable(apiConfig);
        return settings == null ? null : settings.toJavaProxy();
    }

    public static OkHttpClient.Builder providerBuilder(ApiConfig config) {
        return applyToOkHttp(new OkHttpClient.Builder(), config);
    }

    public static OkHttpClient.Builder applyToOkHttp(OkHttpClient.Builder builder, ApiConfig apiConfig) {
        OutboundHttp.guard(builder, policy(apiConfig));
        ProxySettings settings = resolveNullable(apiConfig);
        if (settings != null) {
            builder.proxy(settings.toJavaProxy());
            if (settings.hasHttpCredentials()) {
                // HTTP 代理在首次发送时认证，避免付费请求为响应 407 而重放正文。
                // HTTPS 的 CONNECT 认证仍交给 proxyAuthenticator，凭据不进入隧道内请求。
                builder.addNetworkInterceptor(chain -> {
                    var connection = chain.connection();
                    var request = chain.request();
                    if (!request.url().isHttps() && connection != null
                            && connection.route().proxy().type() == Proxy.Type.HTTP) {
                        request = request.newBuilder()
                                .header("Proxy-Authorization", settings.basicProxyAuthorization()).build();
                    }
                    return chain.proceed(request);
                });
                builder.proxyAuthenticator((route, response) -> {
                    if (response.request().header("Proxy-Authorization") != null) {
                        return null;
                    }
                    return response.request().newBuilder()
                            .header("Proxy-Authorization", settings.basicProxyAuthorization())
                            .build();
                });
            }
        }
        return builder;
    }

    public static OkHttpClient okHttpClient(OkHttpClient baseClient, ApiConfig apiConfig) {
        return applyToOkHttp(baseClient.newBuilder(), apiConfig).build();
    }

    public static ClientHttpRequestFactory createRequestFactory(ApiConfig apiConfig,
                                                                int connectTimeoutMillis,
                                                                int readTimeoutMillis) {
        var client = providerBuilder(apiConfig)
                .connectTimeout(Duration.ofMillis(connectTimeoutMillis))
                .readTimeout(Duration.ofMillis(readTimeoutMillis)).build();
        return new GenerationHttpRequestFactory(client);
    }

    private static OutboundPolicy policy(ApiConfig config) {
        return config == null ? ApiConfig.DEFAULT_POLICY : config.getOutboundPolicy();
    }

    public static RestClient.Builder restClientBuilder(ApiConfig apiConfig,
                                                       int connectTimeoutMillis,
                                                       int readTimeoutMillis) {
        return RestClient.builder().requestFactory(
                createRequestFactory(apiConfig, connectTimeoutMillis, readTimeoutMillis));
    }

    public static WebClient.Builder webClientBuilder(ApiConfig apiConfig,
                                                     String connectionProviderName,
                                                     Duration responseTimeout) {
        ConnectionProvider provider = ConnectionProvider.builder(connectionProviderName)
                .maxConnections(500)
                .maxIdleTime(Duration.ofSeconds(45))
                .maxLifeTime(Duration.ofMinutes(10))
                .pendingAcquireTimeout(Duration.ofSeconds(60))
                .evictInBackground(Duration.ofSeconds(30))
                .build();
        HttpClient httpClient = HttpClient.create(provider)
                .resolver(new OutboundAddressResolver(policy(apiConfig)))
                .compress(true)
                .keepAlive(true)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 60 * 1000)
                .responseTimeout(responseTimeout);
        httpClient = applyToReactorNetty(httpClient, apiConfig);
        return WebClient.builder().clientConnector(new ReactorClientHttpConnector(httpClient.followRedirect(false)))
                .filter((request, next) -> Mono.fromCallable(() -> policy(apiConfig).resolve(request.url().toString()))
                        .subscribeOn(Schedulers.boundedElastic())
                        .flatMap(checked -> next.exchange(request)));
    }

    public static HttpClient applyToReactorNetty(HttpClient httpClient, ApiConfig apiConfig) {
        ProxySettings settings = resolveNullable(apiConfig);
        if (settings == null) {
            return httpClient;
        }
        return httpClient.proxy(proxy -> {
            ProxyProvider.Builder builder = proxy
                    .type(settings.toReactorProxyType())
                    .host(settings.host())
                    .port(settings.port());
            if (settings.hasCredentials()) {
                builder.username(settings.username());
                builder.password(ignored -> settings.passwordOrEmpty());
            }
        });
    }

    public static HttpTransportFactory googleHttpTransportFactory(ApiConfig apiConfig) {
        return () -> googleHttpTransport(apiConfig);
    }

    public static HttpTransport googleHttpTransport(ApiConfig apiConfig) {
        return new NetHttpTransport.Builder().setConnectionFactory(
                new ProxyConnectionFactory(resolveNullable(apiConfig), policy(apiConfig))).build();
    }

    public static ProxyConfig agentScopeProxyConfig(ApiConfig apiConfig) {
        ProxySettings settings = resolveNullable(apiConfig);
        if (settings == null) {
            return null;
        }
        ProxyConfig.Builder proxyBuilder = ProxyConfig.builder()
                .type(settings.toAgentScopeProxyType())
                .host(settings.host())
                .port(settings.port());
        if (settings.hasCredentials()) {
            proxyBuilder.username(settings.username());
            proxyBuilder.password(settings.passwordOrEmpty());
        }
        return proxyBuilder.build();
    }

    public static io.agentscope.core.model.transport.HttpTransport agentScopeHttpTransport(ApiConfig apiConfig) {
        var transport = HttpTransportConfig.builder().connectTimeout(Duration.ofMinutes(1))
                .readTimeout(Duration.ofMinutes(25)).writeTimeout(Duration.ofMinutes(1));
        var proxy = agentScopeProxyConfig(apiConfig);
        if (proxy != null) {
            transport.proxy(proxy);
        }
        var client = providerBuilder(apiConfig)
                .connectTimeout(Duration.ofMinutes(1)).readTimeout(Duration.ofMinutes(25))
                .writeTimeout(Duration.ofMinutes(1)).build();
        return new OkHttpTransport(client, transport.build());
    }

    private static ProxySettings resolveNullable(ApiConfig apiConfig) {
        if (apiConfig == null) {
            return null;
        }
        String type = normalizeProxyType(apiConfig.getProxyType());
        if (TYPE_NONE.equals(type)) {
            return null;
        }
        if (!isSupportedProxyType(type)) {
            throw new BusinessException("不支持的代理类型: " + apiConfig.getProxyType());
        }
        if (StrUtil.isBlank(apiConfig.getProxyHost())) {
            throw new BusinessException("启用代理时代理主机不能为空");
        }
        Integer port = apiConfig.getProxyPort();
        if (port == null || port <= 0 || port > 65535) {
            throw new BusinessException("启用代理时代理端口必须在 1-65535 之间");
        }
        var target = policy(apiConfig).proxy(apiConfig.getProxyHost().trim(), port);
        return new ProxySettings(type, target.addresses().getFirst().getHostAddress(), port,
                StrUtil.trim(apiConfig.getProxyUsername()), apiConfig.getProxyPassword());
    }

    private record ProxySettings(String type, String host, int port, String username, String password) {

        @Override
        public String toString() {
            return "ProxySettings[redacted]";
        }

        private boolean hasCredentials() {
            return StrUtil.isNotBlank(username);
        }

        private boolean hasHttpCredentials() {
            return TYPE_HTTP.equals(type) && hasCredentials();
        }

        private String passwordOrEmpty() {
            return password == null ? "" : password;
        }

        private String basicProxyAuthorization() {
            String credentials = username + ":" + passwordOrEmpty();
            return "Basic " + Base64.getEncoder()
                    .encodeToString(credentials.getBytes(StandardCharsets.ISO_8859_1));
        }

        private Proxy toJavaProxy() {
            Proxy.Type javaType = TYPE_HTTP.equals(type) ? Proxy.Type.HTTP : Proxy.Type.SOCKS;
            return new Proxy(javaType, new InetSocketAddress(host, port));
        }

        private ProxyProvider.Proxy toReactorProxyType() {
            return TYPE_HTTP.equals(type) ? ProxyProvider.Proxy.HTTP : ProxyProvider.Proxy.SOCKS5;
        }

        private ProxyType toAgentScopeProxyType() {
            return TYPE_HTTP.equals(type) ? ProxyType.HTTP : ProxyType.SOCKS5;
        }
    }

    private record ProxyConnectionFactory(ProxySettings settings, OutboundPolicy policy) implements ConnectionFactory {

        @Override
        public HttpURLConnection openConnection(URL url) throws IOException, ClassCastException {
            policy.resolve(url.toString());
            Proxy proxy = settings == null ? Proxy.NO_PROXY : settings.toJavaProxy();
            HttpURLConnection connection = (HttpURLConnection) url.openConnection(proxy);
            connection.setInstanceFollowRedirects(false);
            if (settings != null && settings.hasHttpCredentials()) {
                connection.setRequestProperty("Proxy-Authorization", settings.basicProxyAuthorization());
            }
            return connection;
        }
    }
}
