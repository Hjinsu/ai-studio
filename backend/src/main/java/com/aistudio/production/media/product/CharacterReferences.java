package com.aistudio.production.media.product;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;

import tools.jackson.databind.json.JsonMapper;

/**
 * Approved character reference images, held outside Git next to a {@code references.json}. Frozen by hash into each
 * v2-media-3 request; a listed file that is missing or differs refuses the request instead of being replaced.
 */
@Component
public class CharacterReferences {
    record Entry(String characterId, String version, ProductionSpec.View view, String file, String sha256,
            boolean approved) {}

    record Catalog(int schemaVersion, List<Entry> references) {}

    private static final Logger log = LoggerFactory.getLogger(CharacterReferences.class);

    private final String root;
    private final JsonMapper json;

    CharacterReferences(@Value("${ai-studio.production.media.character-reference-root:}") String root, JsonMapper json) {
        this.root = root;
        this.json = json;
    }

    /** Empty when no library is configured: then no shot may show a character. */
    public List<Reference> load() {
        return load(true);
    }

    public List<Reference> load(boolean includeNova) {
        if (root.isBlank()) {
            return List.of();
        }
        try {
            Path directory = Path.of(root).toRealPath();
            Catalog catalog = json.readValue(Files.readString(directory.resolve("references.json")), Catalog.class);
            if (catalog.schemaVersion() != 1) {
                throw new IOException("Unsupported reference catalog");
            }
            List<Reference> references = new ArrayList<>();
            for (Entry entry : catalog.references()) {
                if (!includeNova && "NOVA".equalsIgnoreCase(entry.characterId())) {
                    continue;
                }
                Path file = directory.resolve(entry.file()).normalize();
                if (!file.startsWith(directory) || !entry.sha256().equals(FixtureCatalog.sha256(Files.readAllBytes(file)))) {
                    throw new IOException("Reference file differs from its catalog: " + entry.file());
                }
                references.add(new Reference(entry.characterId(), entry.version(), entry.view(), entry.file(),
                        entry.sha256(), entry.approved()));
            }
            return List.copyOf(references);
        } catch (IOException | RuntimeException e) {
            log.warn("Character reference library refused: {}", e.getMessage());
            throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "The character reference library is not intact.");
        }
    }

    /** Exactly the file frozen into the request. A missing or changed file stops the work; nothing replaces it. */
    byte[] read(Reference reference) {
        try {
            Path directory = Path.of(root).toRealPath();
            Path file = directory.resolve(reference.file()).normalize();
            byte[] content = file.startsWith(directory) ? Files.readAllBytes(file) : new byte[0];
            if (!reference.sha256().equals(FixtureCatalog.sha256(content))) {
                throw new IOException("Reference file changed");
            }
            return content;
        } catch (IOException | RuntimeException e) {
            throw MediaFailure.blocked("MEDIA_REFERENCE_INTEGRITY", "A frozen character reference is missing or changed");
        }
    }
}
