package com.aistudio.production.cost;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.aistudio.audit.AuditService;
import com.aistudio.budget.BudgetControlService;
import com.aistudio.shared.api.ApiException;
import com.aistudio.shared.api.ErrorCode;
import com.aistudio.shared.db.BudgetControlLock;
import com.aistudio.shared.db.LockRetryingTransactions;

/**
 * Rollback of {@code v2-media-3} (V2-05B §25-5 steps 4, 6-8 and the later release). Stopping intake, every new-version
 * process and checking the hosts stay with the operator; this only refuses to go on while the database still shows
 * spending, a lease or a newer request.
 */
@Service
public class ProductionRollback {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    /** @param unproved sent without evidence; @param unknown isolated; @param leases still valid */
    public record State(boolean spendingEnabled, long maxRequestId, int requests, int reserved, int unproved, int unknown,
            int leases, int exchanges, int unblocked, int activeRollbackHolds, List<String> deadlines) {}

    public record Blocked(int requests, int isolated) {}

    public record Released(int holds, int unblocked) {}

    private final RollbackMapper mapper;
    private final ProductionCostMapper costs;
    private final BudgetControlService budget;
    private final BudgetControlLock control;
    private final AuditService audit;
    private final LockRetryingTransactions transactions;

    ProductionRollback(RollbackMapper mapper, ProductionCostMapper costs, BudgetControlService budget,
            BudgetControlLock control, AuditService audit, LockRetryingTransactions transactions) {
        this.mapper = mapper;
        this.costs = costs;
        this.budget = budget;
        this.control = control;
        this.audit = audit;
        this.transactions = transactions;
    }

    public State state() {
        return transactions.execute(() -> new State(budget.get().spendingEnabled(), mapper.maxId(), mapper.requests(),
                mapper.operations("RESERVED"), mapper.unproved().size(), mapper.operations("UNKNOWN"), mapper.leases(),
                mapper.exchanges(), mapper.unblocked(), mapper.activeHolds(), mapper.deadlines()));
    }

    /** All or nothing: isolate unproved sends, block every request with its cause, and check nothing was missed. */
    public Blocked block(String rollbackId, long maxRequestId) {
        requireId(rollbackId);
        return transactions.execute(() -> {
            prepare();
            if (mapper.otherActive(rollbackId) > 0 || mapper.used(rollbackId) > 0) {
                throw conflict("The rollback id was already released or another rollback is active.");
            }
            List<Long> ids = mapper.lockAll();
            if (mapper.leases() > 0) {
                throw conflict("A v2-media-3 request still has a valid lease.");
            }
            if (ids.stream().anyMatch(id -> id > maxRequestId)) {
                throw conflict("A request was created after intake was stopped.");
            }
            List<Long> unproved = mapper.unproved();
            unproved.forEach(costs::unknown);
            ids.forEach(id -> mapper.hold(id, rollbackId));
            ids.forEach(costs::blockSpending);
            if (!mapper.unproved().isEmpty() || mapper.unblocked() > 0 || mapper.held(rollbackId) != ids.size()) {
                throw new IllegalStateException("Rollback block is incomplete");
            }
            audit.record(AuditService.Actor.cli(), "PRODUCTION_ROLLBACK_BLOCK", "PRODUCTION_ROLLBACK", rollbackId,
                    Map.of("requests", ids.size(), "isolated", unproved.size(), "maxRequestId", maxRequestId));
            return new Blocked(ids.size(), unproved.size());
        });
    }

    /** Lifts only this rollback's cause; a request stays blocked when it was before, or while any other cause is active. */
    public Released release(String rollbackId) {
        requireId(rollbackId);
        return transactions.execute(() -> {
            prepare();
            mapper.lockAll();
            if (mapper.held(rollbackId) == 0) {
                throw conflict("No active hold has this rollback id.");
            }
            int holds = mapper.release(rollbackId);
            int unblocked = mapper.unblock(rollbackId);
            audit.record(AuditService.Actor.cli(), "PRODUCTION_ROLLBACK_RELEASE", "PRODUCTION_ROLLBACK", rollbackId,
                    Map.of("holds", holds, "unblocked", unblocked));
            return new Released(holds, unblocked);
        });
    }

    private void prepare() {
        control.exclusive();
        if (budget.get().spendingEnabled()) {
            throw conflict("Global spending must be disabled first.");
        }
    }

    private static void requireId(String rollbackId) {
        if (rollbackId == null || !ID.matcher(rollbackId).matches()) {
            throw ApiException.validation("rollbackId", "1 to 64 letters, digits, dot, dash or underscore");
        }
    }

    private static ApiException conflict(String message) {
        return new ApiException(ErrorCode.INVALID_STATE_TRANSITION, message);
    }
}
