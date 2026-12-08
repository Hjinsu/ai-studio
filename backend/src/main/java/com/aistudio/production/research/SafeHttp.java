package com.aistudio.production.research;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * The only way the research collector reaches the network: HTTPS GET to an exact host allowlist.
 *
 * <ul>
 * <li>Every address the name resolves to must be public ({@link AddressPolicy}); the connection is then made to
 * that checked address, so a second lookup (DNS rebinding) cannot change where the request goes. TLS still checks
 * the certificate against the host name.</li>
 * <li>Redirects are not followed automatically: each location is validated again (scheme, host, port, address)
 * and at most {@value #MAX_REDIRECTS} are taken.</li>
 * <li>No cookies, credentials or authorization headers are ever sent.</li>
 * <li>The received bytes, the decompressed bytes, the time of each call and the media type are all capped.</li>
 * </ul>
 */
final class SafeHttp {
    static final int MAX_REDIRECTS = 3;

    interface Resolver {
        InetAddress[] resolve(String host) throws IOException;
    }

    /** Sends one GET to an already checked address. Headers in the result are lower case. */
    interface Transport {
        Raw get(InetAddress address, String host, String target, Map<String, String> headers, int maxBytes,
                Instant deadline) throws IOException;
    }

    record Raw(int status, Map<String, String> headers, byte[] body) {}

    record Response(int status, URI uri, String mediaType, byte[] body, String rawSha256,
            Map<String, String> headers) {
        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    /** A request the policy refused before or after sending; {@code code} is stable for logs and tests. */
    static final class Refused extends IOException {
        final String code;

        Refused(String code, String message) {
            super(code + ": " + message);
            this.code = code;
        }
    }

    private final Set<String> hosts;
    private final String userAgent;
    private final Resolver resolver;
    private final Transport transport;
    private final Clock clock;
    private final int maxBytes;
    private final int maxDecoded;
    private final Duration callTimeout;

    SafeHttp(Set<String> hosts, String userAgent, Resolver resolver, Transport transport, Clock clock,
            int maxBytes, int maxDecoded, Duration callTimeout) {
        this.hosts = hosts.stream().map(host -> host.toLowerCase(Locale.ROOT)).collect(
                java.util.stream.Collectors.toUnmodifiableSet());
        this.userAgent = userAgent;
        this.resolver = resolver;
        this.transport = transport;
        this.clock = clock;
        this.maxBytes = maxBytes;
        this.maxDecoded = maxDecoded;
        this.callTimeout = callTimeout;
        if (userAgent == null || userAgent.isBlank() || userAgent.chars().anyMatch(c -> c < 0x20 || c > 0x7e)) {
            throw new IllegalArgumentException("A printable ASCII User-Agent is required");
        }
    }

    static SafeHttp network(Set<String> hosts, String userAgent, Clock clock) {
        return new SafeHttp(hosts, userAgent, InetAddress::getAllByName, new TlsTransport(), clock,
                512 * 1024, 2 * 1024 * 1024, Duration.ofSeconds(10));
    }

    Response get(URI uri, Set<String> mediaTypes, Instant overallDeadline) throws IOException {
        URI current = uri;
        for (int hop = 0; ; hop++) {
            String host = checkUri(current);
            InetAddress address = checkedAddress(host);
            Instant deadline = earlier(clock.instant().plus(callTimeout), overallDeadline);
            if (!clock.instant().isBefore(deadline)) {
                throw new Refused("TIME_LIMIT", "No time left for " + host);
            }
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Host", host);
            headers.put("User-Agent", userAgent);
            headers.put("Accept", String.join(", ", mediaTypes));
            headers.put("Accept-Encoding", "gzip");
            headers.put("Connection", "close");
            Raw raw = transport.get(address, host, target(current), headers, maxBytes, deadline);
            if (raw.status() >= 300 && raw.status() < 400 && raw.headers().containsKey("location")) {
                if (hop >= MAX_REDIRECTS) {
                    throw new Refused("REDIRECT_LIMIT", "Too many redirects from " + uri.getHost());
                }
                try {
                    current = current.resolve(new URI(raw.headers().get("location").strip()));
                } catch (java.net.URISyntaxException e) {
                    throw new Refused("REDIRECT_INVALID", "Invalid redirect location");
                }
                continue;
            }
            byte[] body = decode(raw);
            String type = mediaType(raw.headers().get("content-type"));
            if (raw.status() == 200 && !mediaTypes.contains(type)) {
                throw new Refused("CONTENT_TYPE", "Unexpected content type " + type);
            }
            return new Response(raw.status(), current, type, body, sha256(raw.body()), raw.headers());
        }
    }

    private String checkUri(URI uri) throws Refused {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                || uri.getHost() == null || (uri.getPort() != -1 && uri.getPort() != 443)) {
            throw new Refused("URL_REFUSED", "Only https URLs on the default port are allowed");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (!hosts.contains(host)) {
            throw new Refused("HOST_NOT_ALLOWED", "Host " + host + " is not on the allowlist");
        }
        return host;
    }

    private InetAddress checkedAddress(String host) throws IOException {
        InetAddress[] addresses = resolver.resolve(host);
        if (addresses == null || addresses.length == 0) {
            throw new Refused("ADDRESS_UNRESOLVED", "No address for " + host);
        }
        for (InetAddress address : addresses) {
            if (!AddressPolicy.isPublic(address)) {
                throw new Refused("ADDRESS_NOT_PUBLIC", host + " resolves to a non-public address");
            }
        }
        return addresses[0];
    }

    private static String target(URI uri) {
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
    }

    private byte[] decode(Raw raw) throws IOException {
        String encoding = raw.headers().getOrDefault("content-encoding", "identity").strip()
                .toLowerCase(Locale.ROOT);
        if (encoding.equals("identity") || encoding.isEmpty()) {
            return raw.body();
        }
        if (!encoding.equals("gzip")) {
            throw new Refused("ENCODING", "Unsupported content encoding " + encoding);
        }
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(raw.body()))) {
            return readCapped(in, maxDecoded, "DECODED_TOO_LARGE");
        }
    }

    static String mediaType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int semicolon = contentType.indexOf(';');
        return (semicolon < 0 ? contentType : contentType.substring(0, semicolon)).strip().toLowerCase(Locale.ROOT);
    }

    private static Instant earlier(Instant a, Instant b) {
        return b == null || a.isBefore(b) ? a : b;
    }

    static byte[] readCapped(InputStream in, int limit, String code) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int read; (read = in.read(buffer)) != -1; ) {
            if (out.size() + read > limit) {
                throw new Refused(code, "More than " + limit + " bytes");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** HTTP/1.1 over TLS to the checked address, with SNI and certificate host name verification. */
    static final class TlsTransport implements Transport {
        @Override
        public Raw get(InetAddress address, String host, String target, Map<String, String> headers, int maxBytes,
                Instant deadline) throws IOException {
            int timeout = remainingMillis(deadline);
            try (Socket plain = new Socket()) {
                plain.connect(new InetSocketAddress(address, 443), timeout);
                plain.setSoTimeout(remainingMillis(deadline));
                SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(plain, host, 443, true);
                try (ssl) {
                    SSLParameters parameters = ssl.getSSLParameters();
                    parameters.setEndpointIdentificationAlgorithm("HTTPS");
                    parameters.setServerNames(List.of(new SNIHostName(host)));
                    ssl.setSSLParameters(parameters);
                    ssl.startHandshake();
                    StringBuilder request = new StringBuilder("GET ").append(target).append(" HTTP/1.1\r\n");
                    headers.forEach((name, value) -> request.append(name).append(": ").append(value).append("\r\n"));
                    request.append("\r\n");
                    OutputStream out = ssl.getOutputStream();
                    out.write(request.toString().getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    return HttpWire.read(ssl.getInputStream(), maxBytes, deadline, Clock.systemUTC());
                }
            }
        }

        private static int remainingMillis(Instant deadline) throws Refused {
            long millis = Duration.between(Instant.now(), deadline).toMillis();
            if (millis <= 0) {
                throw new Refused("TIME_LIMIT", "Call deadline passed");
            }
            return (int) Math.min(Integer.MAX_VALUE, millis);
        }
    }

    /** Minimal HTTP/1.1 response reader: status line, headers, then a fixed, chunked or close-delimited body. */
    static final class HttpWire {
        private static final int MAX_HEADER_BYTES = 32 * 1024;

        private HttpWire() {}

        static Raw read(InputStream input, int maxBytes, Instant deadline, Clock clock) throws IOException {
            Bounded in = new Bounded(input, MAX_HEADER_BYTES + maxBytes + 64 * 1024L, deadline, clock);
            String statusLine = line(in);
            String[] parts = statusLine.split(" ", 3);
            if (parts.length < 2 || !parts[0].startsWith("HTTP/1.")) {
                throw new Refused("PROTOCOL", "Invalid status line");
            }
            int status;
            try {
                status = Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                throw new Refused("PROTOCOL", "Invalid status code");
            }
            Map<String, String> headers = new LinkedHashMap<>();
            int headerBytes = statusLine.length();
            for (String line = line(in); !line.isEmpty(); line = line(in)) {
                headerBytes += line.length();
                if (headerBytes > MAX_HEADER_BYTES) {
                    throw new Refused("HEADERS_TOO_LARGE", "Response headers too large");
                }
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.merge(line.substring(0, colon).strip().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).strip(), (a, b) -> a + ", " + b);
                }
            }
            byte[] body;
            String transfer = headers.getOrDefault("transfer-encoding", "").toLowerCase(Locale.ROOT);
            if (transfer.contains("chunked")) {
                body = chunked(in, maxBytes);
            } else if (headers.containsKey("content-length")) {
                long length;
                try {
                    length = Long.parseLong(headers.get("content-length").strip());
                } catch (NumberFormatException e) {
                    throw new Refused("PROTOCOL", "Invalid content length");
                }
                if (length < 0 || length > maxBytes) {
                    throw new Refused("RESPONSE_TOO_LARGE", "Response larger than " + maxBytes + " bytes");
                }
                body = in.readNBytes((int) length);
                if (body.length != length) {
                    throw new Refused("PROTOCOL", "Response ended early");
                }
            } else {
                body = readCapped(in, maxBytes, "RESPONSE_TOO_LARGE");
            }
            return new Raw(status, headers, body);
        }

        private static byte[] chunked(InputStream in, int maxBytes) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            while (true) {
                String size = line(in);
                int semicolon = size.indexOf(';');
                long length;
                try {
                    length = Long.parseLong((semicolon < 0 ? size : size.substring(0, semicolon)).strip(), 16);
                } catch (NumberFormatException e) {
                    throw new Refused("PROTOCOL", "Invalid chunk size");
                }
                if (length == 0) {
                    while (!line(in).isEmpty()) {
                        // trailers are ignored
                    }
                    return out.toByteArray();
                }
                if (length < 0 || out.size() + length > maxBytes) {
                    throw new Refused("RESPONSE_TOO_LARGE", "Response larger than " + maxBytes + " bytes");
                }
                byte[] chunk = in.readNBytes((int) length);
                if (chunk.length != length) {
                    throw new Refused("PROTOCOL", "Chunk ended early");
                }
                out.write(chunk);
                line(in);
            }
        }

        private static String line(InputStream in) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int b = in.read(); ; b = in.read()) {
                if (b == -1) {
                    throw new Refused("PROTOCOL", "Connection closed in the middle of a line");
                }
                if (b == '\n') {
                    break;
                }
                if (out.size() > 8192) {
                    throw new Refused("HEADERS_TOO_LARGE", "Line too long");
                }
                out.write(b);
            }
            String line = out.toString(StandardCharsets.ISO_8859_1);
            return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
        }
    }

    /** Caps the total bytes read and checks the call deadline on every read, so a slow sender cannot stall. */
    static final class Bounded extends InputStream {
        private final InputStream in;
        private final Instant deadline;
        private final Clock clock;
        private long remaining;

        Bounded(InputStream in, long limit, Instant deadline, Clock clock) {
            this.in = in;
            this.remaining = limit;
            this.deadline = deadline;
            this.clock = clock;
        }

        @Override
        public int read() throws IOException {
            check(1);
            int b = in.read();
            if (b != -1) {
                remaining--;
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            check(length);
            int read = in.read(buffer, offset, (int) Math.min(length, Math.max(1, remaining)));
            if (read > 0) {
                remaining -= read;
            }
            return read;
        }

        private void check(int wanted) throws Refused {
            if (!clock.instant().isBefore(deadline)) {
                throw new Refused("TIME_LIMIT", "Call deadline passed while reading");
            }
            if (remaining <= 0 && wanted > 0) {
                throw new Refused("RESPONSE_TOO_LARGE", "Response exceeded the read limit");
            }
        }
    }
}
