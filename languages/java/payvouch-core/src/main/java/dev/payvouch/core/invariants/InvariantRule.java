package dev.payvouch.core.invariants;

import dev.payvouch.core.storage.TenantContext;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** A financial invariant rule. Returns violations; empty means the rule holds. */
public interface InvariantRule {
    String name();
    String severity();
    CompletableFuture<List<InvariantViolation>> check(TenantContext tenant);
}
