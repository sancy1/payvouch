package dev.payvouch.providers.conformance;

import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderCapabilities;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.providers.WebhookVerification;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Public provider conformance suite. Third-party adapter developers run these checks
 * against THEIR adapter from their own test project — no PayVouch internals required.
 *
 * Usage:
 * <pre>{@code
 * ConformanceReport report = ProviderConformanceSuite.run(() -> new NovaPayAdapter(sandboxKey)).join();
 * assertTrue(report.passed(), report.toString());
 * }</pre>
 *
 * The suite verifies the safety CONTRACT, not provider-specific behaviour:
 * typed results, honest capabilities, fail-fast unsupported operations,
 * webhook rejection of bad signatures, and stable provider identity.
 * Provider-specific sandbox scenarios belong in the adapter's own tests.
 */
public final class ProviderConformanceSuite {
    private static final Set<String> KNOWN_STATUSES =
            Set.of("accepted", "rejected", "not_found", "unknown");

    private ProviderConformanceSuite() { }

    /**
     * Runs all offline-safe conformance checks against an adapter factory.
     * The factory is invoked once per check group so adapters with per-call
     * state are exercised fresh. No network is required for the contract checks;
     * adapters that perform I/O in initiate should be configured with
     * sandbox credentials by the caller.
     */
    public static CompletableFuture<ConformanceReport> run(Supplier<ProviderAdapter> adapterFactory) {
        List<ConformanceCheck> checks = new ArrayList<>();

        // 1. Identity and capabilities are declared.
        ProviderAdapter adapter = adapterFactory.get();
        checks.add(adapter.providerId() == null || adapter.providerId().isBlank()
                ? ConformanceCheck.fail("provider_id", "providerId is null or empty")
                : ConformanceCheck.ok("provider_id", adapter.providerId()));

        ProviderCapabilities caps = adapter.capabilities();
        checks.add(caps.initiate() && caps.statusQuery() && caps.webhookVerification()
                ? ConformanceCheck.ok("capabilities_declared")
                : ConformanceCheck.fail("capabilities_declared",
                        "A payment adapter must declare initiate, statusQuery and webhookVerification"));

        // 2. Unsupported operations fail fast (UnsupportedOperationException, not a network call).
        List<UnsupportedCheck> unsupported = List.of(
                new UnsupportedCheck("capture_unsupported", caps.capture(),
                        () -> adapter.capture("ref", Money.of(1, "NGN"))),
                new UnsupportedCheck("refund_unsupported", caps.refund(),
                        () -> adapter.refund("ref", Money.of(1, "NGN"))),
                new UnsupportedCheck("authorize_unsupported", caps.authorize(),
                        () -> adapter.authorize(sampleRequest())),
                new UnsupportedCheck("void_unsupported", caps.void_(),
                        () -> adapter.void_("ref")));

        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (UnsupportedCheck u : unsupported) {
            chain = chain.thenCompose(x -> runUnsupportedCheck(u, checks));
        }

        // 3-5 run sequentially after the unsupported checks.
        return chain
                .thenCompose(x -> checkInitiate(adapter, checks))
                .thenCompose(x -> checkStatusVocabulary(adapter, checks))
                .thenCompose(x -> checkWebhookForgery(adapter, checks))
                .thenApply(x -> new ConformanceReport(List.copyOf(checks)));
    }

    private record UnsupportedCheck(String name, boolean declared,
                                    java.util.function.Supplier<CompletableFuture<?>> call) { }

    private static CompletableFuture<Void> runUnsupportedCheck(UnsupportedCheck u,
                                                               List<ConformanceCheck> checks) {
        if (u.declared()) return CompletableFuture.completedFuture(null);
        return u.call().get()
                .handle((r, ex) -> {
                    if (ex == null) {
                        checks.add(ConformanceCheck.fail(u.name(),
                                "Expected UnsupportedOperationException but call succeeded"));
                    } else {
                        Throwable cause = ex instanceof java.util.concurrent.CompletionException
                                && ex.getCause() != null ? ex.getCause() : ex;
                        if (cause instanceof UnsupportedOperationException) {
                            checks.add(ConformanceCheck.ok(u.name()));
                        } else {
                            checks.add(ConformanceCheck.fail(u.name(),
                                    "Expected UnsupportedOperationException, got " + cause.getClass().getSimpleName()));
                        }
                    }
                    return (Void) null;
                });
    }

    private static CompletableFuture<Void> checkInitiate(ProviderAdapter adapter,
                                                         List<ConformanceCheck> checks) {
        return adapter.initiate(sampleRequest())
                .handle((result, ex) -> {
                    if (ex != null) {
                        Throwable cause = ex instanceof java.util.concurrent.CompletionException
                                && ex.getCause() != null ? ex.getCause() : ex;
                        checks.add(ConformanceCheck.fail("initiate_typed_result",
                                "Threw " + cause.getClass().getSimpleName()
                                        + ": adapters must return typed results, not throw"));
                    } else if (result.accepted()) {
                        checks.add(result.error() == null
                                ? ConformanceCheck.ok("initiate_typed_result")
                                : ConformanceCheck.fail("initiate_typed_result",
                                        "accepted=true but error is set"));
                    } else {
                        checks.add(result.error() != null
                                ? ConformanceCheck.ok("initiate_typed_result",
                                        "rejected: " + result.error().kind())
                                : ConformanceCheck.fail("initiate_typed_result",
                                        "accepted=false but error is null"));
                    }
                    return (Void) null;
                });
    }

    private static CompletableFuture<Void> checkStatusVocabulary(ProviderAdapter adapter,
                                                                 List<ConformanceCheck> checks) {
        return adapter.queryStatus("conformance-probe")
                .handle((status, ex) -> {
                    if (ex != null) {
                        Throwable cause = ex instanceof java.util.concurrent.CompletionException
                                && ex.getCause() != null ? ex.getCause() : ex;
                        checks.add(ConformanceCheck.fail("status_vocabulary",
                                "Threw " + cause.getClass().getSimpleName()));
                    } else {
                        checks.add(status.status() != null && KNOWN_STATUSES.contains(status.status())
                                ? ConformanceCheck.ok("status_vocabulary", status.status())
                                : ConformanceCheck.fail("status_vocabulary",
                                        "Unknown status '" + status.status() + "' — expected one of: "
                                                + String.join(", ", KNOWN_STATUSES)));
                    }
                    return (Void) null;
                });
    }

    private static CompletableFuture<Void> checkWebhookForgery(ProviderAdapter adapter,
                                                               List<ConformanceCheck> checks) {
        return adapter.verifyWebhook("{\"probe\":true}".getBytes(StandardCharsets.UTF_8),
                        Map.of("x-forged-signature", "deadbeef"))
                .handle((forged, ex) -> {
                    if (ex != null) {
                        Throwable cause = ex instanceof java.util.concurrent.CompletionException
                                && ex.getCause() != null ? ex.getCause() : ex;
                        checks.add(ConformanceCheck.fail("webhook_rejects_forgery",
                                "Threw " + cause.getClass().getSimpleName()
                                        + " instead of returning verified=false"));
                    } else {
                        checks.add(!forged.verified()
                                ? ConformanceCheck.ok("webhook_rejects_forgery")
                                : ConformanceCheck.fail("webhook_rejects_forgery",
                                        "Adapter accepted a forged signature"));
                    }
                    return (Void) null;
                });
    }

    private static InitiateRequest sampleRequest() {
        return new InitiateRequest(
                "conformance-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                Money.of(100, "NGN"), "conformance-payer", "conformance-payee",
                "conformance probe", List.of("card"), null);
    }
}
