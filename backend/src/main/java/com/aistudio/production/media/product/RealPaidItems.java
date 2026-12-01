package com.aistudio.production.media.product;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aistudio.production.contract.MediaEffectPort;
import com.aistudio.production.contract.MediaStageWork.Context;
import com.aistudio.production.contract.MediaStageWork.Item;
import com.aistudio.production.contract.MediaStageWork.Outcome;
import com.aistudio.production.contract.MediaStageWork.Result;
import com.aistudio.production.contract.ProductionCostPort;
import com.aistudio.production.contract.ProductionCostPort.StepOwner;
import com.aistudio.production.contract.ProductionMediaSupplier;
import com.aistudio.production.contract.RealMediaEffectPort;
import com.aistudio.production.media.provider.FalQueueSupplier;
import com.aistudio.production.media.provider.MediaSuppliers;
import com.aistudio.production.media.provider.ProviderBlocked;

import tools.jackson.databind.json.JsonMapper;

/**
 * Runs the paid items of a real-media stage strictly in item order through the shared {@link RealMediaEffectPort}.
 * Before any reservation the approved SKU, price window, evidence flags, rights and credentials are checked by
 * quoting the frozen input, so a blocked supplier never reserves or sends. An item that already holds an operation is
 * only recovered (poll/retrieve or receipt replay), never submitted again.
 */
final class RealPaidItems {
    private static final Logger log = LoggerFactory.getLogger(RealPaidItems.class);

    /** Shaping context of one item: narration parts, expected clip length and scratch tools. */
    record Shaping(List<Map.Entry<String, String>> parts, int expectedVideoMs, Supplier<MediaTools> tools) {}

    private final RealMediaEffectPort real;
    private final MediaEffectPort effects;
    private final MediaSuppliers suppliers;
    private final JsonMapper json;

    RealPaidItems(RealMediaEffectPort real, MediaEffectPort effects, MediaSuppliers suppliers, JsonMapper json) {
        this.real = real;
        this.effects = effects;
        this.suppliers = suppliers;
        this.json = json;
    }

    Result recoverCosts(Context context) {
        for (Item frozen : context.items()) {
            if ("APPLIED".equals(frozen.state()) || frozen.operationId() == null) {
                continue;
            }
            var item = new MediaEffectPort.Item(context.owner(), frozen.id());
            var result = effects.recover(item);
            if (result.disposition() == ProductionCostPort.Disposition.RECOVERY_REQUIRED) {
                try {
                    // A cancelled request only needs charge evidence. No input frame or scratch is required.
                    result = real.recoverReal(item, suppliers.bind(frozen.inputJson(), null));
                } catch (ProviderBlocked blocked) {
                    return new Result(Outcome.RECOVERY_REQUIRED, blocked.code());
                }
            }
            if (result.disposition() != ProductionCostPort.Disposition.RECEIPT) {
                return new Result(Outcome.RECOVERY_REQUIRED, result.disposition() == ProductionCostPort.Disposition.WAITING
                        ? "MEDIA_SUPPLIER_QUEUED" : "MEDIA_EFFECT_PENDING");
            }
            effects.apply(item, result.receipt().operationId());
        }
        return new Result(Outcome.BLOCKED, "MEDIA_CANCELLED");
    }

    /**
     * @param beforeNewDispatch asked once, right before the first item without an operation (the only kind that can
     *        reserve and reach a supplier) is quoted; a non-null code stops the run there with nothing reserved or
     *        sent. Items already holding an operation before it are still recovered and settled as usual.
     */
    Result run(StepOwner owner, List<Item> items, FalQueueSupplier.StartFrames frames,
            Function<Item, Shaping> shaping, java.util.function.BooleanSupplier cancelled,
            Supplier<String> beforeNewDispatch) {
        boolean dispatchChecked = false;
        for (Item item : items) {
            if ("APPLIED".equals(item.state())) {
                continue;
            }
            if (cancelled.getAsBoolean() && item.operationId() == null) {
                return new Result(Outcome.RETRY, "MEDIA_CANCELLED");
            }
            if (item.operationId() == null && !dispatchChecked) {
                dispatchChecked = true;
                String blocked = beforeNewDispatch.get();
                if (blocked != null) {
                    log.warn("Real media item {} not dispatched: {}", item.id(), blocked);
                    // Frozen but never reserved or sent: wait for the recovery recheck without a new attempt.
                    return new Result(Outcome.RECOVERY_REQUIRED, blocked);
                }
            }
            var key = new MediaEffectPort.Item(owner, item.id());
            AtomicReference<String> failure = new AtomicReference<>();
            ProductionCostPort.EffectResult result;
            try {
                var shape = shaping.apply(item);
                ProductionMediaSupplier supplier = new RealBundles(suppliers.bind(item.inputJson(), frames),
                        shape.parts(), shape.expectedVideoMs(), shape.tools(), json, failure::set);
                if (item.operationId() != null) {
                    result = real.recoverReal(key, supplier);
                } else {
                    var quote = suppliers.quote(item.inputJson(), frames);
                    result = real.executeReal(key, quote, supplier);
                }
            } catch (ProviderBlocked blocked) {
                log.warn("Real media item {} not dispatched: {}", item.id(), blocked.code());
                return new Result(item.operationId() == null ? Outcome.BLOCKED : Outcome.RECOVERY_REQUIRED,
                        blocked.code());
            }
            switch (result.disposition()) {
                case RECEIPT -> {
                    effects.apply(key, result.receipt().operationId());
                    if (result.receipt().outcome() != ProductionCostPort.Outcome.RESULT_ADOPTED) {
                        return new Result(Outcome.BLOCKED, failure.get() != null ? failure.get() : "MEDIA_SUPPLIER_FAILED");
                    }
                }
                case REJECTED -> {
                    return new Result(item.operationId() == null ? Outcome.BLOCKED : Outcome.RECOVERY_REQUIRED,
                            "MEDIA_EFFECT_REJECTED");
                }
                case WAITING -> {
                    // Accepted supplier job: park until its next poll. Only recovery touches the item again.
                    return new Result(Outcome.RECOVERY_REQUIRED, "MEDIA_SUPPLIER_QUEUED");
                }
                default -> {
                    // Unknown outcome: park for the full recovery recheck; never resend.
                    return new Result(Outcome.RECOVERY_REQUIRED, "MEDIA_EFFECT_PENDING");
                }
            }
        }
        return new Result(Outcome.APPLIED, null);
    }
}
