package com.aistudio.production.media.product;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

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

    private final String root;
    private final JsonMapper json;

    CharacterReferences(@Value("${ai-studio.production.media.character-reference-root:}") String root, JsonMapper json) {
        this.root = root;
        this.json = json;
    }

    /** Empty when no library is configured: then no shot may show a character. */
    public List<Reference> load() {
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
                Path file = directory.resolve(entry.file()).normalize();
                if (!file.startsWith(directory) || !entry.sha256().equals(FixtureCatalog.sha256(Files.readAllBytes(file)))) {
                    throw new IOException("Reference file differs from its catalog");
                }
                references.add(new Reference(entry.characterId(), entry.version(), entry.view(), entry.sha256(),
                        entry.approved()));
            }
            return List.copyOf(references);
        } catch (IOException | RuntimeException e) {
            throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "The character reference library is not intact.");
        }
    }
}
