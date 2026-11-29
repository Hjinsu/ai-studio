package com.aistudio.production.worker;

import java.io.IOException;
import java.util.Optional;

import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.WorkerExchange.Identity;

/**
 * Narrow common ports the user-run Worker flow needs from the execution layer (owned by the common contract).
 * Until an implementation is wired, the Worker commands refuse with a stable code and change nothing.
 */
public final class WorkerPorts {
    private WorkerPorts() {}

    /** A held request lease whose current user-run step (DISCOVER, SELECT, RESEARCH, SCRIPT or SCENES) is started. */
    public record Session(StepOwner owner, ProductionStage stage, long channelId, String limitKrw) {}

    public interface Sessions {
        /**
         * Takes the request lease under the shared claim rules (budget control, lease ceiling, epoch bump) for a
         * {@code v2-media-2} request and starts or resumes its first unfinished user-run step.
         */
        Optional<Session> open(long requestId, String holder);

        /** Releases the lease without changing the step. */
        void close(Session session);
    }

    public enum Kind { REQUEST, DRAFT, RESULT }

    /** Atomic no-replace publication and bounded reads in the server-controlled exchange directory. */
    public interface Files {
        void publish(Kind kind, Identity identity, String json) throws IOException;

        String read(Kind kind, Identity identity) throws IOException;
    }
}
