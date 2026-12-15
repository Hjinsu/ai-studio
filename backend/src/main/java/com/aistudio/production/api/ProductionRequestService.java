package com.aistudio.production.api;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aistudio.channel.Channel;
import com.aistudio.channel.ChannelMediaOptions;
import com.aistudio.channel.ChannelService;
import com.aistudio.production.contract.ProductionDiscovery;
import com.aistudio.production.contract.ProductionDiscovery.EvaluatedCandidate;
import com.aistudio.production.contract.ProductionDiscovery.Mode;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.contract.ProductionMediaBudget;
import com.aistudio.production.media.product.RealMediaWork;
import com.aistudio.production.contract.MediaProfile;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.media.MediaAvailability;
import com.aistudio.production.media.storage.MediaProfileMapper;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionSpec;
import com.aistudio.production.planning.PlanningResultMapper;
import com.aistudio.production.planning.PlanningAvailability;
import com.aistudio.production.discovery.persistence.ProductionDiscoveryMapper;
import com.aistudio.production.discovery.persistence.ProductionDiscoveryMapper.Batch;
import com.aistudio.content.command.CanonicalJson;
import com.aistudio.production.contract.ProductionStatus;
import com.aistudio.production.contract.StepStatus;
import com.aistudio.production.api.ProductionRequestController.WorkerReason;
import com.aistudio.production.api.ProductionRequestController.WorkerStatus;
import com.aistudio.production.execution.ExecutionProperties;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.api.PageResponse;
import com.aistudio.shared.api.PageResponse.PageQuery;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.databind.json.JsonMapper;

@Service
class ProductionRequestService {
    record Created(ProductionRequestMapper.Request request, boolean replayed) {}

    private final ProductionRequestMapper mapper;
    private final ChannelService channels;
    private final ProductionDiscoveryMapper discovery;
    private final JsonMapper json;
    private final BudgetControlLock control;
    private final LockRetryingTransactions transactions;
    private final PlanningResultMapper planningResults;
    private final String shortsPipeline;
    private final MediaAvailability media;
    private final MediaProfileMapper profiles;
    private final RealMediaWork realMedia;
    private final boolean realPipelineEnabled;
    private final boolean attemptPipelineEnabled;
    private final int dailyRequestLimit;
    private final boolean attemptFakeSuppliers;
    private final com.aistudio.production.execution.ProductionHolds holds;
    private final com.aistudio.production.media.product.CharacterReferences references;
    private final org.springframework.beans.factory.ObjectProvider<com.aistudio.production.localworker.LocalWorkerGrants> localWorker;
    /** New requests freeze ifnova-expert-prompts-5 and collect research evidence when this is on (V2-05C). */
    private final boolean researchEvidence;
    private final boolean v8Prompts;
    private final int bucketMarginFrames;
    private final com.aistudio.budget.BudgetUsageService budgetUsage;
    private final com.aistudio.budget.ExchangeRateService rates;
    private final java.time.Clock clock;
    private final com.aistudio.production.research.ResearchEvidence evidence;

    ProductionRequestService(ProductionRequestMapper mapper, ChannelService channels,
            BudgetControlLock control, LockRetryingTransactions transactions, ProductionDiscoveryMapper discovery,
            JsonMapper json, PlanningResultMapper planningResults,
            PlanningAvailability planningAvailability, MediaAvailability media, MediaProfileMapper profiles,
            RealMediaWork realMedia, @Value("${ai-studio.production.media.real-pipeline-enabled:false}") boolean realPipelineEnabled,
            @Value("${ai-studio.production.media.attempt-pipeline-enabled:false}") boolean attemptPipelineEnabled,
            @Value("${ai-studio.production.media.daily-request-limit:1}") int dailyRequestLimit,
            @Value("${ai-studio.production.media.attempt-fake-suppliers:false}") boolean attemptFakeSuppliers,
            com.aistudio.production.execution.ProductionHolds holds,
            com.aistudio.production.media.product.CharacterReferences references,
            org.springframework.beans.factory.ObjectProvider<com.aistudio.production.localworker.LocalWorkerGrants> localWorker,
            @Value("${ai-studio.production.research.collection.enabled:false}") boolean researchEvidence,
            com.aistudio.production.research.ResearchEvidence evidence,
            @Value("${ai-studio.production.worker.v8-prompts:false}") boolean v8Prompts,
            @Value("${ai-studio.local-worker.cli.structured-output:false}") boolean structuredOutput,
            com.aistudio.budget.BudgetUsageService budgetUsage, com.aistudio.budget.ExchangeRateService rates,
            @Value("${ai-studio.production.media.bucket-margin-frames:0}") int bucketMarginFrames,
            java.time.Clock clock) {
        this.bucketMarginFrames = bucketMarginFrames;
        this.budgetUsage = budgetUsage;
        this.rates = rates;
        this.clock = clock;
        if (v8Prompts && (!researchEvidence || !structuredOutput)) {
            throw new IllegalArgumentException("V8 requires structured output and server-collected research evidence");
        }
        this.v8Prompts = v8Prompts;
        this.researchEvidence = researchEvidence;
        this.evidence = evidence;
        this.localWorker = localWorker;
        this.holds = holds;
        this.references = references;
        this.attemptFakeSuppliers = attemptFakeSuppliers;
        if (dailyRequestLimit < 1) {
            throw new IllegalArgumentException("The daily request limit must be positive");
        }
        this.mapper = mapper;
        this.channels = channels;
        this.control = control;
        this.transactions = transactions;
        this.discovery = discovery;
        this.realMedia = realMedia;
        this.realPipelineEnabled = realPipelineEnabled;
        this.attemptPipelineEnabled = attemptPipelineEnabled;
        this.dailyRequestLimit = dailyRequestLimit;
        this.json = json;
        this.planningResults = planningResults;
        this.media = media;
        this.profiles = profiles;
        this.shortsPipeline = planningAvailability.ready() ? ProductionPlanning.PIPELINE : ProductionDiscovery.PIPELINE;
    }

    @Transactional(readOnly = true)
    public ProductionRequestController.Planning planning(long actorId, long id) {
        var request = mapper.byId(id);
        requireOwner(request, actorId);
        var results = planningResults.applied(id).stream().map(result -> {
            if (!PlanningJson.matches(result.bodyJson(), result.bodyHash())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Planning result integrity check failed.");
            }
            Object body = switch (result.stage()) {
                case RESEARCH -> json.readValue(result.bodyJson(), ProductionPlanning.Research.class);
                case SCRIPT -> json.readValue(result.bodyJson(), ProductionPlanning.Script.class);
                case SCENES -> json.readValue(result.bodyJson(), ProductionPlanning.Scenes.class);
                default -> throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            };
            return new ProductionRequestController.PlanningResult(
                    result.operationId() == null ? null : result.operationId().toString(),
                    result.workerExchangeId() == null ? null : result.workerExchangeId().toString(),
                    result.stage(), result.bodyHash(), body,
                    json.readValue(result.validationJson(), ProductionPlanning.Validation.class));
        }).toList();
        List<ProductionSpec.Reference> catalog = List.of();
        List<ProductionRequestController.PlannedShot> shots = List.of();
        if (RealMediaProfile.ATTEMPT_PIPELINE.equals(request.pipelineVersion())) {
            var profile = profiles.find(id);
            if (profile == null || !PlanningJson.matches(profile.json(), profile.hash())) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Request profile integrity check failed.");
            }
            var frozen = json.readValue(profile.json(), RealMediaProfile.class).references();
            catalog = frozen == null ? List.of() : frozen;
            shots = shots(id);
        }
        return new ProductionRequestController.Planning(
                RealMediaProfile.workerPipeline(request.pipelineVersion()) ? "USER_FILE_WORKER" : "FAKE", results,
                catalog, shots);
    }

    /** The shots of the adopted production specification, as they will be generated. */
    private List<ProductionRequestController.PlannedShot> shots(long id) {
        return planningResults.applied(id).stream().filter(r -> r.stage() == ProductionStage.SCENES)
                .map(r -> json.readValue(r.bodyJson(), ProductionPlanning.SpecScenes.class).spec())
                .filter(Objects::nonNull).flatMap(spec -> spec.scenes().stream())
                .flatMap(scene -> scene.shots().stream().map(shot -> new ProductionRequestController.PlannedShot(shot.id(),
                        scene.id(), shot.segmentIds(), shot.imagePrompt(), shot.videoPrompt(), shot.mustNot(),
                        shot.characters())))
                .toList();
    }

    Created create(long actorId, long channelId, String type, String key, Mode selectionMode, Integer candidateCount,
            boolean mediaEnabled, String pipelineVersion) {
        boolean real = RealMediaProfile.PIPELINE.equals(pipelineVersion);
        boolean attempts = RealMediaProfile.ATTEMPT_PIPELINE.equals(pipelineVersion);
        Mode mode = selectionMode == null ? Mode.AUTO : selectionMode;
        int count = candidateCount == null ? ProductionDiscovery.DEFAULT_CANDIDATES : candidateCount;
        boolean isDefault = mode == Mode.AUTO && count == ProductionDiscovery.DEFAULT_CANDIDATES;
        boolean discoveryEnabled = "SHORTS".equals(type);
        if ((mediaEnabled || real || attempts) && !discoveryEnabled) {
            throw ApiException.validation("mediaEnabled", "Media is available for SHORTS only.");
        }
        if (mediaEnabled && (real || attempts)) {
            throw ApiException.validation("pipelineVersion", "Choose one media pipeline.");
        }
        if (!discoveryEnabled && !isDefault) {
            throw ApiException.validation("selectionMode", "Discovery options are available for SHORTS only.");
        }
        String hash = fingerprint(actorId + ":" + channelId + ":" + type
                + (isDefault ? "" : ":discovery:" + mode.name() + ":" + count)
                + (real || attempts ? ":media:" + pipelineVersion : mediaEnabled ? ":media:" + MediaProfile.PIPELINE : ""));
        boolean mediaReady = attempts ? attemptPipelineEnabled : real ? realPipelineEnabled && media.protectedReady() : !mediaEnabled || media.ready();
        try {
            return transactions.execute(() -> {
                ProductionRequestMapper.Request previous = mapper.byKey(key);
                if (previous != null) {
                    return replay(previous, hash);
                }
                if (!mediaReady) {
                    throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "Media production is not ready.");
                }
                control.shared();
                Channel channel = attempts ? channels.lockForSelection(channelId) : channels.lockShared(channelId);
                if (!"ACTIVE".equals(channel.status())) {
                    throw new ApiException(ErrorCode.POLICY_VIOLATION, "Channel is not active.");
                }
                var config = channels.latestConfigInTransaction(channelId);
                long configId = config.id();
                var options = config.providerOptionsJson() == null ? null
                        : json.readValue(config.providerOptionsJson(),
                                new tools.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
                try {
                    // A-H01/A-M02: every new request of a fixed-strategy channel (any pipeline, including the
                    // existing fixed and discovery paths) must match the strategy's language and format. Replays of
                    // stored requests return above and channels without a strategy are unaffected.
                    ChannelMediaOptions.requireCompatible(options, channel.language(), type);
                } catch (IllegalArgumentException e) {
                    throw new ApiException(ErrorCode.POLICY_VIOLATION, e.getMessage());
                }
                var animation = com.aistudio.channel.AnimationProfile.from(options);
                if (animation != null && !attempts) {
                    throw new ApiException(ErrorCode.POLICY_VIOLATION, "Animation requires the automatic Worker.");
                }
                if (attempts && ChannelMediaOptions.from(options).subtitlesEnabled()) {
                    // II-RV-04: v2-media-3 draws no subtitles into the picture. Refused before anything is reserved.
                    throw new ApiException(ErrorCode.POLICY_VIOLATION,
                            "v2-media-3 does not support in-video subtitles. Turn them off in the channel settings.");
                }
                BigDecimal limit = mapper.typeLimit(channelId, type);
                if (limit == null) {
                    throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET, "An active video budget is required.");
                }
                if (attempts) {
                    requireDailyRoom(channel);
                }
                String pipeline = real || attempts ? pipelineVersion : mediaEnabled ? MediaProfile.PIPELINE
                        : discoveryEnabled ? shortsPipeline : "v2-fixed-1";
                mapper.insert(channelId, configId, actorId, type, pipeline, key, hash,
                        real || attempts ? ProductionMediaBudget.requestLimit(limit) : limit);
                ProductionRequestMapper.Request request = mapper.byKey(key);
                for (ProductionStage stage : RealMediaProfile.order(pipeline)) {
                    if (animation == null || stage != ProductionStage.TTS) {
                        mapper.addStep(request.id(), stage);
                    }
                }
                if (discoveryEnabled) {
                    discovery.initialize(request.id(), mode, count, channel.language());
                }
                if (mediaEnabled || real || attempts) {
                    Object profile;
                    if (real || attempts) {
                        var base = RealMediaProfile.fromChannel(configId, channel.language(), "Puck",
                                realMedia.priceVersion(), RealMediaProfile.ExecutionMode.USER_FILE_WORKER,
                                realMedia.approvedSkus(), ChannelMediaOptions.from(options),
                                attempts && attemptFakeSuppliers ? RealMediaProfile.SupplierMode.FAKE
                                        : realMedia.supplierMode());
                        // A-H02: the final Worker instructions and TTS styles of this request are frozen now.
                        if (animation != null) {
                            var approved = references.load(true).stream().filter(r -> r.approved()
                                    && animation.matches(r.characterId(), r.version())).toList();
                            if (approved.isEmpty()) {
                                throw new ApiException(ErrorCode.PREREQUISITE_NOT_MET,
                                        "The selected character version needs an approved reference.");
                            }
                            base = base.withReferences(approved).withAnimation(animation.withMargin(bucketMarginFrames));
                        } else if (attempts) {
                            base = base.withReferences(references.load("ifnova".equals(base.contentStrategy())));
                        }
                        var prompts = attempts
                                ? com.aistudio.production.worker.WorkerInstructions.freezeAttempts(base, researchEvidence, v8Prompts)
                                : com.aistudio.production.worker.WorkerInstructions.freeze(base);
                        var composed = com.aistudio.production.worker.WorkerInstructions.withChannelContext(
                                prompts, com.aistudio.channel.ChannelPrompts.from(options),
                                planningBudget(channelId, type, request.limitKrw(), base.supplierMode(), attempts, animation));
                        profile = base.withPrompts(animation == null ? composed
                                : com.aistudio.production.worker.WorkerInstructions.animation(composed, animation));
                    } else {
                        profile = media.snapshot(configId, channel.language());
                    }
                    if (profiles.insert(request.id(), PlanningJson.encode(profile)) != 1) {
                        throw new IllegalStateException("Cannot freeze the request media profile");
                    }
                    var grants = localWorker.getIfAvailable();
                    if (attempts && grants != null && profile instanceof RealMediaProfile frozen
                            && (attemptFakeSuppliers || frozen.supplierMode() == RealMediaProfile.SupplierMode.REAL)) {
                        grants.grantAtStart(request.id(), actorId, attemptFakeSuppliers);
                    }
                }
                return new Created(request, false);
            });
        } catch (DuplicateKeyException collision) {
            ProductionRequestMapper.Request previous = mapper.byKey(key);
            if (previous == null) {
                throw collision;
            }
            return replay(previous, hash);
        }
    }

    private java.util.Map<String, Object> planningBudget(long channel, String type, BigDecimal limit,
            RealMediaProfile.SupplierMode mode, boolean attempts, com.aistudio.channel.AnimationProfile animation) {
        BigDecimal available = budgetUsage.currentUsage(channel).stream()
                .filter(bucket -> bucket.policy().contentType() == null || type.equals(bucket.policy().contentType()))
                .map(com.aistudio.budget.BudgetUsageService.UsageBucket::remainingKrw)
                .reduce(limit, BigDecimal::min).max(BigDecimal.ZERO);
        var at = clock.instant();
        var catalog = animation == null ? realMedia.planningPrices() : realMedia.animationPrices(animation);
        var prices = catalog.stream().map(sku -> {
            var item = new java.util.LinkedHashMap<String, Object>();
            item.put("sku", sku.sku());
            item.put("priceVersion", sku.priceVersion());
            item.put("currency", sku.currency());
            item.put("unitPrices", sku.unitPrices().entrySet().stream().collect(java.util.stream.Collectors.toMap(
                    entry -> entry.getKey().name(), entry -> entry.getValue().toPlainString())));
            if (animation != null && sku.generationBounds() != null) {
                var bounds = sku.generationBounds();
                item.put("imageSizePrices", bounds.imageSizePrices().entrySet().stream().collect(
                        java.util.stream.Collectors.toMap(e -> e.getKey(), e -> e.getValue().toPlainString())));
                item.put("billedFrameBounds", bounds.billedFrameBounds().entrySet().stream().collect(
                        java.util.stream.Collectors.toMap(e -> e.getKey().toString(), e -> e.getValue())));
            }
            item.put("validUntil", sku.validUntil().toString());
            item.put("dispatchable", sku.dispatchBlocker(at) == null);
            rates.reservationRate(sku.currency(), at).ifPresent(rate ->
                    item.put("reservationKrwPerUnit", rate.toPlainString()));
            return item;
        }).toList();
        return java.util.Map.of("capturedAt", at.toString(), "limitKrw", limit.toPlainString(),
                "availableKrw", available.toPlainString(), "supplierMode", mode.name(),
                "attemptBased", attempts, animation == null ? "wanSeconds" : "longCatSeconds", List.of(5, 10),
                "prices", prices);
    }

    /** The channel row is locked, so two creations of the same day cannot both find room. */
    private void requireDailyRoom(Channel channel) {
        var zone = java.time.ZoneId.of(channel.timezone());
        var today = mapper.nowUtc().atZone(java.time.ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDate();
        if (mapper.createdBetween(channel.id(), RealMediaProfile.ATTEMPT_PIPELINE, utc(today, zone),
                utc(today.plusDays(1), zone)) >= dailyRequestLimit) {
            throw new ApiException(ErrorCode.POLICY_VIOLATION, "The channel's daily production limit is reached.");
        }
    }

    private static java.time.LocalDateTime utc(java.time.LocalDate day, java.time.ZoneId zone) {
        return day.atStartOfDay(zone).withZoneSameInstant(java.time.ZoneOffset.UTC).toLocalDateTime();
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResponse<ProductionRequestController.ListItem> list(long actorId, PageQuery page) {
        return PageResponse.of(mapper.list(actorId, page.size(), page.offset()), page, mapper.count(actorId),
                row -> new ProductionRequestController.ListItem(Long.toString(row.id()), Long.toString(row.channelId()),
                        row.channelName(), row.selectedTitle(), row.status(), row.limitKrw().toPlainString(),
                        row.reservedKrw().toPlainString(), row.recognizedKrw().toPlainString(), row.createdAt()));
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public ProductionRequestController.Detail get(long actorId, long id) {
        return detail(requireOwner(mapper.byId(id), actorId));
    }

    ProductionRequestController.Detail cancel(long actorId, long id) {
        return transactions.execute(() -> {
            ProductionRequestMapper.Request request = requireOwner(mapper.lock(id), actorId);
            ProductionStatus status = request.status();
            if (request.cancelRequestedAt() == null && status != ProductionStatus.SUCCEEDED
                    && status != ProductionStatus.FAILED && status != ProductionStatus.CANCELLED) {
                mapper.requestCancel(id);
                request = mapper.byId(id);
            }
            return detail(request);
        });
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    /** V2-05C: the evidence packs collected for the request, newest decision last; never the document text. */
    public List<com.aistudio.production.research.ResearchEvidence.PackView> evidence(long actorId, long id) {
        requireOwner(mapper.byId(id), actorId);
        return evidence.view(id);
    }

    public ProductionRequestController.Discovery discovery(long actorId, long id) {
        var request = requireOwner(mapper.byId(id), actorId);
        var batch = requireBatch(id);
        return discoveryView(request, batch);
    }

    ProductionRequestController.Discovery choose(long actorId, long id, int candidateId, int version, String token, boolean confirmReview) {
        return transactions.execute(() -> {
            var request = requireOwner(mapper.lock(id), actorId);
            var batch = requireBatch(id);
            if (!batchToken(id, version).equals(token)) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            if (Objects.equals(batch.chosenCandidateId(), candidateId) && Objects.equals(batch.choiceVersion(), version)) {
                return discoveryView(request, batch);
            }
            if (batch.chosenCandidateId() != null || batch.version() != version) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            if (!awaitingSelection(request, batch)) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
            if (evaluations(batch).stream().noneMatch(candidate ->
                    candidate.candidateId() == candidateId && candidate.manuallySelectable()
                            && (!candidate.reviewRequired() || confirmReview))) {
                throw new ApiException(ErrorCode.POLICY_VIOLATION, "The candidate is not eligible for selection.");
            }
            if (discovery.choose(id, candidateId, version, actorId) != 1) {
                throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
            }
            return discoveryView(request, requireBatch(id));
        });
    }

    ProductionRequestController.Hold hold(long actorId, long id) {
        var request = mapper.byId(id);
        var hold = request == null || request.requestedBy() != actorId ? null : holds.view(id);
        if (hold == null) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        var script = hold.script();
        return new ProductionRequestController.Hold(hold.stage(), hold.code(), hold.subject(), hold.subjectSha256(),
                hold.approvable(), script == null ? null : json.readTree(script.scriptJson()),
                script == null || script.verdictJson() == null ? null : json.readTree(script.verdictJson()),
                hold.assetIds().stream().map(String::valueOf).toList(), hold.requiredChecks());
    }

    ProductionRequestController.Detail decideHold(long actorId, long id, String code, String subjectSha256,
            boolean approve, String reason) {
        holds.resolve(id, actorId, code, subjectSha256, approve, reason);
        return get(actorId, id);
    }

    private Batch requireBatch(long id) {
        var batch = discovery.read(id);
        if (batch == null) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return batch;
    }

    private boolean awaitingSelection(ProductionRequestMapper.Request request, Batch batch) {
        return request.status() == ProductionStatus.RUNNING && request.cancelRequestedAt() == null
                && batch.selectionMode() == Mode.MANUAL && batch.evaluationJson() != null
                && batch.chosenCandidateId() == null && batch.selectedCandidateId() == null
                && discovery.awaitingSelectionStage(request.id());
    }

    private ProductionRequestController.Discovery discoveryView(ProductionRequestMapper.Request request, Batch batch) {
        return new ProductionRequestController.Discovery(batch.selectionMode(), batch.candidateCount(), batch.version(),
                batchToken(request.id(), batch.version()), awaitingSelection(request, batch), evaluations(batch), batch.chosenCandidateId(),
                batch.selectedCandidateId(), batch.selectionReason());
    }

    private static String batchToken(long requestId, int version) {
        return CanonicalJson.sha256(List.of("discovery-batch", requestId, version));
    }

    private List<EvaluatedCandidate> evaluations(Batch batch) {
        return batch.evaluationJson() == null ? List.of()
                : List.of(json.readValue(batch.evaluationJson(), EvaluatedCandidate[].class));
    }

    private ProductionRequestController.Detail detail(ProductionRequestMapper.Request request) {
        var usage = mapper.usage(request.id());
        var steps = mapper.steps(request.id());
        return new ProductionRequestController.Detail(Long.toString(request.id()), Long.toString(request.channelId()),
                request.contentType(), request.status(), idString(request.contentId()), idString(request.runId()),
                request.cancelRequestedAt(), request.limitKrw().toPlainString(), usage.reservedKrw().toPlainString(),
                usage.recognizedKrw().toPlainString(), steps, workerStatus(request, steps));
    }

    private WorkerReason evidenceReason(long requestId) {
        return switch (evidence.status(requestId).state()) {
            case PENDING -> WorkerReason.EVIDENCE_COLLECTING;
            case UNAVAILABLE -> WorkerReason.EVIDENCE_UNAVAILABLE;
            default -> null;
        };
    }

    private WorkerStatus workerStatus(ProductionRequestMapper.Request request, List<ProductionRequestMapper.Step> steps) {
        if (!RealMediaProfile.workerPipeline(request.pipelineVersion()) || request.cancelRequestedAt() != null
                || (request.status() != ProductionStatus.RUNNING && request.status() != ProductionStatus.QUEUED)) {
            return null;
        }
        var first = steps.stream().filter(step -> step.status() != StepStatus.SUCCEEDED).findFirst().orElse(null);
        if (first == null || !switch (first.stage()) {
            case DISCOVER, SELECT, RESEARCH, SCRIPT, SCENES -> true;
            default -> false;
        }) {
            return null;
        }
        WorkerReason reason = WorkerReason.WAITING_FOR_USER;
        if (request.leaseValid()) {
            reason = WorkerReason.LEASE_ACTIVE;
        } else if (holds.view(request.id()) != null) {
            reason = WorkerReason.WAITING_FOR_REVIEW;
        } else if (first.stage() != ProductionStage.SELECT && instructionsUnavailable(request.id(), first.stage())) {
            reason = WorkerReason.INSTRUCTIONS_UNAVAILABLE;
        } else if (first.attempts() >= ExecutionProperties.MAX_ATTEMPTS) {
            reason = WorkerReason.ATTEMPTS_EXHAUSTED;
        } else if (first.stage() == ProductionStage.SELECT && evidenceReason(request.id()) != null) {
            reason = evidenceReason(request.id());
        } else if (first.stage() == ProductionStage.SELECT
                && discoveryView(request, requireBatch(request.id())).awaitingSelection()) {
            reason = WorkerReason.WAITING_FOR_SELECTION;
        } else if (first.status() == StepStatus.RETRY_WAIT) {
            reason = WorkerReason.RETRY_WAIT;
        } else if (first.status() != StepStatus.PENDING && first.status() != StepStatus.RUNNING) {
            return null;
        }
        return new WorkerStatus(first.stage(), reason);
    }

    /** The request cannot receive its frozen Worker instruction for this stage (A-H02, A-H03). */
    private boolean instructionsUnavailable(long requestId, ProductionStage stage) {
        var stored = profiles.find(requestId);
        if (stored == null) {
            return false;
        }
        if (!PlanningJson.matches(stored.json(), stored.hash())) {
            return true;
        }
        var profile = json.readValue(stored.json(), RealMediaProfile.class);
        return com.aistudio.production.worker.WorkerInstructions.unavailable(stage, profile) != null;
    }

    private static String idString(Long id) {
        return id == null ? null : id.toString();
    }

    private static ProductionRequestMapper.Request requireOwner(ProductionRequestMapper.Request request, long actorId) {
        if (request == null || request.requestedBy() != actorId) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return request;
    }

    private static Created replay(ProductionRequestMapper.Request request, String hash) {
        if (!request.requestHash().equals(hash)) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT);
        }
        return new Created(request, true);
    }

    private static String fingerprint(String identity) {
        try {
            byte[] input = identity.getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
