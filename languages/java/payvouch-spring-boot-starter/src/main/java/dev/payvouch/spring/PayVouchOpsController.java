package dev.payvouch.spring;

import dev.payvouch.core.actions.ActionKind;
import dev.payvouch.core.actions.ActionOrchestrator;
import dev.payvouch.core.actions.CustomerAction;
import dev.payvouch.core.auth.AuthorizationApproval;
import dev.payvouch.core.auth.AuthorizationBinding;
import dev.payvouch.core.auth.StepUpPolicy;
import dev.payvouch.core.auth.TransactionAuthorization;
import dev.payvouch.core.billing.BillingSchedule;
import dev.payvouch.core.billing.RecurringBilling;
import dev.payvouch.core.budget.UncertaintyBudget;
import dev.payvouch.core.cases.CaseExport;
import dev.payvouch.core.cases.CaseRecord;
import dev.payvouch.core.cases.TimelineEntry;
import dev.payvouch.core.chain.OnChainTransfer;
import dev.payvouch.core.chain.OnChainVerification;
import dev.payvouch.core.conformance.CheckStage;
import dev.payvouch.core.conformance.ExpectedDifference;
import dev.payvouch.core.conformance.IntentToSettlementCheck;
import dev.payvouch.core.custody.CustodyAdapter;
import dev.payvouch.core.custody.SigningResponse;
import dev.payvouch.core.devices.DeviceIntegration;
import dev.payvouch.core.devices.DeviceIntent;
import dev.payvouch.core.evidence.EvidenceReceipt;
import dev.payvouch.core.evidence.EvidenceReceiptService;
import dev.payvouch.core.evidence.EvidenceRecord;
import dev.payvouch.core.fuse.MoneyFlowFuse;
import dev.payvouch.core.intents.PaymentIntent;
import dev.payvouch.core.iso20022.Iso20022Mapper;
import dev.payvouch.core.iso20022.Iso20022Message;
import dev.payvouch.core.iso20022.Iso20022Validator;
import dev.payvouch.core.mandates.Mandate;
import dev.payvouch.core.mandates.MandateRequest;
import dev.payvouch.core.mandates.MandateService;
import dev.payvouch.core.money.Money;
import dev.payvouch.core.payee.PayeeVerifier;
import dev.payvouch.core.pipeline.ChargeContext;
import dev.payvouch.core.policy.PolicyEngine;
import dev.payvouch.core.pq.HybridKeyPair;
import dev.payvouch.core.pq.HybridSignature;
import dev.payvouch.core.pq.PqReadiness;
import dev.payvouch.core.reconciliation.Camt053Importer;
import dev.payvouch.core.reconciliation.ReconciliationMatcher;
import dev.payvouch.core.reconciliation.SettlementRecord;
import dev.payvouch.core.reconciliation.ReconBreak;
import dev.payvouch.core.recovery.RecoveryBlueprint;
import dev.payvouch.core.replay.IncidentReplay;
import dev.payvouch.core.replay.TimelineEvent;
import dev.payvouch.core.risk.RiskEngine;
import dev.payvouch.core.risk.RiskSignal;
import dev.payvouch.core.routing.RouteDecision;
import dev.payvouch.core.routing.RoutingCandidate;
import dev.payvouch.core.routing.RoutingPolicy;
import dev.payvouch.core.screening.ScreeningService;
import dev.payvouch.core.settlement.FinalityModel;
import dev.payvouch.core.settlement.SettlementStage;
import dev.payvouch.core.stablecoin.PriceFeed;
import dev.payvouch.core.stablecoin.StablecoinEntry;
import dev.payvouch.core.stablecoin.StablecoinPolicy;
import dev.payvouch.core.stablecoin.StatusFeed;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.providers.CapabilityGapException;
import dev.payvouch.providers.ProviderCapabilityChecks;
import dev.payvouch.providers.RefundResult;
import dev.payvouch.storage.postgres.BillingStore;
import dev.payvouch.storage.postgres.CaseEvent;
import dev.payvouch.storage.postgres.CaseStore;
import dev.payvouch.storage.postgres.CrashRecoverySweeper;
import dev.payvouch.storage.postgres.DefaultHostedFields;
import dev.payvouch.storage.postgres.MethodReferenceStore;
import dev.payvouch.storage.postgres.OperationalSignalSource;
import dev.payvouch.storage.postgres.OperationalSignals;
import dev.payvouch.storage.postgres.OperationStore;
import dev.payvouch.storage.postgres.OutcomeResolver;
import dev.payvouch.storage.postgres.PayVouchFacade;
import dev.payvouch.storage.postgres.PaymentConfirmer;
import dev.payvouch.storage.postgres.ReconStore;
import dev.payvouch.storage.postgres.Refund;
import dev.payvouch.storage.postgres.RefundStore;
import dev.payvouch.storage.postgres.StoredBillingSchedule;
import dev.payvouch.storage.postgres.StoredCase;
import dev.payvouch.storage.postgres.TimelineStore;
import dev.payvouch.storage.postgres.UnresolvedOperation;
import dev.payvouch.storage.postgres.WebhookInbox;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Date;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Extended PayVouch operations endpoints (PV-21..PV-53, IN-03..IN-08).
 * Mirrors the C# PayVouchOpsEndpoints. Every service is optional: an endpoint that
 * needs a missing service returns 501.
 */
@RestController
@RequestMapping("/payvouch")
@ConditionalOnBean(PayVouchOpsOptions.class)
public class PayVouchOpsController {

    private static final String[] DEFAULT_BILLING_METHODS = { "card" };

    private final PayVouchOpsOptions options;
    private final PayVouchFacade facade;
    private final OutcomeResolver outcomeResolver;
    private final CrashRecoverySweeper sweeper;
    private final WebhookInbox inbox;
    private final RefundStore refunds;
    private final CaseStore cases;
    private final BillingStore billing;
    private final TimelineStore timeline;
    private final ReconStore recon;
    private final OperationalSignalSource signals;
    private final MethodReferenceStore methods;
    private final OperationStore operationStore;

    public PayVouchOpsController(PayVouchOpsOptions options, PayVouchFacade facade) {
        this.options = options;
        this.facade = facade;
        String cs = options.connectionString();
        this.operationStore = new OperationStore(cs);
        this.outcomeResolver = new OutcomeResolver(operationStore, cs);
        this.sweeper = new CrashRecoverySweeper(operationStore, cs);
        this.inbox = new WebhookInbox(cs, operationStore);
        this.refunds = new RefundStore(cs);
        this.cases = new CaseStore(cs);
        this.billing = new BillingStore(cs);
        this.timeline = new TimelineStore(cs);
        this.recon = new ReconStore(cs);
        this.signals = new OperationalSignalSource(cs);
        this.methods = options.cryptoProvider() != null
                ? new MethodReferenceStore(cs, options.cryptoProvider()) : null;
    }

    private TenantContext tenant() {
        return TenantContext.create(options.tenantId());
    }

    private boolean isAuthorized(HttpHeaders headers) {
        String apiKey = options.apiKey();
        if (apiKey == null) return true;
        String provided = headers.getFirst("X-PayVouch-Key");
        if (provided == null) return false;
        byte[] expected = apiKey.getBytes(StandardCharsets.UTF_8);
        byte[] actual = provided.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }

    private static ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    private static ResponseEntity<?> notImplemented(String what) {
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).body(Map.of("error", what));
    }

    private static <T> T await(CompletableFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw cause instanceof RuntimeException re ? re : new IllegalStateException(cause);
        }
    }

    private static Instant instant(String value) {
        return value == null || value.isBlank() ? null : Instant.parse(value);
    }

    // ---------- Operations admin ----------

    @GetMapping("/operations/unresolved")
    public CompletableFuture<ResponseEntity<?>> unresolved(@RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return outcomeResolver.unresolved(options.tenantId())
                .thenApply(ops -> {
                    List<Map<String, Object>> out = new ArrayList<>();
                    for (UnresolvedOperation u : ops) {
                        Map<String, Object> m = new HashMap<>();
                        m.put("operationId", u.operationId());
                        m.put("publicRef", u.publicRef() != null ? u.publicRef().value() : null);
                        m.put("amountMinor", u.amountMinor());
                        m.put("currency", u.currency());
                        m.put("age", u.age() != null ? u.age().toString() : null);
                        m.put("createdAt", u.createdAt());
                        out.add(m);
                    }
                    return (ResponseEntity<?>) ResponseEntity.ok(out);
                });
    }

    @PostMapping("/operations/{operationId}/resolve")
    public CompletableFuture<ResponseEntity<?>> resolve(@PathVariable UUID operationId,
                                                        @RequestBody OpsRequests.ResolveBody body,
                                                        @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (options.profile() == null)
            return CompletableFuture.completedFuture(notImplemented("no provider profile configured"));
        return outcomeResolver.resolveManually(tenant(), operationId, body.operatorId(),
                        body.reason(), body.targetState())
                .thenApply(result -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("result", result)));
    }

    @PostMapping("/operations/{publicRef}/confirm")
    public CompletableFuture<ResponseEntity<?>> confirm(@PathVariable String publicRef,
                                                        @RequestBody OpsRequests.ConfirmBody body,
                                                        @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (options.profile() == null || options.adapter() == null)
            return CompletableFuture.completedFuture(notImplemented("no provider profile configured"));
        return facade.getStatus(tenant(), publicRef)
                .thenCompose(op -> {
                    if (op == null)
                        return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity.notFound().build());
                    PaymentConfirmer confirmer = new PaymentConfirmer(operationStore, options.connectionString());
                    return confirmer.confirm(tenant(), op.operationId(), options.adapter(), options.profile(),
                                    Money.of(body.amountMinor(), body.currency()))
                            .thenApply(result -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("result", result)));
                });
    }

    @PostMapping("/webhooks/replay")
    public CompletableFuture<ResponseEntity<?>> replayWebhooks(@RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (options.profile() == null || options.adapter() == null)
            return CompletableFuture.completedFuture(notImplemented("no provider profile configured"));
        return inbox.replayDead(tenant(), options.profile().provider(), options.adapter(), options.profile())
                .thenApply(count -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("replayed", count)));
    }

    @PostMapping("/ops/sweep")
    public CompletableFuture<ResponseEntity<?>> sweep(@RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return sweeper.sweep(options.tenantId())
                .thenApply(count -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("swept", count)));
    }

    @GetMapping("/operations/{publicRef}/timeline")
    public CompletableFuture<ResponseEntity<?>> operationTimeline(@PathVariable String publicRef,
                                                                  @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return facade.getStatus(tenant(), publicRef)
                .thenCompose(op -> {
                    if (op == null)
                        return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity.notFound().build());
                    return timeline.getTimeline(tenant(), op.operationId())
                            .thenApply(events -> {
                                List<Map<String, Object>> out = new ArrayList<>();
                                for (var e : events) {
                                    Map<String, Object> m = new HashMap<>();
                                    m.put("at", e.at());
                                    m.put("source", e.source());
                                    m.put("eventType", e.eventType());
                                    m.put("summary", e.summary());
                                    out.add(m);
                                }
                                return (ResponseEntity<?>) ResponseEntity.ok(out);
                            });
                });
    }

    @GetMapping("/ops/signals")
    public CompletableFuture<ResponseEntity<?>> opsSignals(@RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return signals.get()
                .thenApply(s -> (ResponseEntity<?>) ResponseEntity.ok(signalsMap(s)));
    }

    private static Map<String, Object> signalsMap(OperationalSignals s) {
        Map<String, Object> m = new HashMap<>();
        m.put("oldestUnknownAge", s.oldestUnknownAge() != null ? s.oldestUnknownAge().toString() : null);
        m.put("duplicateWebhookCount", s.duplicateWebhookCount());
        m.put("webhookLag", s.webhookLag() != null ? s.webhookLag().toString() : null);
        return m;
    }

    // ---------- Refunds and disputes (PV-16) ----------

    @PostMapping("/refunds")
    public CompletableFuture<ResponseEntity<?>> createRefund(@RequestBody OpsRequests.RefundBody body,
                                                             @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (options.refundAdapter() == null)
            return CompletableFuture.completedFuture(notImplemented("no refund adapter configured"));
        if (options.profile() != null) {
            try {
                ProviderCapabilityChecks.requireRefund(options.profile());
            } catch (CapabilityGapException e) {
                return CompletableFuture.completedFuture(
                        ResponseEntity.unprocessableEntity().body(Map.of("error", e.getMessage())));
            }
        }
        if (options.finalityProfile() != null && !options.finalityProfile().canReverse())
            return CompletableFuture.completedFuture(
                    ResponseEntity.unprocessableEntity().body(Map.of("error", "provider cannot reverse")));

        UUID refundOperationId = UUID.randomUUID();
        return refunds.reserve(tenant(), refundOperationId, body.operationId(),
                        body.amountMinor(), body.currency())
                .thenCompose(refundId -> {
                    if (refundId == null)
                        return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity
                                .unprocessableEntity().body(Map.of("error", "insufficient refundable amount")));
                    return options.refundAdapter().refund(refundId, body.operationId(),
                                    body.amountMinor(), body.currency())
                            .thenCompose(result -> {
                                String state = result.unknown() ? "UNKNOWN"
                                        : result.success() ? "SUCCEEDED" : "FAILED";
                                return refunds.mark(tenant(), refundId, state, result.providerRef())
                                        .thenApply(x -> {
                                            Map<String, Object> m = new HashMap<>();
                                            m.put("refundId", refundId);
                                            m.put("state", state);
                                            m.put("providerRef", result.providerRef());
                                            return (ResponseEntity<?>) ResponseEntity.ok(m);
                                        });
                            });
                });
    }

    @GetMapping("/refunds/{refundId}")
    public CompletableFuture<ResponseEntity<?>> getRefund(@PathVariable UUID refundId,
                                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return refunds.get(tenant(), refundId)
                .thenApply(refund -> refund == null
                        ? (ResponseEntity<?>) ResponseEntity.notFound().build()
                        : (ResponseEntity<?>) ResponseEntity.ok(refund));
    }

    @PostMapping("/disputes")
    public CompletableFuture<ResponseEntity<?>> recordDispute(@RequestBody OpsRequests.DisputeBody body,
                                                              @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return refunds.recordDispute(tenant(), UUID.randomUUID(), body.operationId(), body.providerId(),
                        body.amountMinor(), body.currency(), body.reason(), instant(body.deadline()))
                .thenApply(disputeId -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("disputeId", disputeId)));
    }

    // ---------- Cases (PV-44) ----------

    @PostMapping("/cases")
    public CompletableFuture<ResponseEntity<?>> openCase(@RequestBody OpsRequests.OpenCaseBody body,
                                                         @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return cases.open(tenant(), body.operationId(), body.caseType(),
                        Duration.ofSeconds(body.deadlineSeconds()), Instant.now())
                .thenApply(caseId -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("caseId", caseId)));
    }

    @GetMapping("/cases/{caseId}")
    public CompletableFuture<ResponseEntity<?>> getCase(@PathVariable UUID caseId,
                                                        @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return cases.get(tenant(), caseId)
                .thenCompose(c -> {
                    if (c == null)
                        return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity.notFound().build());
                    return cases.getEvents(tenant(), caseId)
                            .thenApply(events -> (ResponseEntity<?>) ResponseEntity.ok(caseMap(c, events)));
                });
    }

    private static Map<String, Object> caseMap(StoredCase c, List<CaseEvent> events) {
        Map<String, Object> m = new HashMap<>();
        m.put("caseId", c.caseId());
        m.put("operationId", c.operationId());
        m.put("caseType", c.caseType());
        m.put("status", c.status());
        m.put("deadline", c.deadline());
        m.put("openedAt", c.openedAt());
        List<Map<String, Object>> timeline = new ArrayList<>();
        for (CaseEvent e : events) {
            Map<String, Object> ev = new HashMap<>();
            ev.put("seq", e.seq());
            ev.put("eventType", e.eventType());
            ev.put("detail", e.detail());
            ev.put("occurredAt", e.occurredAt());
            timeline.add(ev);
        }
        m.put("timeline", timeline);
        return m;
    }

    @PostMapping("/cases/{caseId}/close")
    public CompletableFuture<ResponseEntity<?>> closeCase(@PathVariable UUID caseId,
                                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return cases.close(tenant(), caseId)
                .thenApply(closed -> closed
                        ? (ResponseEntity<?>) ResponseEntity.ok(Map.of("closed", true))
                        : (ResponseEntity<?>) ResponseEntity.notFound().build());
    }

    @GetMapping("/cases/{caseId}/export")
    public CompletableFuture<ResponseEntity<?>> exportCase(@PathVariable UUID caseId,
                                                           @RequestParam(defaultValue = "json") String format,
                                                           @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return cases.get(tenant(), caseId)
                .thenCompose(c -> {
                    if (c == null)
                        return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity.notFound().build());
                    return cases.getEvents(tenant(), caseId)
                            .thenApply(events -> {
                                CaseRecord record = new CaseRecord(
                                        "case_" + c.caseId().toString().replace("-", ""),
                                        c.operationId() != null ? c.operationId().toString() : "",
                                        c.caseType(), c.openedAt(), c.deadline(), c.status());
                                List<TimelineEntry> tl = new ArrayList<>();
                                for (CaseEvent e : events)
                                    tl.add(new TimelineEntry(e.occurredAt(), e.eventType(), e.detail()));
                                boolean csv = "csv".equalsIgnoreCase(format);
                                String content = csv
                                        ? CaseExport.exportCsv(record, tl)
                                        : CaseExport.exportJson(record, tl);
                                String contentType = csv ? "text/csv" : "application/json";
                                return (ResponseEntity<?>) ResponseEntity.ok()
                                        .contentType(MediaType.parseMediaType(contentType))
                                        .body(content);
                            });
                });
    }

    // ---------- Billing (PV-53) ----------

    @PostMapping("/billing/schedules")
    public CompletableFuture<ResponseEntity<?>> createSchedule(@RequestBody OpsRequests.BillingScheduleBody body,
                                                               @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        Date startDate = Date.valueOf(LocalDate.parse(body.startDate()));
        return billing.create(tenant(), body.customerRef(), body.payeeRef(), body.amountMinor(),
                        body.currency(), body.frequency(), startDate, body.consentRef())
                .thenApply(scheduleId -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("scheduleId", scheduleId)));
    }

    @GetMapping("/billing/schedules")
    public CompletableFuture<ResponseEntity<?>> listSchedules(@RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return billing.list(tenant())
                .thenApply(list -> (ResponseEntity<?>) ResponseEntity.ok(list));
    }

    @PostMapping("/billing/schedules/{scheduleId}/status")
    public CompletableFuture<ResponseEntity<?>> setScheduleStatus(@PathVariable UUID scheduleId,
                                                                  @RequestBody OpsRequests.BillingStatusBody body,
                                                                  @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        return billing.setStatus(tenant(), scheduleId, body.status())
                .thenApply(ok -> ok
                        ? (ResponseEntity<?>) ResponseEntity.ok(Map.of("status", body.status()))
                        : (ResponseEntity<?>) ResponseEntity.notFound().build());
    }

    @PostMapping("/billing/invoices")
    public CompletableFuture<ResponseEntity<?>> createInvoice(@RequestBody OpsRequests.InvoiceBody body,
                                                              @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (options.adapter() == null)
            return CompletableFuture.completedFuture(notImplemented("no provider adapter configured"));
        return billing.get(tenant(), body.scheduleId())
                .thenCompose(schedule -> {
                    if (schedule == null)
                        return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity.notFound().build());
                    if (!"ACTIVE".equals(schedule.status()))
                        return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity
                                .unprocessableEntity().body(Map.of("error", "schedule not active")));

                    BillingSchedule billingSchedule = new BillingSchedule(
                            schedule.scheduleId().toString().replace("-", ""),
                            schedule.customerRef(), schedule.payeeRef(), schedule.amountMinor(),
                            schedule.currency(), schedule.frequency(),
                            schedule.startDate().toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant(),
                            schedule.consentRef());
                    if (!RecurringBilling.hasValidConsent(billingSchedule, body.consentRef()))
                        return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity
                                .unprocessableEntity().body(Map.of("error", "consent required")));

                    var invoice = RecurringBilling.generateInvoice(billingSchedule, body.period());
                    var dunning = RecurringBilling.getDunningStage(body.failureCount());

                    PaymentIntent intent = PaymentIntent.create(options.tenantId(),
                            Money.of(schedule.amountMinor(), schedule.currency()),
                            schedule.customerRef(), schedule.payeeRef(),
                            "invoice " + body.period(), List.of(DEFAULT_BILLING_METHODS),
                            null, null, Map.of());
                    return facade.charge(tenant(), invoice.invoiceId(), intent, options.adapter())
                            .thenApply(charge -> {
                                Map<String, Object> chargeMap = new HashMap<>();
                                chargeMap.put("publicRef", charge.publicRef());
                                chargeMap.put("outcome", charge.outcome());
                                Map<String, Object> m = new HashMap<>();
                                m.put("invoice", invoice);
                                m.put("dunning", dunning.name());
                                m.put("charge", chargeMap);
                                return (ResponseEntity<?>) ResponseEntity.ok(m);
                            });
                });
    }

    // ---------- Method references / tokenisation (PV-34) ----------

    @PostMapping("/methods")
    public CompletableFuture<ResponseEntity<?>> createMethod(@RequestBody OpsRequests.MethodBody body,
                                                             @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (methods == null)
            return CompletableFuture.completedFuture(notImplemented("no crypto provider configured"));
        return methods.create(tenant(), body.provider(), body.providerToken())
                .thenApply(referenceId -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("referenceId", referenceId)));
    }

    @PostMapping("/methods/{referenceId}/resolve")
    public CompletableFuture<ResponseEntity<?>> resolveMethod(@PathVariable String referenceId,
                                                              @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (methods == null)
            return CompletableFuture.completedFuture(notImplemented("no crypto provider configured"));
        return methods.resolve(tenant(), referenceId)
                .thenApply(resolved -> resolved == null
                        ? (ResponseEntity<?>) ResponseEntity.notFound().build()
                        : (ResponseEntity<?>) ResponseEntity.ok(Map.of(
                                "provider", resolved.provider(), "token", resolved.token())));
    }

    @PostMapping("/methods/{referenceId}/revoke")
    public CompletableFuture<ResponseEntity<?>> revokeMethod(@PathVariable String referenceId,
                                                             @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (methods == null)
            return CompletableFuture.completedFuture(notImplemented("no crypto provider configured"));
        return methods.revoke(tenant(), referenceId)
                .thenApply(ok -> ok
                        ? (ResponseEntity<?>) ResponseEntity.ok(Map.of("revoked", true))
                        : (ResponseEntity<?>) ResponseEntity.notFound().build());
    }

    @DeleteMapping("/methods/{referenceId}")
    public CompletableFuture<ResponseEntity<?>> deleteMethod(@PathVariable String referenceId,
                                                             @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (methods == null)
            return CompletableFuture.completedFuture(notImplemented("no crypto provider configured"));
        return methods.delete(tenant(), referenceId)
                .thenApply(ok -> ok
                        ? (ResponseEntity<?>) ResponseEntity.ok(Map.of("deleted", true))
                        : (ResponseEntity<?>) ResponseEntity.notFound().build());
    }

    @GetMapping("/methods/hosted-fields/{provider}")
    public ResponseEntity<?> hostedFields(@PathVariable String provider,
                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        try {
            return ResponseEntity.ok(new DefaultHostedFields().getConfig(provider));
        } catch (IllegalStateException e) {
            return ResponseEntity.unprocessableEntity().body(Map.of("error", e.getMessage()));
        }
    }

    // ---------- ISO 20022 (PV-25) ----------

    @PostMapping("/iso20022/messages")
    public ResponseEntity<?> isoMessage(@RequestBody OpsRequests.IsoMessageBody body,
                                        @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        Iso20022Message message = Iso20022Mapper.fromIntent(body.messageId(), body.endToEndId(),
                body.amountMinor(), body.currency(), body.debtorName(), body.creditorName(),
                body.debtorAccount(), body.creditorAccount(), body.remittanceInfo());
        return ResponseEntity.ok(Map.of("xml", Iso20022Mapper.toXml(message)));
    }

    @PostMapping("/iso20022/validate")
    public ResponseEntity<?> isoValidate(@RequestBody OpsRequests.IsoValidateBody body,
                                         @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        Iso20022Message message = new Iso20022Message(body.messageId(), body.endToEndId(),
                body.amountMinor(), body.currency(), body.debtorName(), body.creditorName(),
                body.debtorAccount(), body.creditorAccount(), body.remittanceInfo());
        String error = Iso20022Validator.validate(message, body.corridor());
        return error == null
                ? ResponseEntity.ok(Map.of("valid", true))
                : ResponseEntity.unprocessableEntity().body(Map.of("error", error));
    }

    @PostMapping(value = "/iso20022/parse", consumes = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<?> isoParse(@RequestBody String xml,
                                      @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        Iso20022Message message = Iso20022Mapper.fromXml(xml);
        return message == null
                ? ResponseEntity.badRequest().body(Map.of("error", "invalid_message"))
                : ResponseEntity.ok(message);
    }

    // ---------- On-chain verification (PV-50) ----------

    @PostMapping("/chain/verify")
    public ResponseEntity<?> chainVerify(@RequestBody OpsRequests.ChainVerifyBody body,
                                         @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        OnChainTransfer transfer = new OnChainTransfer(body.txHash(), body.chain(), body.asset(),
                body.from(), body.to(), body.amountMinor(), body.confirmations(), body.reorged());
        boolean ok = OnChainVerification.verify(transfer, body.expectedTo(), body.expectedAmountMinor());
        return ResponseEntity.ok(Map.of("verified", ok));
    }

    // ---------- Custody (PV-51) ----------

    @PostMapping("/custody/sign")
    public CompletableFuture<ResponseEntity<?>> custodySign(@RequestBody OpsRequests.CustodySignBody body,
                                                            @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (options.custodyProvider() == null)
            return CompletableFuture.completedFuture(notImplemented("no custody provider configured"));
        var request = CustodyAdapter.createRequest(body.intentDigest(), body.payload(),
                options.custodyProviderName() != null ? options.custodyProviderName() : "default",
                Instant.now());
        return CustodyAdapter.requestSignature(options.custodyProvider(), request,
                        body.approvedDigest(), body.multiPartyApproved())
                .thenApply(response -> response == null
                        ? (ResponseEntity<?>) ResponseEntity.unprocessableEntity()
                                .body(Map.of("error", "policy not satisfied"))
                        : (ResponseEntity<?>) ResponseEntity.ok(response));
    }

    // ---------- Stablecoin (PV-52) ----------

    @PostMapping("/stablecoin/check")
    public ResponseEntity<?> stablecoinCheck(@RequestBody OpsRequests.StablecoinBody body,
                                             @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        Instant now = Instant.now();
        StablecoinEntry entry = StablecoinPolicy.defaultAllowList().stream()
                .filter(e -> e.asset().equalsIgnoreCase(body.asset()))
                .findFirst().orElse(null);
        PriceFeed priceFeed = body.priceFeed() != null
                ? new PriceFeed(body.priceFeed().asset(),
                        new BigDecimal(body.priceFeed().priceUsd()), instant(body.priceFeed().timestamp()))
                : null;
        StatusFeed statusFeed = body.statusFeed() != null
                ? new StatusFeed(body.statusFeed().asset(), body.statusFeed().status(),
                        instant(body.statusFeed().timestamp()))
                : null;
        boolean allowed = StablecoinPolicy.isAllowed(body.asset(), entry, priceFeed, statusFeed, now);
        boolean pause = StablecoinPolicy.shouldPause(body.asset(), priceFeed, statusFeed, now);
        return ResponseEntity.ok(Map.of("allowed", allowed, "pause", pause));
    }

    // ---------- Post-quantum (PV-36) ----------

    @GetMapping("/pq/inventory")
    public ResponseEntity<?> pqInventory(@RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        Map<String, Object> m = new HashMap<>();
        m.put("inventory", PqReadiness.inventory());
        m.put("measurements", PqReadiness.measure());
        return ResponseEntity.ok(m);
    }

    @PostMapping("/pq/sign")
    public ResponseEntity<?> pqSign(@RequestBody OpsRequests.PqSignBody body,
                                    @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        HybridKeyPair keyPair = HybridKeyPair.generate();
        HybridSignature signature = keyPair.sign(body.data().getBytes(StandardCharsets.UTF_8));
        Map<String, Object> m = new HashMap<>();
        m.put("signature", signature);
        m.put("publicKey", Base64.getEncoder().encodeToString(keyPair.exportPublicKey()));
        return ResponseEntity.ok(m);
    }

    @PostMapping("/pq/verify")
    public ResponseEntity<?> pqVerify(@RequestBody OpsRequests.PqVerifyBody body,
                                      @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        byte[] data = body.data().getBytes(StandardCharsets.UTF_8);
        HybridSignature signature = new HybridSignature(body.classicalSignature(),
                body.pqSignature(), HybridKeyPair.ALGORITHM_ID);
        boolean ok = HybridKeyPair.verify(data, signature,
                Base64.getDecoder().decode(body.publicKey()));
        return ResponseEntity.ok(Map.of("verified", ok));
    }

    // ---------- Incident replay (IN-08) ----------

    @PostMapping("/replay/export")
    public ResponseEntity<?> replayExport(@RequestBody OpsRequests.ReplayBody body,
                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        List<TimelineEvent> events = new ArrayList<>();
        if (body.events() != null) {
            for (OpsRequests.ReplayEventBody e : body.events())
                events.add(new TimelineEvent(instant(e.at()), e.type(), e.data()));
        }
        var redacted = IncidentReplay.exportRedactedTimeline(events);
        var scenario = IncidentReplay.createScenario(redacted, body.reviewed());
        Map<String, Object> m = new HashMap<>();
        m.put("scenario", scenario);
        m.put("events", IncidentReplay.replay(scenario));
        return ResponseEntity.ok(m);
    }

    // ---------- Recovery blueprint (PV-49) ----------

    @GetMapping("/recovery/blueprint")
    public ResponseEntity<?> recoveryBlueprint(@RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        var rules = RecoveryBlueprint.defaultRules();
        Map<String, Object> m = new HashMap<>();
        m.put("backupInterval", rules.backupInterval() != null ? rules.backupInterval().toString() : null);
        m.put("restoreTestInterval", rules.restoreTestInterval() != null ? rules.restoreTestInterval().toString() : null);
        m.put("automaticFailover", rules.automaticFailover());
        return ResponseEntity.ok(m);
    }

    // ---------- Devices (PV-26) ----------

    @PostMapping("/devices/intent")
    public ResponseEntity<?> deviceIntent(@RequestBody OpsRequests.DeviceIntentBody body,
                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        DeviceIntent intent = DeviceIntegration.createIntent(body.deviceId(), body.amountMinor(),
                body.currency(), body.payeeRef(), body.sessionId(), Instant.now());
        return ResponseEntity.ok(intent);
    }

    @PostMapping("/devices/attest")
    public ResponseEntity<?> deviceAttest(@RequestBody OpsRequests.DeviceAttestBody body,
                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        if (options.deviceAttestationKey() == null || options.deviceAttestationKey().length == 0)
            return notImplemented("no attestation key configured");
        return ResponseEntity.ok(DeviceIntegration.verifyAttestation(
                body.deviceId(), body.platform(), body.attestationToken()));
    }

    @PostMapping("/devices/confirm")
    public ResponseEntity<?> deviceConfirm(@RequestBody OpsRequests.DeviceConfirmBody body,
                                           @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        DeviceIntent intent = new DeviceIntent(body.intentId(), body.deviceId(), body.amountMinor(),
                body.currency(), body.payeeRef(), body.sessionId(), instant(body.createdAt()), body.attested());
        boolean ok = DeviceIntegration.confirmAmount(intent, body.confirmedAmountMinor());
        return ResponseEntity.ok(Map.of("confirmed", ok));
    }

    // ---------- Customer actions (PV-24) ----------

    @PostMapping("/actions")
    public ResponseEntity<?> createAction(@RequestBody OpsRequests.ActionBody body,
                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        try {
            CustomerAction action = ActionOrchestrator.createAction(
                    ActionKind.valueOf(body.kind().toUpperCase(java.util.Locale.ROOT)),
                    body.url(), body.operationRef(), Duration.ofSeconds(body.ttlSeconds()));
            return ResponseEntity.ok(action);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/actions/return")
    public ResponseEntity<?> actionReturn(@RequestBody OpsRequests.ActionReturnBody body,
                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        CustomerAction action = new CustomerAction(body.actionId(),
                ActionKind.valueOf(body.kind().toUpperCase(java.util.Locale.ROOT)),
                body.url(), instant(body.expiresAt()), body.resumptionCode(), body.operationRef());
        boolean ok = ActionOrchestrator.validateReturn(action, body.resumptionCode(), Instant.now());
        return ResponseEntity.ok(Map.of("valid", ok));
    }

    // ---------- Evidence receipts (IN-03) ----------

    @PostMapping("/evidence/receipts")
    public ResponseEntity<?> createReceipt(@RequestBody OpsRequests.ReceiptBody body,
                                           @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        if (options.evidenceReceiptSecret() == null)
            return notImplemented("no receipt secret configured");
        List<EvidenceRecord> records = new ArrayList<>();
        if (body.records() != null) {
            for (OpsRequests.ReceiptRecordBody r : body.records())
                records.add(new EvidenceRecord(r.type(), r.id(), r.data()));
        }
        EvidenceReceipt receipt = EvidenceReceiptService.create(records, options.evidenceReceiptSecret());
        return ResponseEntity.ok(receipt);
    }

    @PostMapping("/evidence/receipts/verify")
    public ResponseEntity<?> verifyReceipt(@RequestBody OpsRequests.ReceiptVerifyBody body,
                                           @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        if (options.evidenceReceiptSecret() == null)
            return notImplemented("no receipt secret configured");
        List<EvidenceRecord> records = new ArrayList<>();
        if (body.records() != null) {
            for (OpsRequests.ReceiptRecordBody r : body.records())
                records.add(new EvidenceRecord(r.type(), r.id(), r.data()));
        }
        EvidenceReceipt receipt = new EvidenceReceipt(body.receiptId(), records,
                body.signature(), body.salt());
        boolean ok = EvidenceReceiptService.verify(receipt, options.evidenceReceiptSecret());
        return ResponseEntity.ok(Map.of("verified", ok));
    }

    // ---------- Conformance check (IN-04) ----------

    @PostMapping("/conformance/check")
    public ResponseEntity<?> conformanceCheck(@RequestBody OpsRequests.ConformanceBody body,
                                              @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        CheckStage stage = CheckStage.valueOf(body.stage().toUpperCase(java.util.Locale.ROOT));
        List<ExpectedDifference> expected = new ArrayList<>();
        if (body.expectedDifferences() != null) {
            for (OpsRequests.ExpectedDiffBody d : body.expectedDifferences())
                expected.add(new ExpectedDifference(d.field(), d.expectedValue(), d.reason()));
        }
        return ResponseEntity.ok(IntentToSettlementCheck.check(stage, body.approvedAmount(),
                body.approvedCurrency(), body.observedAmount(), body.observedCurrency(), expected));
    }

    // ---------- Risk / screening / payee / policy helpers ----------

    @PostMapping("/risk/evaluate")
    public ResponseEntity<?> riskEvaluate(@RequestBody OpsRequests.RiskBody body,
                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        if (options.riskEngine() == null)
            return notImplemented("no risk engine configured");
        List<RiskSignal> signals = new ArrayList<>();
        if (body.signals() != null) {
            for (OpsRequests.RiskSignalBody s : body.signals())
                signals.add(new RiskSignal(s.name(), s.source(), s.value(),
                        Duration.ofSeconds(s.ageSeconds())));
        }
        return ResponseEntity.ok(options.riskEngine().evaluate(body.amountMinor(), signals, body.isHighValue()));
    }

    @PostMapping("/screening/{partyRef}")
    public CompletableFuture<ResponseEntity<?>> screening(@PathVariable String partyRef,
                                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (options.screeningAdapter() == null)
            return CompletableFuture.completedFuture(notImplemented("no screening adapter configured"));
        ScreeningService service = new ScreeningService(options.screeningAdapter());
        return service.screen(partyRef)
                .thenApply(result -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("result", result);
                    m.put("canProceed", ScreeningService.canProceed(partyRef, result));
                    return (ResponseEntity<?>) ResponseEntity.ok(m);
                });
    }

    @PostMapping("/payee/verify")
    public CompletableFuture<ResponseEntity<?>> payeeVerify(@RequestBody OpsRequests.PayeeBody body,
                                                            @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (options.nameEnquiryAdapter() == null)
            return CompletableFuture.completedFuture(notImplemented("no name-enquiry adapter configured"));
        return PayeeVerifier.verify(options.nameEnquiryAdapter(), body.accountNumber(),
                        body.bankCode(), body.expectedName())
                .thenApply(result -> (ResponseEntity<?>) ResponseEntity.ok(result));
    }

    @GetMapping("/policy/rules")
    public ResponseEntity<?> policyRules(@RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        if (options.jurisdiction() == null)
            return notImplemented("no jurisdiction profile configured");
        return ResponseEntity.ok(PolicyEngine.getActiveRules(options.jurisdiction(), Instant.now()));
    }

    // ---------- Mandate / budget / fuse / routing / settlement helpers ----------

    @PostMapping("/mandates/check")
    public ResponseEntity<?> mandateCheck(@RequestBody OpsRequests.MandateCheckBody body,
                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        Mandate mandate = new Mandate(body.mandateId(), body.principalRef(), body.agentRef(),
                body.maxPerPaymentMinor(), body.maxPerPeriodMinor(), body.allowedPayee(),
                body.allowedCategory(), instant(body.expiresAt()), body.deviceId(),
                body.approvalThresholdMinor(), body.revoked());
        MandateRequest request = new MandateRequest(body.mandateId(), body.amountMinor(),
                body.payeeRef(), body.category(), body.deviceId(), Instant.now());
        boolean within = MandateService.isWithinLimits(mandate, request, body.periodTotalMinor());
        boolean approval = MandateService.requiresApproval(mandate, request);
        return ResponseEntity.ok(Map.of("within", within, "approvalRequired", approval));
    }

    @PostMapping("/budget/check")
    public ResponseEntity<?> budgetCheck(@RequestBody OpsRequests.BudgetCheckBody body,
                                         @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        UncertaintyBudget budget = options.budget();
        if (budget == null || budget.getState(body.mandateId()) == null)
            return notImplemented("no budget bound for mandate");
        Mandate mandate = new Mandate(body.mandateId(), "", "", Long.MAX_VALUE, Long.MAX_VALUE,
                null, null, Instant.MAX, null, 0);
        MandateRequest request = new MandateRequest(body.mandateId(), body.amountMinor(),
                "", null, null, Instant.now());
        boolean canProceed = budget.canProceed(mandate, request, body.periodTotalMinor());
        Map<String, Object> m = new HashMap<>();
        m.put("canProceed", canProceed);
        m.put("state", budget.getState(body.mandateId()));
        return ResponseEntity.ok(m);
    }

    @PostMapping("/fuse/check")
    public ResponseEntity<?> fuseCheck(@RequestBody OpsRequests.FuseCheckBody body,
                                       @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        MoneyFlowFuse fuse = options.fuse();
        if (fuse == null)
            return notImplemented("no fuse configured");
        boolean allowed = fuse.canPayout(body.payeeRef(), body.amountMinor(), Instant.now());
        return ResponseEntity.ok(Map.of("allowed", allowed, "state", fuse.state().name()));
    }

    @PostMapping("/routing/select")
    public ResponseEntity<?> routingSelect(@RequestBody OpsRequests.RoutingBody body,
                                           @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        List<RoutingCandidate> candidates = new ArrayList<>();
        if (body.candidates() != null) {
            for (OpsRequests.RoutingCandidateBody c : body.candidates())
                candidates.add(new RoutingCandidate(c.providerId(), c.eligible(), c.costMinor(),
                        c.successRate(), c.healthy()));
        }
        RouteDecision decision = RoutingPolicy.selectProvider(candidates);
        return decision == null
                ? ResponseEntity.unprocessableEntity().body(Map.of("error", "no eligible provider"))
                : ResponseEntity.ok(decision);
    }

    @PostMapping("/settlement/check")
    public ResponseEntity<?> settlementCheck(@RequestBody OpsRequests.SettlementBody body,
                                             @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        if (options.finalityProfile() == null)
            return notImplemented("no finality profile configured");
        SettlementStage stage = SettlementStage.valueOf(body.stage().toUpperCase(java.util.Locale.ROOT));
        boolean mayRelease = FinalityModel.mayRelease(options.finalityProfile(), stage,
                body.amountMinor(), body.riskLimitMinor());
        boolean canReverse = FinalityModel.canReverse(options.finalityProfile(), stage,
                instant(body.settledAt()), Instant.now());
        return ResponseEntity.ok(Map.of("mayRelease", mayRelease, "canReverse", canReverse));
    }

    // ---------- Auth helpers (PV-27/28/30) ----------

    @PostMapping("/auth/challenge")
    public ResponseEntity<?> authChallenge(@RequestBody OpsRequests.AuthChallengeBody body,
                                           @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        AuthorizationBinding binding = new AuthorizationBinding(body.amountMinor(), body.currency(),
                body.payeeRef(), body.merchantRef(), body.operationRef());
        return ResponseEntity.ok(TransactionAuthorization.createChallenge(binding,
                Duration.ofSeconds(body.ttlSeconds()), Instant.now()));
    }

    @PostMapping("/auth/verify")
    public ResponseEntity<?> authVerify(@RequestBody OpsRequests.AuthVerifyBody body,
                                        @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        AuthorizationBinding binding = new AuthorizationBinding(body.amountMinor(), body.currency(),
                body.payeeRef(), body.merchantRef(), body.operationRef());
        AuthorizationApproval approval = new AuthorizationApproval(body.approvalId(), body.digest(),
                body.nonce(), instant(body.approvedAt()), instant(body.expiresAt()), body.used());
        boolean ok = TransactionAuthorization.verifyBeforeExecution(approval, binding, Instant.now());
        return ResponseEntity.ok(Map.of("verified", ok));
    }

    @PostMapping("/auth/stepup")
    public CompletableFuture<ResponseEntity<?>> stepUp(@RequestBody OpsRequests.StepUpBody body,
                                                       @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        if (options.identityProvider() == null)
            return CompletableFuture.completedFuture(notImplemented("no identity provider configured"));
        boolean required = StepUpPolicy.requiresStepUp(body.amountMinor(), body.isSensitiveOperation());
        if (!required)
            return CompletableFuture.completedFuture(ResponseEntity.ok(
                    Map.of("required", false, "success", true)));
        return StepUpPolicy.orchestrateStepUp(options.identityProvider(), body.userRef(),
                        body.amountMinor(), body.isSensitiveOperation())
                .thenApply(result -> (ResponseEntity<?>) ResponseEntity.ok(
                        Map.of("required", true, "result", result)));
    }

    // ---------- Reconciliation (PV-18) ----------

    @PostMapping(value = "/recon/import", consumes = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<?> reconImport(@RequestBody String xml,
                                         @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        List<SettlementRecord> records;
        try {
            records = Camt053Importer.importXml(xml);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
        Map<String, Object> m = new HashMap<>();
        m.put("imported", records.size());
        m.put("records", records);
        return ResponseEntity.ok(m);
    }

    @PostMapping("/recon/match")
    public ResponseEntity<?> reconMatch(@RequestBody OpsRequests.ReconMatchBody body,
                                        @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return unauthorized();
        List<SettlementRecord> external = new ArrayList<>();
        if (body.external() != null) {
            for (OpsRequests.ReconExternalBody r : body.external())
                external.add(new SettlementRecord(r.reference(), r.amountMinor(), r.currency(),
                        LocalDate.parse(r.date()), r.source()));
        }
        List<ReconciliationMatcher.InternalRecord> internal = new ArrayList<>();
        if (body.internal() != null) {
            for (OpsRequests.ReconInternalBody r : body.internal())
                internal.add(new ReconciliationMatcher.InternalRecord(r.reference(), r.amountMinor(),
                        r.currency(), LocalDate.parse(r.date())));
        }
        List<ReconBreak> breaks = ReconciliationMatcher.match(external, internal);
        Map<String, Object> m = new HashMap<>();
        m.put("breaks", breaks.size());
        m.put("items", breaks);
        return ResponseEntity.ok(m);
    }

    @PostMapping("/recon/breaks")
    public CompletableFuture<ResponseEntity<?>> recordReconBreak(@RequestBody OpsRequests.ReconBreakBody body,
                                                                 @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(unauthorized());
        ReconBreak b = new ReconBreak(body.classification(), body.owner(), 0, body.reference(),
                body.amountMinor(), body.currency(), body.evidence());
        return recon.recordBreak(tenant(), null, b)
                .thenApply(breakId -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("breakId", breakId)));
    }
}
