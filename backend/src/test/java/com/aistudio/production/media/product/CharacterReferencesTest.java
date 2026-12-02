package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.shared.api.ApiException;

import tools.jackson.databind.json.JsonMapper;

class CharacterReferencesTest {
    @Test
    void onlyTheRegisteredBytesAreFrozenAndRead(@TempDir Path root) throws Exception {
        Path file = Files.createDirectories(root.resolve("nova/1.0")).resolve("side.png");
        Files.writeString(file, "official");
        Files.writeString(root.resolve("references.json"), """
                {"schemaVersion":1,"references":[{"characterId":"NOVA","version":"1.0","view":"SIDE",
                "file":"nova/1.0/side.png","sha256":"%s","approved":true}]}
                """.formatted(FixtureCatalog.sha256("official".getBytes())));
        var library = new CharacterReferences(root.toString(), JsonMapper.builder().build());
        var reference = library.load().getFirst();
        assertThat(reference.file()).isEqualTo("nova/1.0/side.png");
        assertThat(library.read(reference)).asString().isEqualTo("official");
        Files.writeString(file, "redrawn");
        assertThatThrownBy(library::load).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> library.read(reference)).hasMessageContaining("missing or changed");
        Files.delete(file);
        assertThatThrownBy(() -> library.read(reference)).hasMessageContaining("missing or changed");
        assertThat(new CharacterReferences("", JsonMapper.builder().build()).load()).isEmpty();
    }
}
