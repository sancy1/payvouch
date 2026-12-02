package dev.payvouch.storage.postgres;

import dev.payvouch.core.audit.ShadowAuditor;
import dev.payvouch.core.pipeline.ChargePipeline;

/**
 * Optional facade configuration: pre-dispatch pipeline, shadow auditor and
 * evidence-receipt secret. Immutable — the facade exposes no state setters.
 */
public record FacadeConfig(
        ChargePipeline pipeline,
        ShadowAuditor auditor,
        String evidenceReceiptSecret) {

    public static FacadeConfig empty() {
        return new FacadeConfig(null, null, null);
    }
}
