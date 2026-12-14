package com.aistudio.production.stage.fake;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.script.ScriptVerdict;
import com.aistudio.production.worker.WorkerEnvelopes;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Local E2E helper, not a regression test: it plays the user's role in the file exchange (Claude draft and Codex
 * review) with the bundled FAKE planning fixtures ({@link FakeWorkerAuthor}), so a real app run can go from request to
 * MP4 offline. Skipped unless {@code AI_STUDIO_E2E_MODE} is set. Modes: {@code docs} writes server-held copies of the
 * fixture documents to {@code AI_STUDIO_E2E_DOCS}; {@code answer} answers every request file under
 * {@code AI_STUDIO_E2E_EXCHANGE} that has no draft yet. The local Worker (V2-05C) does the same without this tool.
 */
@Tag("e2e-tool")
class E2eWorkerAuthorTool {
    static final JsonMapper JSON = JsonMapper.builder().build();
    final FakeWorkerAuthor author = new FakeWorkerAuthor(JSON);

    @Test
    void run() throws Exception {
        String mode = System.getenv("AI_STUDIO_E2E_MODE");
        assumeTrue(mode != null, "E2E author tool not requested");
        if ("docs".equals(mode)) {
            Path out = Files.createDirectories(Path.of(System.getenv("AI_STUDIO_E2E_DOCS")));
            for (var topic : author.fixtures().topics()) {
                for (var doc : topic.documents()) {
                    Map<String, Object> file = new LinkedHashMap<>();
                    file.put("url", FakeWorkerAuthor.url(topic.key(), doc));
                    file.put("title", doc.title());
                    file.put("publisher", doc.publisher());
                    file.put("text", doc.text() + FakeWorkerAuthor.SUFFIX);
                    file.put("verifiedBy", "local-e2e");
                    file.put("verifiedAt", "2026-11-30T00:00:00Z");
                    Files.writeString(out.resolve(topic.key() + "-" + doc.id() + ".json"), JSON.writeValueAsString(file));
                }
            }
            return;
        }
        Path root = Path.of(System.getenv("AI_STUDIO_E2E_EXCHANGE"));
        try (var files = Files.list(root.resolve("requestScript"))) {
            for (Path request : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                Path draft = root.resolve("draftScript").resolve(request.getFileName());
                if (!Files.exists(draft)) {
                    answer(root, request);
                }
            }
        }
    }

    private void answer(Path root, Path requestFile) throws Exception {
        JsonNode request = JSON.readTree(Files.readString(requestFile, StandardCharsets.UTF_8));
        JsonNode id = request.path("identity");
        var identity = new WorkerExchange.Identity(id.path("schemaVersion").asInt(), id.path("jobId").asLong(),
                id.path("requestId").asLong(), id.path("stepId").asLong(),
                ProductionStage.valueOf(id.path("stage").asString()), id.path("attempt").asInt(),
                id.path("epoch").asLong(), id.path("inputSha256").asString(),
                id.path("selectionSha256").isNull() ? null : id.path("selectionSha256").asString());
        String input = request.path("input").asString();
        String instructions = request.path("instructions").asString();
        String payload = author.draft(identity.stage(), input, instructions);
        String review = author.review(identity.stage(), input, instructions, payload,
                ScriptVerdict.Word.valueOf(System.getenv().getOrDefault("AI_STUDIO_E2E_VERDICT", "PASS")));
        Files.createDirectories(root.resolve("draftScript"));
        Files.createDirectories(root.resolve("resultScript"));
        String name = requestFile.getFileName().toString();
        Files.writeString(root.resolve("draftScript").resolve(name), WorkerEnvelopes.writeDraft(identity, payload, JSON));
        Files.writeString(root.resolve("resultScript").resolve(name),
                WorkerEnvelopes.writeReview(identity, CanonicalJson.sha256Hex(payload), review, JSON));
        System.out.println("answered " + identity.stage() + " " + name);
    }
}
