package com.aistudio.production.cost;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.aistudio.production.contract.MediaEffectPort.Payload;
import com.aistudio.production.contract.MediaStore;
import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionCostPort.Outcome;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.cost.EffectAttemptMapper.Attempt;
import com.aistudio.production.cost.EffectAttemptService.Observation;
import com.aistudio.production.cost.ProductionCostMapper.Operation;
import com.aistudio.production.media.storage.MediaMetadata;
import com.aistudio.production.media.storage.WorkspaceMediaStore;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.LockRetryingTransactions;

import tools.jackson.databind.json.JsonMapper;

/**
 * Files of a v2-media-3 attempt, kept with the V2-04 contract and tables: proof with a fixed 24 hour deadline, staged
 * assets, published files, adoption. Money is never decided here.
 */
@Component
class AttemptFiles {
    enum State { READY, PENDING, FAILED }

    record Proof(String requestHash, String providerRequestId, String amount, String proof, String proofSha256) {}

    private final MediaCostMapper media;
    private final EffectAttemptMapper attempts;
    private final ProductionCostMapper costs;
    private final LockRetryingTransactions transactions;
    private final JsonMapper json;
    private final String root;

    AttemptFiles(MediaCostMapper media, EffectAttemptMapper attempts, ProductionCostMapper costs,
            LockRetryingTransactions transactions, JsonMapper json,
            @Value("${ai-studio.production.media.storage-root:}") String root) {
        this.media = media;
        this.attempts = attempts;
        this.costs = costs;
        this.transactions = transactions;
        this.json = json;
        this.root = root;
    }

    Long item(long operationId) {
        return media.byOperation(operationId);
    }

    /** One frozen item per attempt; its input names the attempt it belongs to. */
    void bind(StepOwner owner, long itemId, Attempt attempt) {
        var item = media.lock(owner.requestId(), owner.stepId(), itemId);
        var input = item == null || !PlanningJson.matches(item.inputJson(), item.inputSha256()) ? null
                : json.readTree(item.inputJson());
        if (input == null || !attempt.inputSha256().equals(input.path("inputSha256").asString(""))
                || !item.targetKey().equals(attempt.logicalTarget() + "@" + attempt.inputGeneration() + "." + attempt.retryNo())
                || media.bind(itemId, attempt.id(), owner.leaseEpoch()) != 1) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The media item does not belong to the attempt.");
        }
    }

    boolean proved(long operationId) {
        var item = find(operationId);
        return item != null && item.executionProofSha256() != null;
    }

    /** Committed before any file is read, inside the caller's transaction. */
    void prove(Attempt attempt, Operation operation, Observation.Produced produced) {
        var item = require(attempt);
        var proof = new Proof(operation.requestHash(), produced.providerRequestId(),
                (produced.amount() == null ? operation.estimateOriginal() : produced.amount()).toPlainString(),
                produced.proof(), produced.proofSha256());
        if (produced.proof() == null || produced.proof().isBlank() || produced.proof().length() > 2000
                || new java.math.BigDecimal(proof.amount()).signum() < 0) {
            throw ApiException.validation("proof", "complete bounded provider evidence is required");
        }
        var encoded = PlanningJson.encode(proof);
        if (item.executionProofSha256() != null) {
            if (!item.executionProofSha256().equals(encoded.hash())) {
                costs.blockSpending(attempt.requestId()); // two different proofs of one execution
                attempts.holdCostEvidence(attempt.requestId());
            }
            return;
        }
        if (media.prove(item.id(), encoded.json(), encoded.hash()) != 1) {
            throw new ApiException(ErrorCode.RESOURCE_CONFLICT, "Media execution proof cannot be recorded.");
        }
    }

    String storedProofSha256(Attempt attempt) {
        return require(attempt).executionProofSha256();
    }

    Proof proof(Attempt attempt) {
        var item = require(attempt);
        if (!PlanningJson.matches(item.executionProofJson(), item.executionProofSha256())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "Media proof integrity check failed.");
        }
        return json.readValue(item.executionProofJson(), Proof.class);
    }

    /** Stages delivered files, publishes everything staged and reports whether the bundle can be adopted. */
    State adopt(StepOwner owner, long operationId, List<Payload> payloads) {
        var item = find(operationId);
        if (item == null || item.executionProofSha256() == null) {
            return State.PENDING;
        }
        var request = transactions.execute(() -> costs.lockRequest(owner.requestId()));
        if (request.cancelled()) {
            return State.FAILED;
        }
        try {
            var store = store();
            return store.tryWithStagingLock(attempt(item), () -> adoptLocked(owner, item, payloads, store))
                    .orElse(State.PENDING);
        } catch (IOException | UncheckedIOException e) {
            return media.read(item.id()).expired() ? State.FAILED : State.PENDING;
        } catch (IllegalArgumentException unusable) {
            return State.FAILED;
        }
    }

    private State adoptLocked(StepOwner owner, MediaCostMapper.Item item, List<Payload> payloads,
            WorkspaceMediaStore store) throws IOException {
        var assets = media.assets(item.id());
        if (assets.isEmpty() && payloads != null) {
            stage(owner, item, payloads, store);
            assets = media.assets(item.id());
        }
        if (!roles(item).equals(assets.stream().map(MediaCostMapper.Asset::role).collect(Collectors.toSet()))) {
            return media.read(item.id()).expired() ? State.FAILED : State.PENDING;
        }
        for (var asset : assets) {
            if (!attempt(item).relativePath(asset.role()).equals(asset.relativePath())) {
                return State.FAILED;
            }
            store.commit(attempt(item), asset.role(), identity(asset));
        }
        return State.READY;
    }

    /** @return the bundle hash when adopted, null when the set changed or the attempt failed */
    String close(StepOwner owner, Attempt attempt, boolean failed) {
        var item = require(attempt);
        if (failed) {
            media.abandon(item.id());
            media.transition(item.id(), "FAILED", owner.leaseEpoch());
            return null;
        }
        var assets = media.assets(item.id());
        if (!roles(item).equals(assets.stream().map(MediaCostMapper.Asset::role).collect(Collectors.toSet()))
                || media.finalizeAssets(item.id()) != assets.size()
                || media.transition(item.id(), "FINALIZED", owner.leaseEpoch()) != 1) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        return PlanningJson.encode(assets).hash();
    }

    /**
     * Re-reads the published files before their receipt is applied. Lost for good (FAILED): the content is another one, or
     * the attempt's directory is there without the file. Anything else may pass (PENDING) until the deadline fixed with
     * the proof.
     */
    State stored(long operationId) {
        var item = find(operationId);
        if (item == null || !"FINALIZED".equals(item.state())) {
            return State.READY;
        }
        try {
            var store = store();
            for (var asset : media.assets(item.id())) {
                try (var input = store.openVerified(attempt(item), asset.role(), identity(asset))) {
                    // opening verifies length and hash
                }
            }
            return State.READY;
        } catch (NoSuchFileException | WorkspaceMediaStore.DamagedMediaException lost) {
            return State.FAILED;
        } catch (IOException e) {
            return item.expired() ? State.FAILED : State.PENDING;
        }
    }

    /** With an adopted receipt: its files were lost before the result could be used. */
    boolean failed(long operationId) {
        var item = find(operationId);
        return item != null && "FAILED".equals(item.state());
    }

    /** @param lost the adopted files are lost for good; the receipt stands and the item fails */
    void applied(StepOwner owner, Attempt attempt, boolean cancelled, boolean lost) {
        Long id = media.byOperation(attempt.id());
        if (id == null) {
            return;
        }
        var item = require(attempt);
        boolean adopted = Outcome.RESULT_ADOPTED.name().equals(attempt.receiptOutcome());
        if (adopted && !cancelled && !lost) {
            if (!"FINALIZED".equals(item.state()) || media.transition(id, "APPLIED", owner.leaseEpoch()) != 1) {
                throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
            }
        } else {
            media.transition(id, cancelled ? "CANCELLED" : "FAILED", owner.leaseEpoch());
        }
    }

    private boolean canStage(StepOwner owner, MediaCostMapper.Item item) {
        var request = costs.lockRequest(owner.requestId());
        if (!costs.owns(owner.requestId(), owner.leaseOwner(), owner.leaseEpoch())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The step lease is not current.");
        }
        var current = media.lock(owner.requestId(), owner.stepId(), item.id());
        return current != null && "PROVEN".equals(current.state()) && Objects.equals(current.operationId(), item.operationId())
                && attempt(current).equals(attempt(item)) && !current.expired() && !request.cancelled()
                && !media.registered(item.id(), item.attemptNo());
    }

    private void stage(StepOwner owner, MediaCostMapper.Item item, List<Payload> payloads, WorkspaceMediaStore store)
            throws IOException {
        var attempt = attempt(item);
        boolean writable = transactions.execute(() -> {
            if (!canStage(owner, item)) {
                return false;
            }
            if (payloads.size() != roles(item).size()
                    || !roles(item).equals(payloads.stream().map(Payload::role).collect(Collectors.toSet()))) {
                throw new IllegalArgumentException("Incomplete media bundle");
            }
            for (Payload payload : payloads) {
                MediaMetadata.require(payload, json);
            }
            try {
                for (Payload payload : payloads) {
                    store.discardUnregisteredPartial(attempt, payload.role());
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return true;
        });
        if (!writable) {
            return;
        }
        List<MediaStore.FileIdentity> identities = new ArrayList<>();
        for (Payload payload : payloads) {
            try (var stream = payload.content().open()) {
                identities.add(store.stage(attempt, payload.role(), stream, payload.byteLimit()));
            }
        }
        transactions.run(() -> {
            if (!canStage(owner, item)) {
                return; // The download ended after cancellation or the fixed deadline.
            }
            for (int i = 0; i < payloads.size(); i++) {
                Payload payload = payloads.get(i);
                media.stage(item.id(), payload.role(), owner.leaseEpoch(), attempt.relativePath(payload.role()),
                        payload.mimeType(), identities.get(i).bytes(), identities.get(i).sha256(), payload.lineageJson(),
                        payload.rightsJson());
            }
        });
    }

    private MediaCostMapper.Item find(long operationId) {
        Long id = media.byOperation(operationId);
        return id == null ? null : media.read(id);
    }

    private MediaCostMapper.Item require(Attempt attempt) {
        Long id = media.byOperation(attempt.id());
        var item = id == null ? null : media.lock(attempt.requestId(), attempt.stepId(), id);
        if (item == null || item.contentId() == null || item.runId() == null
                || !Objects.equals(item.operationId(), attempt.id())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION, "The attempt has no media item.");
        }
        return item;
    }

    private WorkspaceMediaStore store() throws IOException {
        if (root.isBlank()) {
            throw new IOException("Media storage is not configured");
        }
        return new WorkspaceMediaStore(Path.of(root));
    }

    private static MediaStore.Attempt attempt(MediaCostMapper.Item item) {
        return new MediaStore.Attempt(item.channelId(), item.contentId(), item.runId(), item.id(), item.attemptNo());
    }

    private static MediaStore.FileIdentity identity(MediaCostMapper.Asset asset) {
        return new MediaStore.FileIdentity(asset.byteLength(), asset.sha256());
    }

    private static java.util.Set<MediaStore.Role> roles(MediaCostMapper.Item item) {
        if (item.kind() == ProductionStage.TTS) {
            return java.util.Set.of(MediaStore.Role.SOURCE_AUDIO, MediaStore.Role.PCM_AUDIO, MediaStore.Role.ALIGNMENT);
        }
        return item.targetKey().startsWith("video:")
                ? java.util.Set.of(MediaStore.Role.SOURCE_VIDEO, MediaStore.Role.NORMALIZED_VIDEO)
                : java.util.Set.of(MediaStore.Role.SOURCE_IMAGE, MediaStore.Role.NORMALIZED_IMAGE);
    }
}
