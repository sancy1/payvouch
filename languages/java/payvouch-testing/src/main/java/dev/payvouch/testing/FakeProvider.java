package dev.payvouch.testing;

import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.InitiateResult;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderCapabilities;
import dev.payvouch.core.providers.ProviderError;
import dev.payvouch.core.providers.ProviderErrorKind;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.providers.WebhookVerification;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeoutException;

/**
 * Scripted fake provider for conformance tests. Honours per-reference behaviour scripts,
 * records every call, and can emit webhooks (including duplicates and reordering).
 * Lives in PayVouch.Testing only; the core never references this module, so it cannot
 * be selected in production configuration.
 */
public final class FakeProvider implements ProviderAdapter {
    private final Map<String, Queue<FakeBehaviour>> scripts = new HashMap<>();
    private final List<ProviderCall> calls = new ArrayList<>();
    private final FakeClock clock;
    private FakeBehaviour defaultBehaviour = FakeBehaviour.Accept;

    public FakeProvider(FakeClock clock) {
        this.clock = clock != null ? clock : new FakeClock();
    }

    public FakeProvider() {
        this(null);
    }

    @Override
    public String providerId() {
        return "fake";
    }

    @Override
    public ProviderCapabilities capabilities() {
        return new ProviderCapabilities(true, true, true);
    }

    @Override
    public CompletableFuture<InitiateResult> initiate(InitiateRequest request) {
        return callAsync(request.providerRequestRef(), request.providerRequestRef())
                .thenApply(outcome -> switch (outcome.kind()) {
                    case Accepted -> InitiateResult.ok("fake-" + request.providerRequestRef());
                    case Rejected -> InitiateResult.fail(new ProviderError(
                            ProviderErrorKind.REJECTED, outcome.reason(), "fake declined"));
                    case NotFound -> InitiateResult.fail(new ProviderError(
                            ProviderErrorKind.NOT_FOUND, outcome.reason(), "fake not found"));
                })
                .exceptionally(ex -> {
                    // Lost response: the provider may have accepted. This is Unknown, never failure.
                    return new InitiateResult(false, null,
                            new ProviderError(ProviderErrorKind.TIMEOUT, null, ex.getMessage()));
                });
    }

    @Override
    public CompletableFuture<StatusResult> queryStatus(String providerRequestRef) {
        FakeOutcome outcome = query(providerRequestRef);
        return CompletableFuture.completedFuture(switch (outcome.kind()) {
            case Accepted -> new StatusResult("accepted", "fake-" + providerRequestRef, null);
            case Rejected -> new StatusResult("rejected", null,
                    new ProviderError(ProviderErrorKind.REJECTED, outcome.reason(), "fake declined"));
            case NotFound -> new StatusResult("not_found", null,
                    new ProviderError(ProviderErrorKind.NOT_FOUND, outcome.reason(), "fake not found"));
        });
    }

    @Override
    public CompletableFuture<WebhookVerification> verifyWebhook(byte[] rawBody, Map<String, String> headers) {
        String signature = headers.get("x-fake-signature");
        return CompletableFuture.completedFuture("valid".equals(signature)
                ? WebhookVerification.ok("payment.completed")
                : WebhookVerification.fail(new ProviderError(
                        ProviderErrorKind.AUTHENTICATION, null, "invalid fake webhook signature")));
    }

    public List<ProviderCall> calls() {
        return List.copyOf(calls);
    }

    public int callCount() {
        return calls.size();
    }

    /** Script the behaviour for a reference. Last scripted behaviour repeats. */
    public void script(String reference, FakeBehaviour... behaviours) {
        Queue<FakeBehaviour> queue = new ConcurrentLinkedQueue<>();
        for (FakeBehaviour b : behaviours) queue.add(b);
        scripts.put(reference, queue);
    }

    public FakeBehaviour getDefaultBehaviour() {
        return defaultBehaviour;
    }

    public void setDefaultBehaviour(FakeBehaviour behaviour) {
        this.defaultBehaviour = behaviour;
    }

    /** Simulates one provider call. LoseResponse throws TimeoutException after recording. */
    public CompletableFuture<FakeOutcome> callAsync(String reference, String payload) {
        try {
            String hash = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(payload.getBytes(StandardCharsets.UTF_8)));
            calls.add(new ProviderCall(reference, hash, clock.getUtcNow()));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        FakeBehaviour behaviour = nextBehaviour(reference, true);
        return switch (behaviour) {
            case Delay -> CompletableFuture.supplyAsync(() -> {
                try {
                    Thread.sleep(30_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new FakeOutcome(FakeOutcomeKind.Accepted, reference);
            });
            case LoseResponse, AcceptThenLoseResponse ->
                    // The provider DID accept; the response is lost. This is the Unknown case.
                    CompletableFuture.failedFuture(new TimeoutException("fake provider lost the response"));
            case Reject -> CompletableFuture.completedFuture(
                    new FakeOutcome(FakeOutcomeKind.Rejected, reference, "fake_decline"));
            case NotFound -> CompletableFuture.completedFuture(
                    new FakeOutcome(FakeOutcomeKind.NotFound, reference));
            default -> CompletableFuture.completedFuture(
                    new FakeOutcome(FakeOutcomeKind.Accepted, reference));
        };
    }

    /** Status query: what the provider would report now for a reference. */
    public FakeOutcome query(String reference) {
        FakeBehaviour behaviour = nextBehaviour(reference, false);
        return switch (behaviour) {
            case Reject -> new FakeOutcome(FakeOutcomeKind.Rejected, reference, "fake_decline");
            case NotFound -> new FakeOutcome(FakeOutcomeKind.NotFound, reference);
            default -> new FakeOutcome(FakeOutcomeKind.Accepted, reference);
        };
    }

    private FakeBehaviour nextBehaviour(String reference, boolean consume) {
        Queue<FakeBehaviour> queue = scripts.get(reference);
        if (queue != null && !queue.isEmpty()) {
            FakeBehaviour next = queue.peek();
            if (consume) queue.poll();
            if (queue.isEmpty()) scripts.remove(reference);
            return next;
        }
        return defaultBehaviour;
    }
}
