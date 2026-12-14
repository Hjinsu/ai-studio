package com.aistudio.production.execution;

import java.util.Objects;
import java.util.function.Consumer;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.contract.WorkerExchange;
import com.aistudio.production.contract.WorkerExchange.Identity;
import com.aistudio.production.contract.WorkerExchange.Request;
import com.aistudio.content.command.CanonicalJson;

/** Owns the durable envelope. The stage caller supplies its existing result validator and DB adopter. */
@Service
public class ManualWorkerExchange {
    private final ExecutionMapper requests;
    private final WorkerExchangeMapper exchanges;

    ManualWorkerExchange(ExecutionMapper requests, WorkerExchangeMapper exchanges) {
        this.requests = requests;
        this.exchanges = exchanges;
    }

    @Transactional
    public Request issue(StepOwner owner, ProductionStage stage, String canonicalInput) {
        lockCurrent(owner);
        var job = exchanges.latest(owner);
        if (job == null) {
            if (exchanges.issue(owner, canonicalInput, CanonicalJson.sha256Hex(canonicalInput)) != 1) {
                throw new IllegalStateException("Worker request could not be issued");
            }
            job = exchanges.latest(owner);
        }
        return new Request(identity(owner, stage, job), job.inputJson());
    }

    /**
     * The adopter must validate and apply the stage result using only the current transaction.
     * File IO and CLI execution belong outside this transaction.
     */
    @Transactional
    public boolean adopt(StepOwner owner, ProductionStage stage, WorkerExchange.Draft draft,
            WorkerExchange.Review review, Consumer<String> adopter) {
        lockCurrent(owner);
        var job = exchanges.latest(owner);
        Identity expected = identity(owner, stage, job);
        WorkerExchange.verifyLineage(expected, draft, review);
        if (job.issuedEpoch() != owner.leaseEpoch()) {
            throw new IllegalStateException("Worker result belongs to an earlier lease");
        }
        if (job.applied()) {
            if (!Objects.equals(job.draftSha256(), draft.payloadSha256())
                    || !Objects.equals(job.resultSha256(), review.payloadSha256())) {
                throw new IllegalArgumentException("Conflicting worker replay");
            }
            return false;
        }

        if (exchanges.apply(owner, job.id(), draft.payloadSha256(), review.payloadSha256()) != 1) {
            throw new IllegalStateException("Worker adoption lost current ownership");
        }
        adopter.accept(review.payload());
        return true;
    }

    void verifyCurrentScenes(StepOwner owner, Identity identity) {
        lockCurrent(owner);
        var job = exchanges.latest(owner);
        if (!identity(owner, ProductionStage.SCENES, job).equals(identity)
                || identity.epoch() != owner.leaseEpoch() || job.applied()) {
            throw new IllegalStateException("Scenes decision requires the current exchange");
        }
    }

    void selectScenes(StepOwner owner, Identity current, long selectedJob, String draftHash, String resultHash) {
        if (exchanges.selectScenes(owner, current.jobId(), selectedJob, draftHash, resultHash) != 1) {
            throw new IllegalStateException("Scenes candidate no longer matches the current exchange");
        }
    }

    /** Identities of this step that were issued before the current lease and never answered in time. */
    @Transactional
    public java.util.List<Identity> earlier(StepOwner owner, ProductionStage stage) {
        lockCurrent(owner);
        return exchanges.earlier(owner).stream().map(job -> identity(owner, stage, job)).toList();
    }

    /** Keeps the hashes of a result that arrived after its lease; the recorder may only store evidence. */
    @Transactional
    public boolean recordLate(StepOwner owner, WorkerExchange.Draft draft, WorkerExchange.Review review,
            Consumer<String> recorder) {
        lockCurrent(owner);
        WorkerExchange.verifyLineage(review.identity(), draft, review);
        var identity = review.identity();
        if (identity.requestId() != owner.requestId() || identity.stepId() != owner.stepId()
                || identity.epoch() >= owner.leaseEpoch()
                || exchanges.earlier(owner).stream().noneMatch(job -> identity(owner, identity.stage(), job).equals(identity))
                || exchanges.recordLate(owner, identity.jobId(), draft.payloadSha256(), review.payloadSha256()) != 1) {
            return false;
        }
        recorder.accept(review.payload());
        return true;
    }

    private void lockCurrent(StepOwner owner) {
        var request = requests.lock(owner.requestId());
        if (request == null || !RealMediaProfile.workerPipeline(request.pipelineVersion())
                || !request.leaseValid() || request.cancelRequested()
                || request.leaseEpoch() != owner.leaseEpoch()
                || !Objects.equals(request.leaseOwner(), owner.leaseOwner())) {
            throw new IllegalStateException("Worker operation requires the current request lease");
        }
    }

    private static Identity identity(StepOwner owner, ProductionStage stage, WorkerExchangeMapper.Exchange job) {
        if (job == null || job.stage() != stage) {
            throw new IllegalArgumentException("Worker job does not belong to this stage");
        }
        return new Identity(1, job.id(), owner.requestId(), owner.stepId(), stage, job.attemptNo(),
                job.issuedEpoch(), job.inputSha256(), job.selectionSha256());
    }
}
