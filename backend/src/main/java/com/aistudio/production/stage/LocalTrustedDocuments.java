package com.aistudio.production.stage;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.content.command.CanonicalJson;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Server-held verified documents for user-run Worker RESEARCH (V2-05). An operator places one JSON file per
 * document in a server-controlled directory ({@code url}, {@code title}, {@code publisher}, {@code text},
 * {@code verifiedBy}, {@code verifiedAt}). The Worker never writes here; it can only cite a document by the
 * SHA-256 of its text, and the existing research review then checks quotes against that text. Documents are
 * marked non-fixture, so they count only as RETRIEVED/VERIFIED evidence, never as FAKE fixture evidence.
 * Unreadable or incomplete files are skipped and logged, never trusted.
 */
public final class LocalTrustedDocuments implements TrustedDocuments {
    static final int MAX_FILE = 512 * 1024;
    private static final Logger log = LoggerFactory.getLogger(LocalTrustedDocuments.class);

    private final Map<String, Document> documents;

    private LocalTrustedDocuments(Map<String, Document> documents) {
        this.documents = Map.copyOf(documents);
    }

    public static LocalTrustedDocuments load(Path root, JsonMapper json) {
        Map<String, Document> loaded = new HashMap<>();
        try {
            Path dir = root.toRealPath();
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
                for (Path file : files) {
                    read(file, json).ifPresent(document -> loaded.put(document.documentHash(), document));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Verified document directory is unreadable", e);
        }
        log.info("Loaded {} server-held verified research documents", loaded.size());
        return new LocalTrustedDocuments(loaded);
    }

    private static Optional<Document> read(Path file, JsonMapper json) {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_FILE) {
                return Optional.empty();
            }
            JsonNode node = json.readTree(Files.readString(file, StandardCharsets.UTF_8));
            String url = node.path("url").asString("");
            String text = node.path("text").asString("");
            String title = node.path("title").asString("");
            String publisher = node.path("publisher").asString("");
            URI uri = URI.create(url);
            Instant.parse(node.path("verifiedAt").asString(""));
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || text.isBlank() || title.isBlank()
                    || publisher.isBlank() || node.path("verifiedBy").asString("").isBlank()) {
                log.warn("Verified document {} is incomplete and is not trusted", file.getFileName());
                return Optional.empty();
            }
            return Optional.of(new Document(CanonicalJson.sha256Hex(text), url, title, publisher, text, false));
        } catch (IOException | RuntimeException e) {
            log.warn("Verified document {} is unreadable and is not trusted", file.getFileName());
            return Optional.empty();
        }
    }

    @Override
    public Optional<Document> find(String documentHash) {
        return Optional.ofNullable(documents.get(documentHash));
    }

    /** Fixture documents first, then server-held verified documents (hashes cannot collide across texts). */
    public static TrustedDocuments compose(TrustedDocuments fixtures, TrustedDocuments verified) {
        return hash -> fixtures.find(hash).or(() -> verified.find(hash));
    }
}
