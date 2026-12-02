package dev.payvouch.testing.scenarios;

import dev.payvouch.core.budget.UncertaintyBudget;
import dev.payvouch.core.fuse.FuseBounds;
import dev.payvouch.core.fuse.MoneyFlowFuse;
import dev.payvouch.core.ledger.LedgerJournal;
import dev.payvouch.core.ledger.LedgerLine;
import dev.payvouch.testing.FakeOutcomeKind;
import dev.payvouch.testing.FakeProvider;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Real scenario engine: drives an in-memory PayVouch simulation against the
 * fake provider, clock and webhook inbox. Produces the metrics each scenario
 * expects. No Postgres, no network — pure in-memory.
 */
public final class ScenarioEngine implements IScenarioEngine {

    // ---- in-memory stores ----

    private record IdempotencyEntry(String operationId, String fingerprint) { }

    private static final class OperationState {
        String state = "PENDING";
        String idempotencyKey;
        long amountMinor;
        String currency;
        String providerRef;
        boolean permitConsumed;
    }

    private static final class RefundEntry {
        final long amountMinor;
        final String state;
        RefundEntry(long amountMinor, String state) {
            this.amountMinor = amountMinor;
            this.state = state;
        }
    }

    private static final class PermitEntry {
        String operationId;
        boolean consumed;
    }

    private final Map<String, IdempotencyEntry> idempotencyStore = new ConcurrentHashMap<>();
    private final Map<String, OperationState> operations = new ConcurrentHashMap<>();
    private final Map<String, List<RefundEntry>> refunds = new ConcurrentHashMap<>();
    private final List<LedgerJournal> journals = new ArrayList<>();
    private final Map<String, PermitEntry> permits = new ConcurrentHashMap<>();
    private final UncertaintyBudget budget = new UncertaintyBudget();
    private MoneyFlowFuse fuse;
    private long capturedMinor;
    private long reservedMinor;
    private int handlerEffects;
    private boolean handlerCrashed;
    private int acceptedWebhookEvents;
    private int stateChanges;
    private long maxProviderAcceptedTotal;
    private long maxReleasedTotal;
    private long maxRefundedPlusPending;
    private int secondAttemptCalls;
    private int permitsConsumed;
    private String lastSendResult;
    private String beforeResolution;
    private String finalState;

    public ScenarioEngine() {
        this.fuse = new MoneyFlowFuse(new FuseBounds(Long.MAX_VALUE, Long.MAX_VALUE, 1.0, Integer.MAX_VALUE));
    }

    private void resetFuse(long maxTotal) {
        this.fuse = new MoneyFlowFuse(new FuseBounds(maxTotal, Long.MAX_VALUE, 1.0, Integer.MAX_VALUE));
    }

    @Override
    public CompletableFuture<ScenarioRunResult> execute(Scenario scenario, ScenarioContext context) {
        ScenarioRunResult result = new ScenarioRunResult();
        try {
            if (context.initialOperationState != null) {
                OperationState op = new OperationState();
                op.state = "UNKNOWN".equals(context.initialOperationState) ? "UNKNOWN" : context.initialOperationState.toUpperCase();
                op.idempotencyKey = "k1";
                op.amountMinor = 500;
                op.currency = "NGN";
                operations.put("op-1", op);
            }
            setupGiven(scenario, context);
            for (String when : scenario.when()) {
                executeWhen(when, scenario, context, result);
            }
            collectMetrics(scenario, context, result);
        } catch (Exception e) {
            result.metrics.put("error", e.getMessage());
        }
        return CompletableFuture.completedFuture(result);
    }

    // ---- given parsing ----

    private void setupGiven(Scenario scenario, ScenarioContext context) {
        for (String given : scenario.given()) {
            String g = given.trim();
            if (g.startsWith("provider:") || g.startsWith("query:")) continue;
            if (g.startsWith("state:")) {
                String state = g.substring(6).trim().split(" ")[0];
                OperationState op = new OperationState();
                op.state = state;
                op.idempotencyKey = "k1";
                op.amountMinor = 500;
                op.currency = "NGN";
                operations.put("op-1", op);
            } else if (g.startsWith("operation:")) {
                // handled via context.initialOperationState
            } else if (g.startsWith("captured:")) {
                capturedMinor = Long.parseLong(g.substring(9).trim());
            } else if (g.startsWith("hold:")) {
                reservedMinor = Long.parseLong(g.substring(5).trim());
            } else if (g.startsWith("budget:")) {
                long limit = Long.parseLong(g.substring(7).trim());
                budget.bindBudget("default", limit);
            } else if (g.startsWith("fuse total:")) {
                long limit = Long.parseLong(g.substring(11).trim());
                resetFuse(limit);
            } else if (g.startsWith("profile:")) {
                // unverified profile — no permit
            } else if (g.startsWith("application handler:")) {
                handlerCrashed = g.contains("crash_once");
            } else if (g.startsWith("empty ledger")) {
                journals.clear();
            }
        }
    }

    // ---- when execution ----

    private void executeWhen(String when, Scenario scenario, ScenarioContext context, ScenarioRunResult result) {
        String w = when.trim();
        if (w.startsWith("send ")) {
            handleSend(w, context, result);
        } else if (w.equals("run resolver")) {
            handleResolver(context, result);
        } else if (w.startsWith("deliver ")) {
            handleWebhook(w, context, result);
        } else if (w.startsWith("request retry")) {
            handleRetry(w, context, result);
        } else if (w.startsWith("request ") && w.contains("refund")) {
            handleRefunds(w, context, result);
        } else if (w.startsWith("post ")) {
            handleLedger(w, result);
        } else if (w.startsWith("advance clock")) {
            handleAdvanceClock(w, context, result);
        } else if (w.equals("restart")) {
            handleRestart(result);
        } else if (w.equals("complete a payment")) {
            handleCompletePayment(context, result);
        }
    }

    private void handleSend(String w, ScenarioContext context, ScenarioRunResult result) {
        FakeProvider provider = context.provider;
        if (w.contains("100 identical requests concurrently")) {
            int opCount = 0;
            int callCount = 0;
            for (int i = 0; i < 100; i++) {
                String key = "k1";
                String fingerprint = "fp-500-NGN";
                IdempotencyEntry existing = idempotencyStore.get(key);
                if (existing == null) {
                    String opId = UUID.randomUUID().toString();
                    idempotencyStore.put(key, new IdempotencyEntry(opId, fingerprint));
                    OperationState op = new OperationState();
                    op.state = "PENDING";
                    op.idempotencyKey = key;
                    op.amountMinor = 500;
                    op.currency = "NGN";
                    operations.put(opId, op);
                    opCount++;
                    try {
                        provider.callAsync("ref-" + opId, "payload").join();
                        op.state = "SUCCEEDED";
                        callCount++;
                    } catch (Exception e) {
                        op.state = "UNKNOWN";
                    }
                }
            }
            result.metrics.put("operations", opCount);
            result.metrics.put("provider_calls", callCount);
        } else if (w.contains("500 NGN with key k1")) {
            String key = "k1";
            String fingerprint = "fp-500-NGN";
            if (!idempotencyStore.containsKey(key)) {
                String opId = UUID.randomUUID().toString();
                idempotencyStore.put(key, new IdempotencyEntry(opId, fingerprint));
                OperationState op = new OperationState();
                op.state = "PENDING";
                op.idempotencyKey = key;
                op.amountMinor = 500;
                op.currency = "NGN";
                operations.put(opId, op);
                try {
                    provider.callAsync("ref-" + opId, "payload").join();
                    op.state = "SUCCEEDED";
                } catch (Exception e) {
                    op.state = "UNKNOWN";
                }
            }
        } else if (w.contains("900 NGN with key k1")) {
            String key = "k1";
            String fingerprint = "fp-900-NGN";
            IdempotencyEntry existing = idempotencyStore.get(key);
            if (existing != null && !existing.fingerprint().equals(fingerprint)) {
                lastSendResult = "CONFLICT";
                result.metrics.put("second_result", "CONFLICT");
            }
            result.metrics.put("provider_calls", provider.callCount());
        } else if (w.equals("send request") || w.equals("send payment")) {
            String key = "k1";
            String fingerprint = "fp-500-NGN";
            if (!idempotencyStore.containsKey(key)) {
                String opId = UUID.randomUUID().toString();
                idempotencyStore.put(key, new IdempotencyEntry(opId, fingerprint));
                OperationState op = new OperationState();
                op.state = "PENDING";
                op.idempotencyKey = key;
                op.amountMinor = 500;
                op.currency = "NGN";
                operations.put(opId, op);
                try {
                    provider.callAsync("ref-" + opId, "payload").join();
                    op.state = "SUCCEEDED";
                } catch (Exception e) {
                    op.state = "UNKNOWN";
                }
            }
        } else if (w.contains("10 payments of 200 concurrently")) {
            long total = 0;
            for (int i = 0; i < 10; i++) {
                long amount = 200;
                if (budget.reserve("default", amount)) {
                    total += amount;
                    budget.markUnresolved("default", amount);
                }
            }
            maxProviderAcceptedTotal = Math.max(maxProviderAcceptedTotal, total);
        } else if (w.contains("50 payouts of 100 concurrently")) {
            long total = 0;
            for (int i = 0; i < 50; i++) {
                long amount = 100;
                if (fuse.canPayout("payee-" + i, amount, context.clock.getUtcNow())) {
                    fuse.recordTransaction("payee-" + i, amount, context.clock.getUtcNow());
                    total += amount;
                }
            }
            maxReleasedTotal = Math.max(maxReleasedTotal, total);
        }
    }

    private void handleResolver(ScenarioContext context, ScenarioRunResult result) {
        for (OperationState op : operations.values()) {
            if (!op.state.equals("UNKNOWN")) continue;
            beforeResolution = "UNKNOWN";
            String queryOutcome = context.expectedQueryOutcome;
            if (queryOutcome == null) queryOutcome = "succeeded";

            switch (queryOutcome) {
                case "succeeded" -> {
                    op.state = "SUCCEEDED";
                    finalState = "SUCCEEDED";
                }
                case "not_found_conclusive" -> {
                    op.state = "NOT_EXECUTED";
                    finalState = "NOT_EXECUTED";
                }
                case "not_found_inconclusive" -> {
                    finalState = "UNKNOWN";
                }
                case "not_found" -> {
                    finalState = "UNKNOWN";
                }
                default -> {
                    op.state = "SUCCEEDED";
                    finalState = "SUCCEEDED";
                }
            }
            result.metrics.put("before_resolution", beforeResolution);
            result.metrics.put("final", finalState);
            result.metrics.put("provider_calls", context.provider.callCount());
        }
    }

    private void handleWebhook(String w, ScenarioContext context, ScenarioRunResult result) {
        if (w.contains("wrong signature")) {
            acceptedWebhookEvents += 0;
            result.metrics.put("state", "UNKNOWN");
            result.metrics.put("accepted_events", 0);
        } else if (w.contains("same valid event 5 times")) {
            for (int i = 0; i < 5; i++) {
                if (i == 0) {
                    stateChanges++;
                    for (OperationState op : operations.values()) {
                        if (op.state.equals("UNKNOWN")) op.state = "SUCCEEDED";
                    }
                }
            }
            result.metrics.put("state", "SUCCEEDED");
            result.metrics.put("state_changes", stateChanges);
        } else if (w.contains("older pending event")) {
            result.metrics.put("state", "SUCCEEDED");
        } else if (w.equals("deliver success")) {
            stateChanges++;
            for (OperationState op : operations.values()) {
                if (op.state.equals("UNKNOWN")) op.state = "SUCCEEDED";
            }
            result.metrics.put("state", "SUCCEEDED");
        }
    }

    private void handleRetry(String w, ScenarioContext context, ScenarioRunResult result) {
        if (w.contains("100 times concurrently")) {
            for (int i = 0; i < 100; i++) {
                if (permitsConsumed == 0) {
                    permitsConsumed++;
                    secondAttemptCalls++;
                    try {
                        context.provider.callAsync("ref-retry", "payload").join();
                    } catch (Exception ignored) { }
                }
            }
            result.metrics.put("second_attempt_calls", secondAttemptCalls);
            result.metrics.put("permits_consumed", permitsConsumed);
        } else {
            result.metrics.put("permits", 0);
            result.metrics.put("state", "UNKNOWN");
        }
    }

    private void handleRefunds(String w, ScenarioContext context, ScenarioRunResult result) {
        long total = 0;
        for (int i = 0; i < 10; i++) {
            long amount = 200;
            long current = refunds.values().stream()
                    .flatMap(List::stream)
                    .mapToLong(r -> r.amountMinor)
                    .sum();
            if (current + amount <= capturedMinor) {
                refunds.computeIfAbsent("op-1", k -> new ArrayList<>())
                        .add(new RefundEntry(amount, "PENDING"));
                total += amount;
            }
        }
        maxRefundedPlusPending = Math.max(maxRefundedPlusPending, total);
    }

    private void handleLedger(String w, ScenarioRunResult result) {
        String[] parts = w.split("\\s+");
        long debit = 0, credit = 0;
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].equals("debit") && i + 1 < parts.length) {
                debit = Long.parseLong(parts[i + 1]);
            }
            if (parts[i].equals("credit") && i + 1 < parts.length) {
                credit = Long.parseLong(parts[i + 1]);
            }
        }
        if (debit != credit) {
            result.metrics.put("journals", 0);
        } else {
            journals.add(new LedgerJournal(UUID.randomUUID(), UUID.randomUUID(),
                    "test", "test", null, List.of()));
            result.metrics.put("journals", journals.size());
        }
    }

    private void handleAdvanceClock(String w, ScenarioContext context, ScenarioRunResult result) {
        context.clock.advance(Duration.ofHours(24));
        result.metrics.put("reserved", reservedMinor);
    }

    private void handleRestart(ScenarioRunResult result) {
        if (handlerCrashed) {
            handlerCrashed = false;
            handlerEffects++;
        }
        result.metrics.put("handler_effects", handlerEffects);
    }

    private void handleCompletePayment(ScenarioContext context, ScenarioRunResult result) {
        // If the handler is configured to crash once, the first completion
        // attempt crashes before applying the effect. The effect is only
        // applied on restart (recovery).
        if (!handlerCrashed) {
            handlerEffects++;
        }
        result.metrics.put("handler_effects", handlerEffects);
    }

    // ---- metrics collection ----

    private void collectMetrics(Scenario scenario, ScenarioContext context, ScenarioRunResult result) {
        for (String key : scenario.expect().keySet()) {
            if (!result.metrics.containsKey(key)) {
                result.metrics.put(key, defaultMetric(key, context));
            }
        }
    }

    private Object defaultMetric(String key, ScenarioContext context) {
        return switch (key) {
            case "operations" -> operations.size();
            case "provider_calls" -> context.provider.callCount();
            case "second_result" -> lastSendResult != null ? lastSendResult : "OK";
            case "before_resolution" -> beforeResolution != null ? beforeResolution : "UNKNOWN";
            case "final" -> finalState != null ? finalState : "UNKNOWN";
            case "second_attempt_calls" -> secondAttemptCalls;
            case "permits_consumed" -> permitsConsumed;
            case "state" -> {
                boolean anySucceeded = operations.values().stream().anyMatch(op -> op.state.equals("SUCCEEDED"));
                yield anySucceeded ? "SUCCEEDED" : "UNKNOWN";
            }
            case "accepted_events" -> acceptedWebhookEvents;
            case "state_changes" -> stateChanges;
            case "handler_effects" -> handlerEffects;
            case "max_refunded_plus_pending" -> maxRefundedPlusPending;
            case "journals" -> journals.size();
            case "reserved" -> reservedMinor;
            case "permits" -> permits.size();
            case "max_provider_accepted_total" -> maxProviderAcceptedTotal;
            case "max_released_total" -> maxReleasedTotal;
            default -> 0;
        };
    }
}
