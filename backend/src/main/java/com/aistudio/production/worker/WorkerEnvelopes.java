package com.aistudio.production.worker;

import java.util.LinkedHashMap;
import java.util.Map;

import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.contract.WorkerExchange.Identity;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * File envelopes of the user-run exchange. The request carries the identity, the fixed canonical input and the
 * versioned stage instructions; the draft (Claude) and review (Codex) files carry the same identity and their
 * canonical payload with its SHA-256. Parsing rebuilds the common {@link WorkerExchange} records, so a payload or
 * lineage mismatch is rejected by the common contract before any adoption.
 */
public final class WorkerEnvelopes {
    private WorkerEnvelopes() {}

    public static String request(WorkerExchange.Request request, WorkerInstructions.Instruction instruction,
            JsonMapper json) {
        return request(request, instruction, null, json);
    }

    /** @param revision previous script and its verdict as data, or null */
    public static String request(WorkerExchange.Request request, WorkerInstructions.Instruction instruction,
            String revision, JsonMapper json) {
        return request(request, instruction, revision, null, json);
    }

    public static String request(WorkerExchange.Request request, WorkerInstructions.Instruction instruction,
            String revision, com.aistudio.production.content.ExpertPrompts.Selection expert, JsonMapper json) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemaVersion", 1);
        body.put("type", "requestScript");
        body.put("identity", identity(request.identity()));
        body.put("instructionsVersion", instruction.version());
        body.put("instructionsSha256", instruction.sha256());
        body.put("instructions", instruction.text());
        if (instruction.composed()) {
            body.put("instructionComposition", "channel-budget-1");
        }
        if (expert != null) {
            body.put(com.aistudio.production.content.ExpertPrompts.FIELD, expert);
        }
        body.put("input", request.canonicalInput());
        if (revision != null) {
            body.put("revision", json.readTree(revision));
        }
        body.put("output", Map.of("draft", "draftScript/" + name(request.identity()),
                "review", "resultScript/" + name(request.identity())));
        return json.writeValueAsString(body);
    }

    public static String name(Identity id) {
        return "%d-%d-%d.json".formatted(id.jobId(), id.attempt(), id.epoch());
    }

    public static WorkerExchange.Draft draft(String file, JsonMapper json) {
        JsonNode node = json.readTree(file);
        require(node, "draftScript");
        String payload = node.path("payload").asString("");
        return new WorkerExchange.Draft(identity(node.path("identity")), payload, node.path("payloadSha256").asString(""));
    }

    public static WorkerExchange.Review review(String file, JsonMapper json) {
        JsonNode node = json.readTree(file);
        require(node, "resultScript");
        return new WorkerExchange.Review(identity(node.path("identity")), node.path("draftSha256").asString(""),
                node.path("payload").asString(""), node.path("payloadSha256").asString(""));
    }

    /** Helper for tools and tests: a draft envelope over a canonical payload. */
    public static String writeDraft(Identity identity, String payload, JsonMapper json) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemaVersion", 1);
        body.put("type", "draftScript");
        body.put("identity", identity(identity));
        body.put("payload", payload);
        body.put("payloadSha256", CanonicalJson.sha256Hex(payload));
        return json.writeValueAsString(body);
    }

    public static String writeReview(Identity identity, String draftSha256, String payload, JsonMapper json) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemaVersion", 1);
        body.put("type", "resultScript");
        body.put("identity", identity(identity));
        body.put("draftSha256", draftSha256);
        body.put("payload", payload);
        body.put("payloadSha256", CanonicalJson.sha256Hex(payload));
        return json.writeValueAsString(body);
    }

    private static void require(JsonNode node, String type) {
        if (node.path("schemaVersion").asInt() != 1 || !type.equals(node.path("type").asString(""))) {
            throw new IllegalArgumentException("Unexpected Worker envelope type");
        }
    }

    static Map<String, Object> identity(Identity id) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schemaVersion", id.schemaVersion());
        m.put("jobId", id.jobId());
        m.put("requestId", id.requestId());
        m.put("stepId", id.stepId());
        m.put("stage", id.stage().name());
        m.put("attempt", id.attempt());
        m.put("epoch", id.epoch());
        m.put("inputSha256", id.inputSha256());
        m.put("selectionSha256", id.selectionSha256());
        return m;
    }

    static Identity identity(JsonNode n) {
        return new Identity(n.path("schemaVersion").asInt(), n.path("jobId").asLong(), n.path("requestId").asLong(),
                n.path("stepId").asLong(), ProductionStage.valueOf(n.path("stage").asString("")),
                n.path("attempt").asInt(), n.path("epoch").asLong(), n.path("inputSha256").asString(""),
                n.path("selectionSha256").isNull() || n.path("selectionSha256").isMissingNode() ? null
                        : n.path("selectionSha256").asString());
    }
}
