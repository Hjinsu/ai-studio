package com.aistudio.production.api;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class MyboxClient {
    private static final String API = "https://open-api.mybox.naver.com/v1/drive";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final JsonMapper json;
    private final String token;

    record Remote(String id, long bytes) {}

    static final class Rejected extends IOException {
        final int status;

        Rejected(int status) {
            super("MYBOX HTTP " + status);
            this.status = status;
        }
    }

    MyboxClient(JsonMapper json, String token) {
        if (!token.matches("mbx_pat_[!-~]+")) {
            throw new IllegalArgumentException("Invalid MYBOX PAT format");
        }
        this.json = json;
        this.token = token;
    }

    String rootFolder(String name) throws IOException, InterruptedException {
        return folderId(child("/resources", name));
    }

    String folder(String parent, String name) throws IOException, InterruptedException {
        var existing = child(children(parent), name);
        if (existing != null) {
            return folderId(existing);
        }
        try {
            return id(request("/folders", Map.of("folderName", name, "parentId", parent)));
        } catch (Rejected conflict) {
            if (conflict.status != 409) {
                throw conflict;
            }
            return folderId(child(children(parent), name));
        }
    }

    Remote findVerified(String parent, String name, long size, String sha) throws IOException, InterruptedException {
        var remote = child(children(parent), name);
        if (remote == null) {
            return null;
        }
        if (!"file".equals(remote.path("type").asText()) || remote.path("size").asLong(-1) != size) {
            throw new IOException("MYBOX file collision or incomplete upload");
        }
        String id = id(remote);
        String link = request("/files/" + encode(id) + "/download", null).path("downloadUrl").asText();
        var response = http.send(transfer(link, "/v1/storage/download").GET().build(),
                HttpResponse.BodyHandlers.ofInputStream());
        try (var in = response.body()) {
            requireSuccess(response.statusCode());
            var digest = digest();
            long count = 0;
            byte[] buffer = new byte[64 * 1024];
            for (int read; (read = in.read(buffer)) != -1;) {
                count += read;
                if (count > size) {
                    throw new IOException("MYBOX download exceeded expected size");
                }
                digest.update(buffer, 0, read);
            }
            if (count != size || !sha.equals(HexFormat.of().formatHex(digest.digest()))) {
                throw new IOException("MYBOX remote file hash differs");
            }
        }
        return new Remote(id, size);
    }

    HttpRequest prepareUpload(String parent, String name, long size, FileChannel source)
            throws IOException, InterruptedException {
        if (!name.matches("[a-zA-Z0-9._-]+\\.mp4")) {
            throw new IOException("Invalid MYBOX upload name");
        }
        var link = request("/files", Map.of("parentId", parent, "fileName", name, "fileSize", size,
                "isOverwrite", false, "resume", false));
        if (link.path("offset").asLong(0) != 0) {
            throw new IOException("Unexpected MYBOX resume offset");
        }
        String boundary = UUID.randomUUID().toString();
        String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"Filedata\"; filename=\""
                + name + "\"\r\nContent-Type: video/mp4\r\n\r\n";
        var body = HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(header),
                HttpRequest.BodyPublishers.fromPublisher(
                        HttpRequest.BodyPublishers.ofInputStream(() -> Channels.newInputStream(source)), size),
                HttpRequest.BodyPublishers.ofString("\r\n--" + boundary + "--\r\n"));
        return transfer(link.path("uploadUrl").asText(), "/v1/storage/upload")
                .header("Content-Type", "multipart/form-data; boundary=" + boundary).POST(body).build();
    }

    void upload(HttpRequest upload) throws IOException, InterruptedException {
        var response = http.send(upload, HttpResponse.BodyHandlers.discarding());
        requireSuccess(response.statusCode());
    }

    private JsonNode child(String collection, String name) throws IOException, InterruptedException {
        String cursor = "";
        JsonNode found = null;
        for (int page = 0; page < 100; page++) {
            var listing = request(collection + "?count=100" + (cursor.isEmpty() ? "" : "&cursor=" + encode(cursor)), null);
            if (!listing.path("resources").isArray()) {
                throw new IOException("Invalid MYBOX folder listing");
            }
            for (var resource : listing.path("resources")) {
                if (name.equals(resource.path("name").asText())) {
                    if (found != null) {
                        throw new IOException("Ambiguous MYBOX destination");
                    }
                    found = resource;
                }
            }
            cursor = listing.path("responseMetaData").path("nextCursor").asText("");
            if (cursor.isEmpty()) {
                return found;
            }
        }
        throw new IOException("MYBOX folder listing exceeded limit");
    }

    private JsonNode request(String path, Map<String, ?> body) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(API + path)).timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token);
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
        }
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var in = response.body()) {
            requireSuccess(response.statusCode());
            byte[] bytes = in.readNBytes(1024 * 1024 + 1);
            if (bytes.length > 1024 * 1024) {
                throw new IOException("MYBOX response exceeded limit");
            }
            return json.readTree(bytes);
        }
    }

    private static HttpRequest.Builder transfer(String url, String expectedPath) throws IOException {
        try {
            var uri = URI.create(url);
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null || !host.endsWith(".naver.com")
                    || uri.getUserInfo() != null || uri.getPort() != -1 || !expectedPath.equals(uri.getPath())) {
                throw new IOException("Unsupported MYBOX transfer URL");
            }
            return HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(5));
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid MYBOX transfer URL");
        }
    }

    private static String children(String parent) {
        return "/folders/" + encode(parent) + "/resources";
    }

    private static String folderId(JsonNode node) throws IOException {
        if (node == null || !"folder".equals(node.path("type").asText())) {
            throw new IOException("Approved MYBOX folder is missing");
        }
        return id(node);
    }

    private static String id(JsonNode resource) throws IOException {
        String value = resource.path("resourceId").asText();
        if (value.isBlank()) {
            throw new IOException("Missing MYBOX resource ID");
        }
        return value;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static void requireSuccess(int status) throws Rejected {
        if (status < 200 || status >= 300) {
            throw new Rejected(status);
        }
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
