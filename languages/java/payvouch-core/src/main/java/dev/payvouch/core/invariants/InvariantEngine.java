package dev.payvouch.core.invariants;

import dev.payvouch.core.storage.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Rule registry. Synchronous rules run before commit; scheduled rules run continuously. */
public final class InvariantEngine {
    private final List<InvariantRule> rules = new ArrayList<>();

    public void register(InvariantRule rule) {
        rules.add(rule);
    }

    public List<InvariantRule> rules() {
        return List.copyOf(rules);
    }

    public CompletableFuture<List<InvariantViolation>> checkAll(TenantContext tenant) {
        List<CompletableFuture<List<InvariantViolation>>> futures = rules.stream()
                .map(r -> r.check(tenant)).toList();
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0]))
                .thenApply(v -> {
                    List<InvariantViolation> violations = new ArrayList<>();
                    for (CompletableFuture<List<InvariantViolation>> f : futures)
                        violations.addAll(f.join());
                    return violations;
                });
    }
}
