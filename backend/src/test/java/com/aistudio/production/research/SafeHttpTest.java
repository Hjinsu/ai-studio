package com.aistudio.production.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;

/** V2-05C §7: the collector's only network path. Everything is offline: resolver and transport are fakes. */
class SafeHttpTest {
    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Set<String> JSON = Set.of("application/json");

    record Call(InetAddress address, String host, String target, Map<String, String> headers) {}

    private final List<Call> calls = new ArrayList<>();

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByName(literal); // literals only: no lookup
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private SafeHttp http(Map<String, String[]> dns, SafeHttp.Transport transport) {
        return new SafeHttp(Set.of("api.openalex.org", "export.arxiv.org"), "AI-Studio-ResearchCollector/1.0",
                host -> {
                    String[] answers = dns.get(host);
                    if (answers == null) {
                        throw new java.net.UnknownHostException(host);
                    }
                    InetAddress[] out = new InetAddress[answers.length];
                    for (int i = 0; i < answers.length; i++) {
                        out[i] = ip(answers[i]);
                    }
                    return out;
                }, transport, CLOCK, 1024, 4096, Duration.ofSeconds(10));
    }

    private SafeHttp.Transport replying(SafeHttp.Raw... replies) {
        var queue = new java.util.ArrayDeque<>(List.of(replies));
        return (address, host, target, headers, max, deadline) -> {
            calls.add(new Call(address, host, target, headers));
            return queue.removeFirst();
        };
    }

    private static SafeHttp.Raw ok(String body) {
        return new SafeHttp.Raw(200, Map.of("content-type", "application/json; charset=utf-8"),
                body.getBytes(StandardCharsets.UTF_8));
    }

    private static final Map<String, String[]> PUBLIC = Map.of("api.openalex.org", new String[] {"104.26.0.1"},
            "export.arxiv.org", new String[] {"151.101.1.1"});

    @Test
    void onlyHttpsToAllowlistedHostsOnTheDefaultPort() {
        var http = http(PUBLIC, replying(ok("{}")));
        Instant deadline = NOW.plusSeconds(60);
        for (String url : List.of("http://api.openalex.org/works", "https://evil.example.com/x",
                "https://api.openalex.org:8443/works", "https://user:pw@api.openalex.org/works",
                "https://api.openalex.org.evil.example/works", "https://127.0.0.1/works")) {
            assertThatThrownBy(() -> http.get(URI.create(url), JSON, deadline)).as(url)
                    .isInstanceOf(SafeHttp.Refused.class);
        }
        assertThat(calls).isEmpty();
    }

    @Test
    void everyResolvedAddressMustBePublicAndTheCheckedAddressIsTheOneUsed() throws IOException {
        for (String bad : List.of("127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.169.254",
                "100.64.0.1", "0.0.0.0", "::1", "fc00::1", "fe80::1", "::ffff:10.0.0.1", "2002:0a00:0001::1",
                "64:ff9b::a00:1", "2001:db8::1", "198.18.0.1")) {
            // DNS rebinding: one public and one private answer is refused as a whole
            var http = http(Map.of("api.openalex.org", new String[] {"104.26.0.1", bad}), replying(ok("{}")));
            assertThatThrownBy(() -> http.get(URI.create("https://api.openalex.org/works"), JSON,
                    NOW.plusSeconds(60))).as(bad).isInstanceOfSatisfying(SafeHttp.Refused.class,
                            refused -> assertThat(refused.code).isEqualTo("ADDRESS_NOT_PUBLIC"));
        }
        assertThat(calls).isEmpty();
        var http = http(Map.of("api.openalex.org", new String[] {"2606:4700::6810:1"}), replying(ok("{\"a\":1}")));
        var response = http.get(URI.create("https://api.openalex.org/works?search=ice"), JSON, NOW.plusSeconds(60));
        assertThat(response.text()).isEqualTo("{\"a\":1}");
        assertThat(calls.get(0).address()).isEqualTo(ip("2606:4700::6810:1"));
        assertThat(calls.get(0).target()).isEqualTo("/works?search=ice");
    }

    @Test
    void noCredentialsOrCookiesAreSent() throws IOException {
        var http = http(PUBLIC, replying(ok("{}")));
        http.get(URI.create("https://api.openalex.org/works"), JSON, NOW.plusSeconds(60));
        assertThat(calls.get(0).headers().keySet()).containsExactly("Host", "User-Agent", "Accept",
                "Accept-Encoding", "Connection");
        assertThat(calls.get(0).headers().get("User-Agent")).isEqualTo("AI-Studio-ResearchCollector/1.0")
                .doesNotContain("@");
    }

    @Test
    void redirectsAreValidatedAgainAndLimited() throws IOException {
        var outside = http(PUBLIC, replying(new SafeHttp.Raw(302, Map.of("location", "https://evil.example.com/"),
                new byte[0])));
        assertThatThrownBy(() -> outside.get(URI.create("https://api.openalex.org/works"), JSON, NOW.plusSeconds(60)))
                .isInstanceOfSatisfying(SafeHttp.Refused.class,
                        refused -> assertThat(refused.code).isEqualTo("HOST_NOT_ALLOWED"));

        var toHttp = http(PUBLIC, replying(new SafeHttp.Raw(301, Map.of("location", "http://api.openalex.org/x"),
                new byte[0])));
        assertThatThrownBy(() -> toHttp.get(URI.create("https://api.openalex.org/works"), JSON, NOW.plusSeconds(60)))
                .isInstanceOf(SafeHttp.Refused.class);

        var redirect = new SafeHttp.Raw(302, Map.of("location", "/again"), new byte[0]);
        var loop = http(PUBLIC, replying(redirect, redirect, redirect, redirect, redirect));
        assertThatThrownBy(() -> loop.get(URI.create("https://api.openalex.org/works"), JSON, NOW.plusSeconds(60)))
                .isInstanceOfSatisfying(SafeHttp.Refused.class,
                        refused -> assertThat(refused.code).isEqualTo("REDIRECT_LIMIT"));

        calls.clear();
        var allowed = http(PUBLIC, replying(new SafeHttp.Raw(302, Map.of("location",
                "https://export.arxiv.org/api/query?x=1"), new byte[0]), ok("{}")));
        allowed.get(URI.create("https://api.openalex.org/works"), JSON, NOW.plusSeconds(60));
        assertThat(calls).extracting(Call::host).containsExactly("api.openalex.org", "export.arxiv.org");
    }

    @Test
    void contentTypeEncodingAndDecompressedSizeAreChecked() throws IOException {
        var html = http(PUBLIC, replying(new SafeHttp.Raw(200, Map.of("content-type", "text/html"), new byte[0])));
        assertThatThrownBy(() -> html.get(URI.create("https://api.openalex.org/w"), JSON, NOW.plusSeconds(60)))
                .isInstanceOfSatisfying(SafeHttp.Refused.class,
                        refused -> assertThat(refused.code).isEqualTo("CONTENT_TYPE"));

        var bomb = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(bomb)) {
            gzip.write(new byte[100_000]); // compresses to far below the 1 KB raw cap
        }
        var compressed = http(PUBLIC, replying(new SafeHttp.Raw(200, Map.of("content-type", "application/json",
                "content-encoding", "gzip"), bomb.toByteArray())));
        assertThatThrownBy(() -> compressed.get(URI.create("https://api.openalex.org/w"), JSON, NOW.plusSeconds(60)))
                .isInstanceOfSatisfying(SafeHttp.Refused.class,
                        refused -> assertThat(refused.code).isEqualTo("DECODED_TOO_LARGE"));

        var brotli = http(PUBLIC, replying(new SafeHttp.Raw(200, Map.of("content-type", "application/json",
                "content-encoding", "br"), new byte[1])));
        assertThatThrownBy(() -> brotli.get(URI.create("https://api.openalex.org/w"), JSON, NOW.plusSeconds(60)))
                .isInstanceOf(SafeHttp.Refused.class);
    }

    @Test
    void noCallIsMadeAfterTheDeadline() {
        var http = http(PUBLIC, replying(ok("{}")));
        assertThatThrownBy(() -> http.get(URI.create("https://api.openalex.org/w"), JSON, NOW))
                .isInstanceOfSatisfying(SafeHttp.Refused.class,
                        refused -> assertThat(refused.code).isEqualTo("TIME_LIMIT"));
        assertThat(calls).isEmpty();
    }

    @Test
    void theWireReaderCapsBodiesAndStopsAtTheDeadline() throws IOException {
        byte[] fixed = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}"
                .getBytes(StandardCharsets.ISO_8859_1);
        var raw = SafeHttp.HttpWire.read(new ByteArrayInputStream(fixed), 1024, NOW.plusSeconds(1), CLOCK);
        assertThat(raw.status()).isEqualTo(200);
        assertThat(new String(raw.body(), StandardCharsets.UTF_8)).isEqualTo("{}");

        byte[] chunked = ("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\n{}\r\n0\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1);
        assertThat(SafeHttp.HttpWire.read(new ByteArrayInputStream(chunked), 1024, NOW.plusSeconds(1), CLOCK).body())
                .hasSize(2);

        byte[] large = "HTTP/1.1 200 OK\r\nContent-Length: 5000\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> SafeHttp.HttpWire.read(new ByteArrayInputStream(large), 1024, NOW.plusSeconds(1),
                CLOCK)).isInstanceOfSatisfying(SafeHttp.Refused.class,
                        refused -> assertThat(refused.code).isEqualTo("RESPONSE_TOO_LARGE"));

        byte[] bigChunk = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n1000\r\n"
                .getBytes(StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> SafeHttp.HttpWire.read(new ByteArrayInputStream(bigChunk), 1024, NOW.plusSeconds(1),
                CLOCK)).isInstanceOf(SafeHttp.Refused.class);

        byte[] unbounded = new byte[5000];
        byte[] head = "HTTP/1.1 200 OK\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(head, 0, unbounded, 0, head.length);
        assertThatThrownBy(() -> SafeHttp.HttpWire.read(new ByteArrayInputStream(unbounded), 1024, NOW.plusSeconds(1),
                CLOCK)).isInstanceOf(SafeHttp.Refused.class);

        assertThatThrownBy(() -> SafeHttp.HttpWire.read(new ByteArrayInputStream(fixed), 1024, NOW, CLOCK))
                .isInstanceOfSatisfying(SafeHttp.Refused.class,
                        refused -> assertThat(refused.code).isEqualTo("TIME_LIMIT"));
    }

    @Test
    void aUserAgentMustBePrintableAscii() {
        assertThatThrownBy(() -> new SafeHttp(Set.of("api.openalex.org"), "bad\r\nX-Injected: 1",
                host -> new InetAddress[0], replying(), CLOCK, 1, 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
