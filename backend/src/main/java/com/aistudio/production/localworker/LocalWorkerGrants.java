package com.aistudio.production.localworker;

/**
 * The production start is the approval of the request's automatic progress (V2-05C design 3-3): a FAKE grant is
 * created in the transaction that creates a FAKE-supplier v2-media-3 request. Nothing else creates grants.
 */
public class LocalWorkerGrants {
    private final LocalWorkerMapper mapper;
    private final int failureLimit;
    private final String mode;
    private final RealWorkerApprovals approvals;

    LocalWorkerGrants(LocalWorkerMapper mapper, int failureLimit, String mode, RealWorkerApprovals approvals) {
        if (failureLimit < 0 || failureLimit > 3) {
            throw new IllegalArgumentException("The local Worker failure limit must be 0 to 3");
        }
        this.mapper = mapper;
        this.failureLimit = failureLimit;
        this.mode = mode;
        this.approvals = approvals;
    }

    /**
     * Called inside the request creation transaction. The logical tasks and their failure limit are frozen now
     * (design 4-4), so nothing has to be written between opening a lease and issuing its exchange.
     */
    public void grantFake(long requestId, long actorId) {
        if (mapper.grant(requestId, actorId) != 1) {
            throw new IllegalStateException("Cannot record the automation grant");
        }
        for (var stage : LocalWorkerHub.FILE_STAGES) {
            mapper.addTask(requestId, stage.name(), failureLimit);
        }
        mapper.addTask(requestId, "EDIT", failureLimit);
    }

    public void grantAtStart(long requestId, long actorId, boolean fakeSuppliers) {
        if (fakeSuppliers && "FAKE".equals(mode)) {
            grantFake(requestId, actorId);
        } else if (!fakeSuppliers && "REAL".equals(mode)) {
            approvals.grantUserStart(requestId, actorId);
        }
    }

    /** null without a grant: the request is carried only by the user-run Worker. */
    public String state(long requestId) {
        var grant = mapper.read(requestId);
        return grant == null ? null : grant.reason() == null ? grant.state() : grant.state() + ":" + grant.reason();
    }
}
