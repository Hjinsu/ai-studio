package com.aistudio.production.research;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionTemplate;

import com.aistudio.production.contract.ProductionDiscovery.EvaluatedCandidate;
import com.aistudio.production.discovery.persistence.ProductionDiscoveryMapper;
import com.aistudio.production.research.ResearchSources.Found;
import com.aistudio.production.research.ResearchSources.Provider;
import com.aistudio.production.research.ResearchSources.Source;

import tools.jackson.databind.json.JsonMapper;

/**
 * Collects the evidence pack of one request candidate from the approved free APIs (V2-05C).
 *
 * <ul>
 * <li>Runs on one background thread: never inside a DB transaction, a request lease or a Worker claim.</li>
 * <li>Every external call first takes one unit of the request's allowance ({@value #REQUEST_CALLS} calls in
 * total, kept across a candidate switch and a restart) and one of the provider's daily allowance. A provider that
 * reports its free allowance spent (429, 402, 403) is not called again that UTC day.</li>
 * <li>One pass is bounded by {@link #PASS_TIME}; nothing is retried in a loop. A candidate that ends without a
 * peer-reviewed document is recorded FAILED with its reason; the request then switches once (AUTO) or is held.</li>
 * </ul>
 */
public class EvidenceCollector implements AutoCloseable {
    static final int REQUEST_CALLS = 30;
    static final int CANDIDATE_CALLS = 15;
    static final int DOCUMENTS_PER_QUESTION = 3;
    static final int DOCUMENTS_PER_PACK = 12;
    static final int QUESTIONS = 4;
    static final int RESULTS_PER_CALL = 5;
    static final Duration PASS_TIME = Duration.ofSeconds(150);
    static final Duration REUSE_WINDOW = Duration.ofDays(30);
    static final Map<Provider, Integer> DAILY_CAPS = Map.of(Provider.OPENALEX, 300, Provider.CROSSREF, 300,
            Provider.ARXIV, 100, Provider.WIKIPEDIA, 100);
    static final Map<Provider, Duration> SPACING = Map.of(Provider.OPENALEX, Duration.ofMillis(200),
            Provider.CROSSREF, Duration.ofMillis(1100), Provider.ARXIV, Duration.ofMillis(3100),
            Provider.WIKIPEDIA, Duration.ofMillis(1000));
    static final Set<String> ADMITTED_TIERS = Set.of("PEER_REVIEWED", "PREPRINT", "REFERENCE");

    private static final Logger log = LoggerFactory.getLogger(EvidenceCollector.class);

    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final ResearchEvidenceMapper mapper;
    private final ResearchEvidence evidence;
    private final ProductionDiscoveryMapper discovery;
    private final TransactionTemplate transactions;
    private final SafeHttp http;
    private final List<Source> sources;
    private final Clock clock;
    private final Sleeper sleeper;
    private final JsonMapper json;
    private final Executor executor;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    private final Map<Provider, Instant> lastCall = new EnumMap<>(Provider.class);

    EvidenceCollector(ResearchEvidenceMapper mapper, ResearchEvidence evidence, ProductionDiscoveryMapper discovery,
            TransactionTemplate transactions, SafeHttp http, List<Source> sources, Clock clock, Sleeper sleeper,
            JsonMapper json, Executor executor) {
        this.mapper = mapper;
        this.evidence = evidence;
        this.discovery = discovery;
        this.transactions = transactions;
        this.http = http;
        this.sources = List.copyOf(sources);
        this.clock = clock;
        this.sleeper = sleeper;
        this.json = json;
        this.executor = executor;
    }

    /** Starts collection for a request unless it is already running; returns immediately. */
    public void submit(long requestId) {
        if (!running.add(requestId)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    collect(requestId);
                } catch (RuntimeException e) {
                    log.warn("Evidence collection for request {} stopped: {}", requestId, e.toString());
                } finally {
                    running.remove(requestId);
                }
            });
        } catch (RuntimeException rejected) {
            running.remove(requestId);
            throw rejected;
        }
    }

    @Override
    public void close() {
        if (executor instanceof ExecutorService service) {
            service.shutdownNow();
        }
    }

    boolean running(long requestId) {
        return running.contains(requestId);
    }

    /** One pass: collects for the next candidate, and once more after a failure in AUTO mode. */
    void collect(long requestId) {
        Instant deadline = clock.instant().plus(PASS_TIME);
        for (int round = 0; round < ResearchEvidence.MAX_CANDIDATES; round++) {
            var status = evidence.status(requestId);
            if (status.state() != ResearchEvidence.State.PENDING) {
                return;
            }
            int candidateId = status.next();
            mapper.ensureBudget(requestId);
            if (mapper.takeCandidate(requestId, ResearchEvidence.MAX_CANDIDATES) != 1) {
                record(requestId, candidateId, Outcome.failed("CANDIDATE_LIMIT"));
                continue;
            }
            EvaluatedCandidate candidate = candidate(requestId, candidateId);
            Outcome outcome = candidate == null ? Outcome.failed("CANDIDATE_MISSING")
                    : collectCandidate(requestId, candidate, deadline);
            record(requestId, candidateId, outcome);
            log.info("Evidence for request {} candidate {} \"{}\": {}{}", requestId, candidateId,
                    candidate == null ? "" : candidate.candidate().title(), outcome.status(),
                    outcome.reason() == null ? " (" + outcome.items().size() + " excerpts)" : " " + outcome.reason());
            if (outcome.reason() != null && outcome.reason().equals("TIME_LIMIT")) {
                return;
            }
        }
    }

    record Item(String documentHash, int questionIndex, int start, int end) {}

    record Outcome(String status, String reason, List<Item> items) {
        static Outcome failed(String reason) {
            return new Outcome("FAILED", reason, List.of());
        }
    }

    private EvaluatedCandidate candidate(long requestId, int candidateId) {
        var batch = discovery.read(requestId);
        if (batch == null || batch.evaluationJson() == null) {
            return null;
        }
        for (var candidate : json.readValue(batch.evaluationJson(), EvaluatedCandidate[].class)) {
            if (candidate.candidateId() == candidateId) {
                return candidate;
            }
        }
        return null;
    }

    private static final class Stop extends Exception {
        final String reason;

        Stop(String reason) {
            super(reason, null, false, false);
            this.reason = reason;
        }
    }

    Outcome collectCandidate(long requestId, EvaluatedCandidate evaluated, Instant deadline) {
        var candidate = evaluated.candidate();
        List<String> questions = new ArrayList<>();
        if (candidate.evidencePlan() != null) {
            candidate.evidencePlan().stream().map(plan -> plan.searchQuestion())
                    .filter(question -> question != null && !question.isBlank()).limit(QUESTIONS)
                    .forEach(questions::add);
        }
        if (questions.isEmpty() && candidate.centralQuestion() != null) {
            questions.add(candidate.centralQuestion());
        }
        Map<String, ResearchEvidenceMapper.DocumentRow> chosen = new LinkedHashMap<>();
        List<Item> items = new ArrayList<>();
        int[] calls = {0};
        String stopped = null;
        try {
            for (int index = 0; index < questions.size() && chosen.size() < DOCUMENTS_PER_PACK; index++) {
                List<String> words = EvidenceText.words(questions.get(index));
                if (words.size() < 2) {
                    words = EvidenceText.words(questions.get(index) + " " + candidate.coreTopic());
                }
                if (words.isEmpty()) {
                    continue;
                }
                for (var document : question(requestId, index, words, chosen.keySet(), calls, deadline)) {
                    if (chosen.size() >= DOCUMENTS_PER_PACK) {
                        break;
                    }
                    chosen.put(document.documentHash(), document);
                    for (var span : EvidenceText.excerpts(document.body(), words)) {
                        items.add(new Item(document.documentHash(), index, span.start(), span.end()));
                    }
                }
            }
        } catch (Stop stop) {
            stopped = stop.reason;
        }
        if (chosen.values().stream().noneMatch(document -> "PEER_REVIEWED".equals(document.tier()))) {
            return Outcome.failed(stopped != null ? stopped
                    : chosen.isEmpty() ? "NO_DOCUMENTS" : "NO_PEER_REVIEWED");
        }
        return new Outcome("READY", null, List.copyOf(items));
    }

    /** Documents for one question: earlier documents first, then sources in order until one is peer reviewed. */
    private List<ResearchEvidenceMapper.DocumentRow> question(long requestId, int index, List<String> words,
            Set<String> taken, int[] calls, Instant deadline) throws Stop {
        List<ResearchEvidenceMapper.DocumentRow> picked = new ArrayList<>();
        Set<String> enabled = new java.util.HashSet<>();
        sources.forEach(source -> enabled.add(source.provider().name()));
        LocalDateTime since = LocalDateTime.ofInstant(clock.instant().minus(REUSE_WINDOW), ZoneOffset.UTC);
        for (var row : mapper.reusable(String.join(" ", words), since, DOCUMENTS_PER_QUESTION * 2)) {
            if (picked.size() < DOCUMENTS_PER_QUESTION && enabled.contains(row.source())
                    && ADMITTED_TIERS.contains(row.tier()) && !taken.contains(row.documentHash())
                    && EvidenceText.relevant(words, row.title(), row.body())) {
                picked.add(row);
            }
        }
        if (picked.stream().anyMatch(p -> "PEER_REVIEWED".equals(p.tier()))) {
            return picked; // a held peer-reviewed document answers it: no new download
        }
        for (Source source : sources) {
            if (enough(picked)) {
                break;
            }
            if (source.provider() == Provider.WIKIPEDIA && index > 0) {
                continue; // reference text only for the first, most basic question
            }
            for (Found found : call(requestId, source, words, calls, deadline)) {
                if (picked.size() >= DOCUMENTS_PER_QUESTION) {
                    break;
                }
                if (!ADMITTED_TIERS.contains(found.tier()) || !EvidenceText.relevant(words, found.title(),
                        found.body())) {
                    continue;
                }
                var row = store(found);
                if (!taken.contains(row.documentHash())
                        && picked.stream().noneMatch(p -> p.documentHash().equals(row.documentHash()))) {
                    picked.add(row);
                }
            }
        }
        return picked;
    }

    private static boolean enough(List<ResearchEvidenceMapper.DocumentRow> picked) {
        return picked.size() >= DOCUMENTS_PER_QUESTION
                || (picked.size() >= 2 && picked.stream().anyMatch(p -> "PEER_REVIEWED".equals(p.tier())));
    }

    private ResearchEvidenceMapper.DocumentRow store(Found found) {
        String hash = SafeHttp.sha256(found.body().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var existing = mapper.document(hash);
        if (existing != null) {
            return existing; // same text already held: the first retrieval's record stays
        }
        var row = new ResearchEvidenceMapper.DocumentRow(hash, found.provider().name(), found.kind(), found.tier(),
                found.url(), found.title(), found.publisher(), found.authors(), found.publishedOn(),
                found.license(), found.externalId(), found.rawSha256(), found.body(),
                LocalDateTime.ofInstant(clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                        ZoneOffset.UTC));
        mapper.insertDocument(row);
        var stored = mapper.document(hash);
        return stored == null ? row : stored;
    }

    private List<Found> call(long requestId, Source source, List<String> words, int[] calls, Instant deadline)
            throws Stop {
        Provider provider = source.provider();
        LocalDate day = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        for (int attempt = 0; attempt < 2; attempt++) {
            if (!clock.instant().isBefore(deadline)) {
                throw new Stop("TIME_LIMIT");
            }
            if (calls[0] >= CANDIDATE_CALLS) {
                throw new Stop("CANDIDATE_CALL_LIMIT");
            }
            mapper.ensureUsage(provider.name(), day);
            if (mapper.exhaustedReason(provider.name(), day) != null) {
                return List.of();
            }
            if (mapper.takeCall(requestId, REQUEST_CALLS) != 1) {
                throw new Stop("REQUEST_CALL_LIMIT");
            }
            calls[0]++;
            if (mapper.takeProviderCall(provider.name(), day, DAILY_CAPS.get(provider)) != 1) {
                mapper.exhaust(provider.name(), day, "LOCAL_DAILY_CAP");
                return List.of();
            }
            pace(provider);
            SafeHttp.Response response;
            try {
                response = http.get(source.search(words, RESULTS_PER_CALL), source.mediaTypes(), deadline);
            } catch (IOException e) {
                log.warn("Evidence source {} for request {} failed: {}", provider, requestId, e.getMessage());
                return List.of();
            } finally {
                lastCall.put(provider, clock.instant());
            }
            int code = response.status();
            if (code == 200) {
                try {
                    return source.parse(response.body()).stream().map(found -> withRaw(found, response.rawSha256()))
                            .toList();
                } catch (IOException | RuntimeException e) {
                    log.warn("Evidence source {} returned an unreadable reply: {}", provider, e.toString());
                    return List.of();
                }
            }
            if (code == 429 && attempt == 0 && retryAfterSeconds(response) <= 5) {
                sleep(Duration.ofSeconds(Math.max(1, retryAfterSeconds(response))));
                continue; // one delayed retry; it takes its own call from both allowances
            }
            if (code == 429 || code == 402 || code == 403) {
                mapper.exhaust(provider.name(), day, "HTTP_" + code);
                log.warn("Evidence source {} refused with {}; not called again today (UTC)", provider, code);
                return List.of();
            }
            log.warn("Evidence source {} answered {}", provider, code);
            return List.of();
        }
        return List.of();
    }

    private static Found withRaw(Found found, String rawSha256) {
        return new Found(found.provider(), found.kind(), found.tier(), found.url(), found.title(), found.publisher(),
                found.authors(), found.publishedOn(), found.license(), found.externalId(), found.body(), rawSha256);
    }

    private static int retryAfterSeconds(SafeHttp.Response response) {
        String value = response.headers().get("retry-after");
        try {
            return value == null ? 1 : Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE; // an HTTP date or anything else: treat as a long wait
        }
    }

    private void pace(Provider provider) throws Stop {
        Instant previous = lastCall.get(provider);
        if (previous != null) {
            Duration wait = Duration.between(clock.instant(), previous.plus(SPACING.get(provider)));
            if (!wait.isNegative() && !wait.isZero()) {
                sleep(wait);
            }
        }
    }

    private void sleep(Duration duration) throws Stop {
        try {
            sleeper.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Stop("INTERRUPTED");
        }
    }

    private void record(long requestId, int candidateId, Outcome outcome) {
        try {
            transactions.executeWithoutResult(status -> {
                String hash = null;
                if ("READY".equals(outcome.status())) {
                    List<ResearchEvidenceMapper.ItemRow> rows = new ArrayList<>();
                    for (int i = 0; i < outcome.items().size(); i++) {
                        var item = outcome.items().get(i);
                        rows.add(new ResearchEvidenceMapper.ItemRow(0, i + 1, item.documentHash(),
                                item.questionIndex(), item.start(), item.end()));
                    }
                    hash = ResearchEvidence.packHash(evidence.documents(rows));
                }
                var pack = new ResearchEvidenceMapper.NewPack(requestId, candidateId, outcome.status(),
                        outcome.reason(), hash);
                mapper.insertPack(pack);
                for (int i = 0; i < outcome.items().size(); i++) {
                    var item = outcome.items().get(i);
                    mapper.insertItem(new ResearchEvidenceMapper.ItemRow(pack.getId(), i + 1, item.documentHash(),
                            item.questionIndex(), item.start(), item.end()));
                }
            });
        } catch (DuplicateKeyException already) {
            log.info("Evidence for request {} candidate {} was already recorded", requestId, candidateId);
        }
    }
}
