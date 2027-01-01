package com.stonewu.fusion.common.security.ssrf;

import java.math.BigInteger;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 同时校验每一个 DNS 答案。只接受规范的数字地址，避免不同网络库对数值主机名的解释不一致。 */
public final class OutboundPolicy {
    @FunctionalInterface
    public interface DnsResolver {
        List<InetAddress> lookup(String host) throws UnknownHostException;
    }

    public static final class Denied extends IllegalArgumentException {
        public Denied() {
            super("出站地址不可用，请检查协议、域名解析、端口和部署白名单");
        }
    }

    public record Target(String host, int port, List<InetAddress> addresses) {
    }

    private static final Pattern NUMERIC = Pattern.compile("(?:0x[0-9a-f]+|[0-9]+)(?:\\.(?:0x[0-9a-f]+|[0-9]+))*");
    private static final Set<String> METADATA = Set.of("metadata.google.internal", "metadata.goog");
    private static final Set<String> LOCAL = Set.of("localhost", "host.docker.internal", "gateway.docker.internal");
    private static final List<Network> HARD = networks("169.254.0.0/16", "100.100.100.200/32", "fd00:ec2::254/128",
            "fe80::/10", "0.0.0.0/8", "::/128", "224.0.0.0/4", "ff00::/8", "240.0.0.0/4",
            "192.0.0.0/24", "198.18.0.0/15");
    private static final List<Network> PRIVATE = networks("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
            "100.64.0.0/10", "127.0.0.0/8", "fc00::/7", "::1/128", "fec0::/10");
    private static final byte[] MAPPED = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1};
    private static final List<Network> EMBEDDED = networks("::/96", "64:ff9b::/96");
    /** 普通外部资源永远不读取部署白名单。 */
    public static final OutboundPolicy PUBLIC_ONLY = new OutboundPolicy("");

    private final DnsResolver resolver;
    private final boolean rejectMocks;
    private static final String SANDBOX = "172.20.0.1:8188";
    private final boolean sandboxAllowed;
    private final List<Network> networks = new ArrayList<>();
    private final List<Endpoint> endpoints = new ArrayList<>();

    public static OutboundPolicy configured(String allowlist, String hosts) {
        return configured(allowlist, hosts, false);
    }

    public static OutboundPolicy configured(String allowlist, String hosts, boolean allowMockProviders) {
        return configured(allowlist, hosts, allowMockProviders, false);
    }

    public static OutboundPolicy configured(String allowlist, String hosts, boolean allowMockProviders,
                                             boolean comfySandbox) {
        if (hosts.contains("/")) {
            throw new Denied();
        }
        String entries = hosts.isBlank() ? allowlist : allowlist.isBlank() ? hosts : allowlist + "," + hosts;
        return new OutboundPolicy(entries, name -> List.of(InetAddress.getAllByName(name)), !allowMockProviders, comfySandbox);
    }

    public OutboundPolicy(String allowlist) {
        this(allowlist, name -> List.of(InetAddress.getAllByName(name)));
    }

    public OutboundPolicy(String allowlist, DnsResolver resolver) {
        this(allowlist, resolver, false, false);
    }

    private OutboundPolicy(String allowlist, DnsResolver resolver, boolean rejectMocks, boolean comfySandbox) {
        this.rejectMocks = rejectMocks;
        this.resolver = resolver;
        if (allowlist.isBlank()) {
            sandboxAllowed = false;
            return;
        }
        boolean exactSandbox = false;
        for (String raw : allowlist.split(",", -1)) {
            String entry = raw.strip();
            if (entry.contains("/")) {
                networks.add(Network.parse(entry));
            } else {
                URI uri = parse("http://" + entry);
                if (uri.getRawQuery() != null || !uri.getRawPath().isEmpty()) {
                    throw new Denied();
                }
                if (comfySandbox && SANDBOX.equals(entry)) {
                    exactSandbox = true;
                }
                endpoints.add(new Endpoint(normalize(uri.getHost()), uri.getPort()));
            }
        }
        sandboxAllowed = exactSandbox;
    }

    public Target resolve(String url) {
        return resolve(parse(url), true);
    }

    private Target resolve(URI uri, boolean direct) {
        boolean sandbox = direct && sandboxAllowed && SANDBOX.equals(uri.getRawAuthority());
        String host = normalize(uri.getHost());
        int port = uri.getPort() == -1 ? ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80) : uri.getPort();
        if (METADATA.contains(host)) {
            throw new Denied();
        }
        boolean local = LOCAL.contains(host) || host.endsWith(".localhost");
        if (rejectMocks && (local || host.endsWith(".local") || host.endsWith(".invalid")
                || host.matches(".*(?:^|[.-])(mock|stub|fixture)(?:[.-]|$).*"))) {
            throw new Denied();
        }
        boolean named = endpoints.contains(new Endpoint(host, port)) || endpoints.contains(new Endpoint(host, -1));
        try {
            InetAddress literal = literal(host);
            List<InetAddress> addresses = literal == null ? List.copyOf(resolver.lookup(host)) : List.of(literal);
            if (addresses.isEmpty()) {
                throw new Denied();
            }
            for (InetAddress address : addresses) {
                if (rejectMocks && (address.isLoopbackAddress() || address.isAnyLocalAddress())) {
                    throw new Denied();
                }
                byte[] bytes = address.getAddress();
                check(bytes, local, named, sandbox, port);
                boolean mapped = bytes.length == 16 && Arrays.equals(bytes, 0, 12, MAPPED, 0, 12);
                if (mapped || (!address.isLoopbackAddress() && matches(EMBEDDED, bytes))) {
                    check(Arrays.copyOfRange(bytes, 12, 16), false, named || matches(networks, bytes), false, port);
                }
            }
            return new Target(host, port, addresses);
        } catch (UnknownHostException invalid) {
            throw new Denied();
        }
    }

    public Target proxy(String host, int port) {
        if (host.contains(":") && !host.startsWith("[")) {
            host = "[" + host + "]";
        }
        URI uri = parse("http://" + host + ":" + port);
        if (!uri.getRawPath().isEmpty() || uri.getRawQuery() != null || uri.getPort() != port) {
            throw new Denied();
        }
        return resolve(uri, false);
    }

    private void check(byte[] bytes, boolean local, boolean named, boolean sandbox, int port) {
        if (port == 8188 && Arrays.equals(bytes, new byte[]{(byte) 172, 20, 0, 1})
                && !sandbox) {
            throw new Denied();
        }
        if (rejectMocks && bytes.length == 4 && bytes[0] == 127) {
            throw new Denied();
        }
        if (matches(HARD, bytes) || ((local || matches(PRIVATE, bytes)) && !named && !matches(networks, bytes))) {
            throw new Denied();
        }
    }

    private static URI parse(String input) {
        URI uri;
        try {
            uri = URI.create(input);
        } catch (IllegalArgumentException invalid) {
            throw new Denied();
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getRawAuthority().contains("%") || uri.getRawAuthority().endsWith(":")
                || uri.getPort() == 0 || uri.getPort() > 65535 || input.contains("\\")) {
            throw new Denied();
        }
        return uri;
    }

    static String normalize(String host) {
        String name = host.toLowerCase(Locale.ROOT);
        if (name.startsWith("[") && name.endsWith("]")) {
            name = name.substring(1, name.length() - 1);
        }
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        if (name.contains(":")) {
            return literal(name).getHostAddress();
        }
        return name;
    }

    private static InetAddress literal(String host) {
        boolean ipv6 = host.contains(":");
        if (!ipv6 && !NUMERIC.matcher(host).matches()) {
            return null;
        }
        if (ipv6 && !host.matches("[0-9a-fA-F:.]+")) {
            throw new Denied();
        }
        if (!ipv6 && !host.matches("[0-9]{1,3}(?:[.][0-9]{1,3}){3}")) {
            throw new Denied();
        }
        try {
            InetAddress address = InetAddress.getByName(host);
            if (!ipv6 && !address.getHostAddress().equals(host)) {
                throw new Denied();
            }
            return address;
        } catch (UnknownHostException invalid) {
            throw new Denied();
        }
    }

    private static boolean matches(List<Network> rules, byte[] address) {
        return rules.stream().anyMatch(rule -> rule.contains(address));
    }

    private static List<Network> networks(String... values) {
        return Arrays.stream(values).map(Network::parse).toList();
    }

    private record Endpoint(String host, int port) {
    }

    private record Network(int size, int shift, BigInteger prefix) {
        static Network parse(String cidr) {
            String[] parts = cidr.split("/", -1);
            InetAddress address = literal(parts[0]);
            if (parts.length != 2 || address == null || !parts[1].matches("[0-9]{1,3}")) {
                throw new Denied();
            }
            byte[] bytes = address.getAddress();
            int shift = bytes.length * 8 - Integer.parseInt(parts[1]);
            if (shift < 0) {
                throw new Denied();
            }
            return new Network(bytes.length, shift, new BigInteger(1, bytes).shiftRight(shift));
        }

        boolean contains(byte[] bytes) {
            return bytes.length == size && new BigInteger(1, bytes).shiftRight(shift).equals(prefix);
        }
    }
}
