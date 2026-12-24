package com.stonewu.fusion.common.security.ssrf;

import javax.net.SocketFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.util.List;

/** 将本次解析固定到一个地址。连接使用数字 IP，证书验证和 SNI 使用原始主机名。 */
public final class PinnedSockets extends SocketFactory {
    private final InetSocketAddress endpoint;
    private final String host;

    public PinnedSockets(OutboundPolicy.Target target) {
        endpoint = new InetSocketAddress(target.addresses().getFirst(), target.port());
        host = target.host();
    }

    public String numericHost() {
        return endpoint.getAddress().getHostAddress();
    }

    @Override
    public Socket createSocket() {
        return new Socket(Proxy.NO_PROXY) {
            @Override
            public void connect(SocketAddress address, int timeout) throws IOException {
                if (!endpoint.equals(address)) {
                    throw new SocketException("连接地址与已校验地址不一致");
                }
                super.connect(endpoint, timeout);
            }
        };
    }

    @Override
    public Socket createSocket(String name, int port) throws IOException {
        return createSocket(name, port, null, 0);
    }

    @Override
    public Socket createSocket(InetAddress address, int port) throws IOException {
        return createSocket(address.getHostAddress(), port);
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress local, int localPort) throws IOException {
        return createSocket(address.getHostAddress(), port, local, localPort);
    }

    @Override
    public Socket createSocket(String name, int port, InetAddress local, int localPort) throws IOException {
        if (port != endpoint.getPort() || (!host.equalsIgnoreCase(name) && !numericHost().equals(name))) {
            throw new SocketException("连接目标与已校验地址不一致");
        }
        var socket = createSocket();
        try {
            if (local != null || localPort != 0) {
                socket.bind(new InetSocketAddress(local, localPort));
            }
            socket.connect(endpoint);
            return socket;
        } catch (IOException failure) {
            socket.close();
            throw failure;
        }
    }

    public SSLSocketFactory tls(SSLSocketFactory delegate) {
        return new SSLSocketFactory() {
            @Override
            public String[] getDefaultCipherSuites() {
                return delegate.getDefaultCipherSuites();
            }

            @Override
            public String[] getSupportedCipherSuites() {
                return delegate.getSupportedCipherSuites();
            }

            @Override
            public Socket createSocket(Socket socket, String name, int port, boolean close) throws IOException {
                if (!endpoint.equals(socket.getRemoteSocketAddress()) || port != endpoint.getPort()) {
                    throw new SocketException("TLS 连接与已校验地址不一致");
                }
                SSLSocket tls = (SSLSocket) delegate.createSocket(socket, host, port, close);
                var parameters = tls.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                if (!host.contains(":") && !host.matches("[0-9.]+")) {
                    parameters.setServerNames(List.of(new SNIHostName(host)));
                }
                tls.setSSLParameters(parameters);
                return tls;
            }

            @Override
            public Socket createSocket(String name, int port) throws IOException {
                return createSocket(PinnedSockets.this.createSocket(name, port), name, port, true);
            }

            @Override
            public Socket createSocket(String name, int port, InetAddress local, int localPort) throws IOException {
                return createSocket(PinnedSockets.this.createSocket(name, port, local, localPort), name, port, true);
            }

            @Override
            public Socket createSocket(InetAddress address, int port) throws IOException {
                return createSocket(address.getHostAddress(), port);
            }

            @Override
            public Socket createSocket(InetAddress address, int port, InetAddress local, int localPort) throws IOException {
                return createSocket(address.getHostAddress(), port, local, localPort);
            }
        };
    }
}
