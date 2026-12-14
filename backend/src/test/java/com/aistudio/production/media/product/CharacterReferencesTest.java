package com.aistudio.production.media.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aistudio.production.contract.ProductionSpec.Reference;
import com.aistudio.production.contract.ProductionSpec.View;
import com.aistudio.shared.api.ApiException;

import tools.jackson.databind.json.JsonMapper;

class CharacterReferencesTest {
    @Test
    void aPreFileReferenceKeepsItsIdentityButCannotBeReadAsANewReference(@TempDir Path root) throws Exception {
        var json = JsonMapper.builder().build();
        register(root, "1.0");
        var library = new CharacterReferences(root.toString(), json);
        var current = library.load().getFirst();
        var old = json.readValue("""
                {"characterId":"NOVA","version":"1.0","view":"SIDE","sha256":"%s","approved":true}
                """.formatted(current.sha256()), Reference.class);
        assertThat(old.file()).isNull();
        assertThat(old.version()).isEqualTo("1.0");
        assertThat(old.view()).isEqualTo(View.SIDE);
        assertThat(old.sha256()).isEqualTo(current.sha256());
        assertThatThrownBy(() -> library.read(old)).hasMessageContaining("missing or changed");
    }

    /** A new version becomes the one new requests freeze; what earlier requests froze keeps its own file. */
    @Test
    void aNewVersionIsUsedByNewRequestsOnly(@TempDir Path root) throws Exception {
        var library = new CharacterReferences(root.toString(), JsonMapper.builder().build());
        register(root, "1.0");
        var earlier = library.load().getFirst();
        register(root, "1.1");
        assertThat(library.load()).singleElement().satisfies(reference -> {
            assertThat(reference.version()).isEqualTo("1.1");
            assertThat(library.read(reference)).asString().isEqualTo("picture 1.1");
        });
        assertThat(earlier.version()).isEqualTo("1.0");
        assertThat(library.read(earlier)).asString().isEqualTo("picture 1.0");
    }

    private static void register(Path root, String version) throws Exception {
        String picture = "picture " + version;
        Files.writeString(Files.createDirectories(root.resolve("nova/" + version)).resolve("side.png"), picture);
        Files.writeString(root.resolve("references.json"), """
                {"schemaVersion":1,"references":[{"characterId":"NOVA","version":"%s","view":"SIDE",
                "file":"nova/%s/side.png","sha256":"%s","approved":true}]}
                """.formatted(version, version, FixtureCatalog.sha256(picture.getBytes())));
    }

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
        assertThat(library.load(false)).isEmpty(); // A different channel does not depend on NOVA's asset files.
        assertThatThrownBy(() -> library.read(reference)).hasMessageContaining("missing or changed");
        Files.delete(file);
        assertThatThrownBy(() -> library.read(reference)).hasMessageContaining("missing or changed");
        assertThat(new CharacterReferences("", JsonMapper.builder().build()).load()).isEmpty();
    }
}
