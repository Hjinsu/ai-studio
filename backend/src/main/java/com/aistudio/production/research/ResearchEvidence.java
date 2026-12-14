package com.aistudio.production.research;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.aistudio.production.content.ExpertPrompts;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionDiscovery.EvaluatedCandidate;
import com.aistudio.production.contract.ProductionDiscovery.Mode;
import com.aistudio.production.contract.ProductionPlanning.EvidenceDocument;
import com.aistudio.production.contract.ProductionPlanning.EvidenceExcerpt;
import com.aistudio.production.contract.ProductionPlanning.EvidencePack;
import com.aistudio.production.discovery.DiscoverySelections;
import com.aistudio.production.discovery.persistence.ProductionDiscoveryMapper;
import com.aistudio.production.media.storage.MediaProfileMapper;

import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the evidence state of a request (V2-05C). A request needs evidence when its frozen expert prompts are
 * version 4; every earlier request is untouched. Packs are read back from the stored documents and checked
 * against their frozen hash, so new or changed documents never alter an existing pack.
 */
@Service
public class ResearchEvidence {
    /** Candidates one request may try, the first included: at most one switch. */
    public static final int MAX_CANDIDATES = 2;

    public enum State {
        /** Not a version 4 request: selection and RESEARCH run as before. */
        NOT_REQUIRED,
        /** Nothing to collect yet (no evaluation, no eligible candidate, or a MANUAL choice is awaited). */
        NOT_YET,
        PENDING,
        READY,
        UNAVAILABLE
    }

    public record Status(State state, Set<Integer> ready, Integer next) {}

    public record PackView(int candidateId, String title, String status, String reason, String packSha256,
            java.time.Instant createdAt, List<DocumentView> documents) {}

    public record DocumentView(String documentHash, String source, String tier, String kind, String title,
            String publisher, String url, String publishedOn, String license, java.time.Instant retrievedAt,
            int excerpts) {}

    private final ResearchEvidenceMapper mapper;
    private final MediaProfileMapper profiles;
    private final ProductionDiscoveryMapper discovery;
    private final JsonMapper json;

    ResearchEvidence(ResearchEvidenceMapper mapper, MediaProfileMapper profiles, ProductionDiscoveryMapper discovery,
            JsonMapper json) {
        this.mapper = mapper;
        this.profiles = profiles;
        this.discovery = discovery;
        this.json = json;
    }

    public boolean required(long requestId) {
        var profile = profiles.find(requestId);
        if (profile == null) {
            return false;
        }
        var selection = ExpertPrompts.fromProfile(profile.json(), profile.hash(), json);
        return selection != null && ExpertPrompts.collectsResearch(selection.version());
    }

    public Status status(long requestId) {
        if (!required(requestId)) {
            return new Status(State.NOT_REQUIRED, Set.of(), null);
        }
        var batch = discovery.read(requestId);
        if (batch == null || batch.evaluationJson() == null) {
            return new Status(State.NOT_YET, Set.of(), null);
        }
        Map<Integer, ResearchEvidenceMapper.PackRow> packs = new LinkedHashMap<>();
        for (var row : mapper.packs(requestId)) {
            packs.put(row.candidateId(), row);
        }
        Set<Integer> ready = packs.values().stream().filter(row -> "READY".equals(row.status()))
                .map(ResearchEvidenceMapper.PackRow::candidateId).collect(Collectors.toUnmodifiableSet());
        long failed = packs.values().stream().filter(row -> "FAILED".equals(row.status())).count();
        if (batch.selectedCandidateId() != null) {
            return new Status(State.READY, ready, null);
        }
        List<Integer> targets;
        if (batch.selectionMode() == Mode.MANUAL) {
            if (batch.chosenCandidateId() == null) {
                return new Status(State.NOT_YET, ready, null);
            }
            targets = List.of(batch.chosenCandidateId());
        } else {
            targets = DiscoverySelections.ranked(List.of(json.readValue(batch.evaluationJson(),
                    EvaluatedCandidate[].class))).stream().map(EvaluatedCandidate::candidateId).toList();
            if (targets.isEmpty()) {
                return new Status(State.NOT_YET, ready, null); // SELECT itself fails with no eligible candidate
            }
        }
        if (targets.stream().anyMatch(ready::contains)) {
            return new Status(State.READY, ready, null);
        }
        Integer next = targets.stream().filter(id -> !packs.containsKey(id)).findFirst().orElse(null);
        if (next == null || failed >= MAX_CANDIDATES) {
            return new Status(State.UNAVAILABLE, ready, null);
        }
        return new Status(State.PENDING, ready, next);
    }

    /** The frozen pack of a candidate, or null when it has none; a pack whose hash differs is refused. */
    public EvidencePack pack(long requestId, int candidateId) {
        var row = mapper.packs(requestId).stream()
                .filter(pack -> pack.candidateId() == candidateId && "READY".equals(pack.status()))
                .findFirst().orElse(null);
        if (row == null) {
            return null;
        }
        var documents = documents(mapper.items(row.id()));
        String hash = packHash(documents);
        if (!hash.equals(row.packSha256())) {
            throw new IllegalStateException("Evidence pack " + row.id() + " no longer matches its frozen hash");
        }
        return new EvidencePack(hash, documents);
    }

    public List<PackView> view(long requestId) {
        Map<Integer, String> titles = new LinkedHashMap<>();
        var batch = discovery.read(requestId);
        if (batch != null && batch.evaluationJson() != null) {
            for (var candidate : json.readValue(batch.evaluationJson(), EvaluatedCandidate[].class)) {
                titles.put(candidate.candidateId(), candidate.candidate().title());
            }
        }
        List<PackView> views = new ArrayList<>();
        for (var row : mapper.packs(requestId)) {
            List<DocumentView> documents = new ArrayList<>();
            Map<String, Integer> excerpts = new LinkedHashMap<>();
            for (var item : mapper.items(row.id())) {
                excerpts.merge(item.documentHash(), 1, Integer::sum);
            }
            excerpts.forEach((hash, count) -> {
                var document = mapper.document(hash);
                documents.add(new DocumentView(hash, document.source(), document.tier(), document.kind(),
                        document.title(), document.publisher(), document.url(), document.publishedOn(),
                        document.license(), document.retrievedAt().toInstant(ZoneOffset.UTC), count));
            });
            views.add(new PackView(row.candidateId(), titles.get(row.candidateId()), row.status(), row.reason(),
                    row.packSha256(), row.createdAt().toInstant(ZoneOffset.UTC), documents));
        }
        return views;
    }

    List<EvidenceDocument> documents(List<ResearchEvidenceMapper.ItemRow> items) {
        Map<String, List<EvidenceExcerpt>> excerpts = new LinkedHashMap<>();
        Map<String, ResearchEvidenceMapper.DocumentRow> rows = new LinkedHashMap<>();
        for (var item : items) {
            var document = rows.computeIfAbsent(item.documentHash(), mapper::document);
            if (document == null || item.excerptEnd() > document.body().length()) {
                throw new IllegalStateException("Evidence item points outside its document");
            }
            excerpts.computeIfAbsent(item.documentHash(), key -> new ArrayList<>()).add(new EvidenceExcerpt(
                    item.questionIndex(), item.excerptStart(), item.excerptEnd(),
                    document.body().substring(item.excerptStart(), item.excerptEnd())));
        }
        List<EvidenceDocument> documents = new ArrayList<>();
        excerpts.forEach((hash, list) -> {
            var row = rows.get(hash);
            documents.add(new EvidenceDocument(hash, row.url(), row.title(), row.publisher(), row.publishedOn(),
                    row.retrievedAt().toInstant(ZoneOffset.UTC).toString(), row.source(), row.kind(), row.tier(),
                    row.license(), List.copyOf(list)));
        });
        return List.copyOf(documents);
    }

    static String packHash(List<EvidenceDocument> documents) {
        return PlanningJson.encode(documents).hash();
    }
}
