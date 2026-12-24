package com.stonewu.fusion.service.system;

import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MailTransportTests {
    private enum Mode {
        SMTP, STARTTLS, SMTPS
    }

    private static final String HOST = "smtp.fixture.invalid";
    private static SSLContext tls;

    @BeforeAll
    static void generateIsolatedTestIdentity(@TempDir Path temp) throws Exception {
        Path file = temp.resolve("test.p12");
        String password = UUID.randomUUID().toString();
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-storetype", "PKCS12", "-keystore", file.toString(), "-storepass", password,
                "-alias", "smtp", "-keyalg", "EC", "-dname", "CN=" + HOST, "-ext", "SAN=dns:" + HOST,
                "-validity", "1", "-noprompt").start();
        assertThat(process.waitFor(20, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        var keys = KeyStore.getInstance("PKCS12");
        try (var stream = Files.newInputStream(file)) {
            keys.load(stream, password.toCharArray());
        }
        var manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        manager.init(keys, password.toCharArray());
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keys);
        tls = SSLContext.getInstance("TLS");
        tls.init(manager.getKeyManagers(), trust.getTrustManagers(), null);
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void smtpConnectsToOnlyVerifiedIpAndUsesOriginalTlsName(Mode mode) throws Exception {
        try (var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(5000);
            var peer = executor.submit(() -> serve(server, mode));
            var lookups = new AtomicInteger();
            int port = server.getLocalPort();
            var policy = new OutboundPolicy(HOST + ":" + port, name -> List.of(InetAddress.getByName(
                    lookups.incrementAndGet() == 1 ? "127.0.0.1" : "169.254.169.254")));
            var sender = MailService.sender(policy.proxy(HOST, port), mode == Mode.SMTPS, tls.getSocketFactory());
            sender.setUsername("fixture");
            sender.setPassword("fixture");
            sender.testConnection();
            assertThat(peer.get(5, TimeUnit.SECONDS)).isEqualTo(mode == Mode.SMTP ? "" : HOST);
            assertThat(lookups).hasValue(1);
            assertThatThrownBy(() -> policy.proxy(HOST, port)).isInstanceOf(OutboundPolicy.Denied.class);
        }
    }

    @Test
    void smtpsRejectsMismatchedCertificateEvenWhenIpIsAllowed() throws Exception {
        try (var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(5000);
            var peer = executor.submit(() -> serve(server, Mode.SMTPS));
            var policy = new OutboundPolicy("wrong.invalid", name -> List.of(InetAddress.getByName("127.0.0.1")));
            var sender = MailService.sender(policy.proxy("wrong.invalid", server.getLocalPort()), true, tls.getSocketFactory());
            sender.setUsername("fixture");
            sender.setPassword("fixture");
            assertThatThrownBy(sender::testConnection).hasStackTraceContaining("wrong.invalid")
                    .hasStackTraceContaining("SSLHandshakeException");
            assertThatThrownBy(() -> peer.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        }
    }

    private String serve(ServerSocket server, Mode mode) throws Exception {
        try (Socket plain = server.accept()) {
            plain.setSoTimeout(5000);
            Socket socket = mode == Mode.SMTPS ? upgrade(plain) : plain;
            send(socket, "220 fixture ESMTP");
            var input = reader(socket);
            assertThat(input.readLine()).startsWith("EHLO ");
            if (mode == Mode.STARTTLS) {
                send(socket, "250-fixture\r\n250 STARTTLS");
                assertThat(input.readLine()).isEqualTo("STARTTLS");
                send(socket, "220 ready");
                socket = upgrade(plain);
                input = reader(socket);
                assertThat(input.readLine()).startsWith("EHLO ");
            }
            send(socket, "250-fixture\r\n250 AUTH PLAIN");
            assertThat(input.readLine()).startsWith("AUTH PLAIN");
            send(socket, "235 authenticated");
            assertThat(input.readLine()).isEqualTo("QUIT");
            send(socket, "221 bye");
            if (socket instanceof SSLSocket secure) {
                var session = (ExtendedSSLSession) secure.getSession();
                return ((SNIHostName) session.getRequestedServerNames().getFirst()).getAsciiName();
            }
            return "";
        }
    }

    private SSLSocket upgrade(Socket socket) throws Exception {
        var secure = (SSLSocket) tls.getSocketFactory().createSocket(socket, "127.0.0.1", socket.getPort(), false);
        secure.setUseClientMode(false);
        secure.startHandshake();
        return secure;
    }

    private BufferedReader reader(Socket socket) throws Exception {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
    }

    private void send(Socket socket, String reply) throws Exception {
        socket.getOutputStream().write((reply + "\r\n").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
    }
}
