package com.stonewu.fusion.common.security.ssrf;

import io.netty.resolver.AbstractAddressResolver;
import io.netty.resolver.AddressResolver;
import io.netty.resolver.AddressResolverGroup;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Promise;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Reactor Netty 建连时只使用本轮验证通过的地址，保留原始主机名用于 TLS。 */
public final class OutboundAddressResolver extends AddressResolverGroup<InetSocketAddress> {
    private final OutboundPolicy policy;

    public OutboundAddressResolver(OutboundPolicy policy) {
        this.policy = policy;
    }

    @Override
    protected AddressResolver<InetSocketAddress> newResolver(EventExecutor executor) {
        return new AbstractAddressResolver<>(executor, InetSocketAddress.class) {
            @Override
            protected boolean doIsResolved(InetSocketAddress address) {
                return !address.isUnresolved();
            }

            @Override
            protected void doResolve(InetSocketAddress address, Promise<InetSocketAddress> promise) {
                complete(resolveChecked(address).thenApply(List::getFirst), promise);
            }

            @Override
            protected void doResolveAll(InetSocketAddress address, Promise<List<InetSocketAddress>> promise) {
                complete(resolveChecked(address), promise);
            }

            @Override
            public void close() {
                // 无独立连接池。
            }
        };
    }

    private CompletableFuture<List<InetSocketAddress>> resolveChecked(InetSocketAddress address) {
        return CompletableFuture.supplyAsync(() -> {
            String host = address.getHostString();
            int port = address.getPort();
            return policy.proxy(host, port).addresses().stream().map(ip -> {
                try {
                    return new InetSocketAddress(InetAddress.getByAddress(host, ip.getAddress()), port);
                } catch (UnknownHostException invalid) {
                    throw new OutboundPolicy.Denied();
                }
            }).toList();
        }, Thread::startVirtualThread);
    }

    private static <T> void complete(CompletableFuture<T> result, Promise<T> promise) {
        result.whenComplete((value, error) -> {
            if (error == null) {
                promise.trySuccess(value);
            } else {
                promise.tryFailure(error);
            }
        });
    }
}
