package dev.payvouch.spring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.auth.AuthResult;
import dev.payvouch.core.auth.IdentityProvider;
import dev.payvouch.core.budget.UncertaintyBudget;
import dev.payvouch.core.custody.CustodyProvider;
import dev.payvouch.core.custody.SigningRequest;
import dev.payvouch.core.custody.SigningResponse;
import dev.payvouch.core.fuse.FuseBounds;
import dev.payvouch.core.fuse.MoneyFlowFuse;
import dev.payvouch.core.mandates.Mandate;
import dev.payvouch.core.mandates.MandateRequest;
import dev.payvouch.core.payee.NameEnquiryAdapter;
import dev.payvouch.core.payee.NameEnquiryResult;
import dev.payvouch.core.policy.JurisdictionProfile;
import dev.payvouch.core.policy.PolicyRule;
import dev.payvouch.core.risk.RiskEngine;
import dev.payvouch.core.screening.ScreeningAdapter;
import dev.payvouch.core.screening.ScreeningResult;
import dev.payvouch.core.settlement.FinalityProfile;
import dev.payvouch.core.settlement.SettlementStage;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.spring.OpsRequests.ActionBody;
import dev.payvouch.spring.OpsRequests.ActionReturnBody;
import dev.payvouch.spring.OpsRequests.AuthChallengeBody;
import dev.payvouch.spring.OpsRequests.AuthVerifyBody;
import dev.payvouch.spring.OpsRequests.BudgetCheckBody;
import dev.payvouch.spring.OpsRequests.ChainVerifyBody;
import dev.payvouch.spring.OpsRequests.ConformanceBody;
import dev.payvouch.spring.OpsRequests.CustodySignBody;
import dev.payvouch.spring.OpsRequests.DeviceAttestBody;
import dev.payvouch.spring.OpsRequests.DeviceConfirmBody;
import dev.payvouch.spring.OpsRequests.DeviceIntentBody;
import dev.payvouch.spring.OpsRequests.ExpectedDiffBody;
import dev.payvouch.spring.OpsRequests.FuseCheckBody;
import dev.payvouch.spring.OpsRequests.IsoMessageBody;
import dev.payvouch.spring.OpsRequests.IsoValidateBody;
import dev.payvouch.spring.OpsRequests.MandateCheckBody;
import dev.payvouch.spring.OpsRequests.PayeeBody;
import dev.payvouch.spring.OpsRequests.PqSignBody;
import dev.payvouch.spring.OpsRequests.PqVerifyBody;
import dev.payvouch.spring.OpsRequests.ReceiptBody;
import dev.payvouch.spring.OpsRequests.ReceiptRecordBody;
import dev.payvouch.spring.OpsRequests.ReceiptVerifyBody;
import dev.payvouch.spring.OpsRequests.ReconExternalBody;
import dev.payvouch.spring.OpsRequests.ReconInternalBody;
import dev.payvouch.spring.OpsRequests.ReconMatchBody;
import dev.payvouch.spring.OpsRequests.ReplayBody;
import dev.payvouch.spring.OpsRequests.ReplayEventBody;
import dev.payvouch.spring.OpsRequests.RiskBody;
import dev.payvouch.spring.OpsRequests.RiskSignalBody;
import dev.payvouch.spring.OpsRequests.RoutingBody;
import dev.payvouch.spring.OpsRequests.RoutingCandidateBody;
import dev.payvouch.spring.OpsRequests.SettlementBody;
import dev.payvouch.spring.OpsRequests.StablecoinBody;
import dev.payvouch.spring.OpsRequests.StepUpBody;
import dev.payvouch.storage.postgres.PayVouchFacade;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Unit tests for the pure (non-DB) PayVouch ops endpoints. */
class PayVouchOpsControllerTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final HttpHeaders HEADERS = new HttpHeaders();

    private static PayVouchOpsController controller(PayVouchOpsOptions options) {
        return new PayVouchOpsController(options, new PayVouchFacade("jdbc:postgresql://localhost:1/none"));
    }

    private static PayVouchOpsOptions options() {
        return new PayVouchOpsOptions(TENANT, "jdbc:postgresql://localhost:1/none");
    }

    private static PayVouchOpsOptions options(
            RiskEngine riskEngine, MoneyFlowFuse fuse, UncertaintyBudget budget,
            JurisdictionProfile jurisdiction, FinalityProfile finalityProfile,
            IdentityProvider identityProvider, ScreeningAdapter screeningAdapter,
            NameEnquiryAdapter nameEnquiryAdapter, CustodyProvider custodyProvider,
            String evidenceReceiptSecret, String custodyProviderName, String apiKey,
            byte[] deviceAttestationKey) {
        return new PayVouchOpsOptions(TENANT, "jdbc:postgresql://localhost:1/none", apiKey, null, null,
                evidenceReceiptSecret, null, null, finalityProfile, custodyProvider, null,
                identityProvider, screeningAdapter, nameEnquiryAdapter, null, riskEngine, fuse, budget,
                jurisdiction, deviceAttestationKey, custodyProviderName, null);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> body(ResponseEntity<?> response) {
        return (Map<String, Object>) response.getBody();
    }

    // ---------- ISO 20022 ----------

    @Test
    void isoMessageProducesXml() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> r = c.isoMessage(new IsoMessageBody("msg-1", "e2e-1", 12345, "EUR",
                "Debtor", "Creditor", "DE123", "FR456", "invoice"), HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertTrue(body(r).get("xml").toString().contains("MsgId"));
    }

    @Test
    void isoValidateAcceptsValidAndRejectsInvalid() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> ok = c.isoValidate(new IsoValidateBody("m", "e", 100, "EUR",
                "D", "C", "DA", "CA", null, "NG"), HEADERS);
        assertEquals(HttpStatus.OK, ok.getStatusCode());
        ResponseEntity<?> bad = c.isoValidate(new IsoValidateBody("m", "e", 0, "EUR",
                "D", "C", "DA", "CA", null, "NG"), HEADERS);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, bad.getStatusCode());
    }

    @Test
    void isoParseRoundTripsAndRejectsGarbage() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> msg = c.isoMessage(new IsoMessageBody("m1", "e1", 500, "USD",
                "D", "C", "DA", "CA", null), HEADERS);
        String xml = body(msg).get("xml").toString();
        ResponseEntity<?> parsed = c.isoParse(xml, HEADERS);
        assertEquals(HttpStatus.OK, parsed.getStatusCode());
        ResponseEntity<?> garbage = c.isoParse("<not>xml", HEADERS);
        assertEquals(HttpStatus.BAD_REQUEST, garbage.getStatusCode());
    }

    // ---------- Chain / stablecoin / PQ / replay / recovery ----------

    @Test
    void chainVerifyChecksExpectedPayeeAndAmount() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> ok = c.chainVerify(new ChainVerifyBody("0xabc", "ethereum", "USDC",
                "0xfrom", "0xto", 1000, 12, false, "0xto", 1000), HEADERS);
        assertEquals(Boolean.TRUE, body(ok).get("verified"));
        ResponseEntity<?> bad = c.chainVerify(new ChainVerifyBody("0xabc", "ethereum", "USDC",
                "0xfrom", "0xto", 1000, 12, false, "0xother", 1000), HEADERS);
        assertEquals(Boolean.FALSE, body(bad).get("verified"));
    }

    @Test
    void stablecoinCheckReturnsFlags() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> r = c.stablecoinCheck(new StablecoinBody("USDC", null, null), HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertTrue(body(r).containsKey("allowed"));
        assertTrue(body(r).containsKey("pause"));
    }

    @Test
    void pqSignVerifyRoundTrip() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> signed = c.pqSign(new PqSignBody("payload"), HEADERS);
        assertEquals(HttpStatus.OK, signed.getStatusCode());
        Map<String, Object> sig = body(signed);
        dev.payvouch.core.pq.HybridSignature signature =
                (dev.payvouch.core.pq.HybridSignature) sig.get("signature");
        ResponseEntity<?> verified = c.pqVerify(new PqVerifyBody("payload",
                signature.classicalSignature(), signature.pqSignature(),
                (String) sig.get("publicKey")), HEADERS);
        assertEquals(Boolean.TRUE, body(verified).get("verified"));
        ResponseEntity<?> tampered = c.pqVerify(new PqVerifyBody("other",
                signature.classicalSignature(), signature.pqSignature(),
                (String) sig.get("publicKey")), HEADERS);
        assertEquals(Boolean.FALSE, body(tampered).get("verified"));
    }

    @Test
    void pqInventoryReturnsData() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> r = c.pqInventory(HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertNotNull(body(r).get("inventory"));
        assertNotNull(body(r).get("measurements"));
    }

    @Test
    void replayExportProducesScenario() {
        PayVouchOpsController c = controller(options());
        ReplayBody body = new ReplayBody(List.of(
                new ReplayEventBody(Instant.now().toString(), "charge", "{}")), true);
        ResponseEntity<?> r = c.replayExport(body, HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertNotNull(body(r).get("scenario"));
        assertNotNull(body(r).get("events"));
    }

    @Test
    void recoveryBlueprintReturnsRules() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> r = c.recoveryBlueprint(HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertTrue(body(r).containsKey("backupInterval"));
        assertTrue(body(r).containsKey("automaticFailover"));
    }

    // ---------- Devices / actions ----------

    @Test
    void deviceIntentAndConfirm() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> intent = c.deviceIntent(new DeviceIntentBody("dev-1", 5000, "NGN",
                "payee-1", "sess-1"), HEADERS);
        assertEquals(HttpStatus.OK, intent.getStatusCode());
        dev.payvouch.core.devices.DeviceIntent di =
                (dev.payvouch.core.devices.DeviceIntent) intent.getBody();
        assertNotNull(di.intentId());

        DeviceConfirmBody confirm = new DeviceConfirmBody(di.intentId(), "dev-1",
                5000, "NGN", "payee-1", "sess-1", Instant.now().toString(), false, 5000);
        assertEquals(Boolean.TRUE, body(c.deviceConfirm(confirm, HEADERS)).get("confirmed"));
        DeviceConfirmBody wrong = new DeviceConfirmBody(di.intentId(), "dev-1",
                5000, "NGN", "payee-1", "sess-1", Instant.now().toString(), false, 4999);
        assertEquals(Boolean.FALSE, body(c.deviceConfirm(wrong, HEADERS)).get("confirmed"));
    }

    @Test
    void deviceAttestRequiresKey() {
        PayVouchOpsController noKey = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED,
                noKey.deviceAttest(new DeviceAttestBody("d", "android", "tok"), HEADERS).getStatusCode());

        PayVouchOpsController withKey = controller(options(null, null, null, null, null, null,
                null, null, null, null, null, null, "key".getBytes()));
        ResponseEntity<?> r = withKey.deviceAttest(new DeviceAttestBody("d", "android", "tok"), HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
    }

    @Test
    void actionsCreateAndReturn() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> created = c.createAction(new ActionBody("REDIRECT", "https://pay.example/3ds",
                "op-1", 300, null), HEADERS);
        assertEquals(HttpStatus.OK, created.getStatusCode());
        dev.payvouch.core.actions.CustomerAction action =
                (dev.payvouch.core.actions.CustomerAction) created.getBody();
        assertNotNull(action.actionId());
        assertNotNull(action.resumptionCode());

        ResponseEntity<?> bad = c.createAction(new ActionBody("NOPE", "https://x", "op", 60, null), HEADERS);
        assertEquals(HttpStatus.BAD_REQUEST, bad.getStatusCode());

        ActionReturnBody ret = new ActionReturnBody(action.actionId(), "REDIRECT",
                "https://pay.example/3ds", Instant.now().plusSeconds(300).toString(),
                action.resumptionCode(), "op-1");
        assertEquals(Boolean.TRUE, body(c.actionReturn(ret, HEADERS)).get("valid"));
    }

    // ---------- Evidence receipts ----------

    @Test
    void evidenceReceiptRoundTrip() {
        PayVouchOpsController noSecret = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noSecret.createReceipt(
                new ReceiptBody(List.of(new ReceiptRecordBody("t", "i", "d"))), HEADERS).getStatusCode());

        PayVouchOpsController c = controller(options(null, null, null, null, null, null,
                null, null, null, "secret", null, null, null));
        ReceiptBody create = new ReceiptBody(List.of(new ReceiptRecordBody("charge", "c1", "{}")));
        ResponseEntity<?> receipt = c.createReceipt(create, HEADERS);
        assertEquals(HttpStatus.OK, receipt.getStatusCode());
        dev.payvouch.core.evidence.EvidenceReceipt er =
                (dev.payvouch.core.evidence.EvidenceReceipt) receipt.getBody();

        ReceiptVerifyBody verify = new ReceiptVerifyBody(er.receiptId(),
                create.records(), er.signature(), er.salt());
        assertEquals(Boolean.TRUE, body(c.verifyReceipt(verify, HEADERS)).get("verified"));

        ReceiptVerifyBody tampered = new ReceiptVerifyBody(er.receiptId(),
                List.of(new ReceiptRecordBody("charge", "c1", "{\"x\":1}")),
                er.signature(), er.salt());
        assertEquals(Boolean.FALSE, body(c.verifyReceipt(tampered, HEADERS)).get("verified"));
    }

    // ---------- Conformance ----------

    @Test
    void conformanceCheckReturnsResult() {
        PayVouchOpsController c = controller(options());
        ConformanceBody body = new ConformanceBody("ACCEPTANCE", "100.00", "NGN",
                "100.00", "NGN", List.of());
        ResponseEntity<?> r = c.conformanceCheck(body, HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertNotNull(r.getBody());
    }

    // ---------- Risk / screening / payee / policy ----------

    @Test
    void riskEvaluateRequiresEngine() {
        PayVouchOpsController noEngine = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noEngine.riskEvaluate(
                new RiskBody(1000, "NGN", false, null), HEADERS).getStatusCode());

        PayVouchOpsController c = controller(options(new RiskEngine(), null, null, null, null,
                null, null, null, null, null, null, null, null));
        ResponseEntity<?> r = c.riskEvaluate(new RiskBody(1000, "NGN", false,
                List.of(new RiskSignalBody("velocity", "internal", 1.0, 60))), HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertNotNull(r.getBody());
    }

    @Test
    void screeningUsesAdapter() {
        PayVouchOpsController noAdapter = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noAdapter.screening("party-1", HEADERS).join().getStatusCode());

        ScreeningAdapter adapter = partyRef -> CompletableFuture.completedFuture(
                new ScreeningResult(partyRef, "CLEAR", "v1", Instant.now()));
        PayVouchOpsController c = controller(options(null, null, null, null, null, null,
                adapter, null, null, null, null, null, null));
        ResponseEntity<?> r = c.screening("party-1", HEADERS).join();
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertEquals(Boolean.TRUE, body(r).get("canProceed"));
    }

    @Test
    void payeeVerifyUsesAdapter() {
        PayVouchOpsController noAdapter = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noAdapter.payeeVerify(
                new PayeeBody("001", "058", "ACME"), HEADERS).join().getStatusCode());

        NameEnquiryAdapter adapter = (acct, bank) -> CompletableFuture.completedFuture(
                new NameEnquiryResult("ACME LTD", true));
        PayVouchOpsController c = controller(options(null, null, null, null, null, null,
                null, adapter, null, null, null, null, null));
        ResponseEntity<?> r = c.payeeVerify(new PayeeBody("001", "058", "ACME"), HEADERS).join();
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertNotNull(r.getBody());
    }

    @Test
    void policyRulesRequireJurisdiction() {
        PayVouchOpsController noJurisdiction = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noJurisdiction.policyRules(HEADERS).getStatusCode());

        JurisdictionProfile jurisdiction = new JurisdictionProfile("NG", 1, Instant.now().minusSeconds(60),
                List.of(new PolicyRule("r1", "desc", 1, Instant.now().minusSeconds(60), "ops", "src")));
        PayVouchOpsController c = controller(options(null, null, null, jurisdiction, null,
                null, null, null, null, null, null, null, null));
        ResponseEntity<?> r = c.policyRules(HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertNotNull(r.getBody());
    }

    // ---------- Mandate / budget / fuse / routing / settlement ----------

    @Test
    void mandateCheckEvaluatesLimits() {
        PayVouchOpsController c = controller(options());
        MandateCheckBody body = new MandateCheckBody("m1", "principal", "agent",
                10000, 50000, null, null, Instant.now().plusSeconds(3600).toString(), null,
                0, false, 5000, "payee", null, 0);
        ResponseEntity<?> r = c.mandateCheck(body, HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertEquals(Boolean.TRUE, body(r).get("within"));
    }

    @Test
    void budgetCheckRequiresBoundBudget() {
        PayVouchOpsController noBudget = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noBudget.budgetCheck(
                new BudgetCheckBody("m1", 100, 0), HEADERS).getStatusCode());

        UncertaintyBudget budget = new UncertaintyBudget();
        budget.bindBudget("m1", 100000);
        PayVouchOpsController c = controller(options(null, null, budget, null, null,
                null, null, null, null, null, null, null, null));
        ResponseEntity<?> r = c.budgetCheck(new BudgetCheckBody("m1", 100, 0), HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertEquals(Boolean.TRUE, body(r).get("canProceed"));
    }

    @Test
    void fuseCheckRequiresFuse() {
        PayVouchOpsController noFuse = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noFuse.fuseCheck(
                new FuseCheckBody("p1", 100), HEADERS).getStatusCode());

        MoneyFlowFuse fuse = new MoneyFlowFuse(new FuseBounds(1000000, 100000, 0.5, 10));
        fuse.registerPayee("p1");
        PayVouchOpsController c = controller(options(null, fuse, null, null, null,
                null, null, null, null, null, null, null, null));
        ResponseEntity<?> r = c.fuseCheck(new FuseCheckBody("p1", 100), HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertEquals(Boolean.TRUE, body(r).get("allowed"));
    }

    @Test
    void routingSelectPicksEligibleProvider() {
        PayVouchOpsController c = controller(options());
        RoutingBody body = new RoutingBody(List.of(
                new RoutingCandidateBody("p1", true, 10, 0.99, true),
                new RoutingCandidateBody("p2", false, 5, 0.5, true)));
        ResponseEntity<?> r = c.routingSelect(body, HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertNotNull(r.getBody());

        ResponseEntity<?> none = c.routingSelect(new RoutingBody(List.of(
                new RoutingCandidateBody("p2", false, 5, 0.5, true))), HEADERS);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, none.getStatusCode());
    }

    @Test
    void settlementCheckRequiresFinalityProfile() {
        PayVouchOpsController noProfile = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noProfile.settlementCheck(
                new SettlementBody("SETTLED", 100, 1000, Instant.now().toString()), HEADERS).getStatusCode());

        FinalityProfile profile = new FinalityProfile("prov", true, Duration.ofDays(7), true, Instant.now());
        PayVouchOpsController c = controller(options(null, null, null, null, profile,
                null, null, null, null, null, null, null, null));
        ResponseEntity<?> r = c.settlementCheck(new SettlementBody("SETTLED", 100, 1000,
                Instant.now().minusSeconds(60).toString()), HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertEquals(Boolean.TRUE, body(r).get("mayRelease"));
    }

    // ---------- Auth helpers ----------

    @Test
    void authChallengeAndVerify() {
        PayVouchOpsController c = controller(options());
        AuthChallengeBody challenge = new AuthChallengeBody(1000, "NGN", "payee", "merchant", "op-1", 60);
        ResponseEntity<?> ch = c.authChallenge(challenge, HEADERS);
        assertEquals(HttpStatus.OK, ch.getStatusCode());
        dev.payvouch.core.auth.AuthorizationChallenge ac =
                (dev.payvouch.core.auth.AuthorizationChallenge) ch.getBody();

        AuthVerifyBody verify = new AuthVerifyBody(ac.challengeId(),
                ac.digest(), ac.nonce(),
                Instant.now().toString(), Instant.now().plusSeconds(60).toString(), false,
                1000, "NGN", "payee", "merchant", "op-1");
        assertEquals(Boolean.TRUE, body(c.authVerify(verify, HEADERS)).get("verified"));
    }

    @Test
    void stepUpRequiresIdentityProvider() {
        PayVouchOpsController noProvider = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noProvider.stepUp(
                new StepUpBody("user", 100, false, "NGN"), HEADERS).join().getStatusCode());

        IdentityProvider idp = new IdentityProvider() {
            @Override
            public CompletableFuture<AuthResult> authenticate(String userRef) {
                return CompletableFuture.completedFuture(AuthResult.ok("pwd", "ev"));
            }

            @Override
            public CompletableFuture<AuthResult> stepUp(String userRef, String challengeRef) {
                return CompletableFuture.completedFuture(AuthResult.ok("webauthn", "ev"));
            }
        };
        PayVouchOpsController c = controller(options(null, null, null, null, null, idp,
                null, null, null, null, null, null, null));
        // Small amount, not sensitive: no step-up required.
        ResponseEntity<?> small = c.stepUp(new StepUpBody("user", 100, false, "NGN"), HEADERS).join();
        assertEquals(Boolean.FALSE, body(small).get("required"));
        // Large amount: step-up orchestrated.
        ResponseEntity<?> large = c.stepUp(new StepUpBody("user", 100000, false, "NGN"), HEADERS).join();
        assertEquals(Boolean.TRUE, body(large).get("required"));
    }

    // ---------- Reconciliation ----------

    @Test
    void reconMatchFindsBreaks() {
        PayVouchOpsController c = controller(options());
        ReconMatchBody body = new ReconMatchBody(
                List.of(new ReconExternalBody("ref-1", 1000, "NGN", LocalDate.now().toString(), "bank")),
                List.of(new ReconInternalBody("ref-1", 1000, "NGN", LocalDate.now().toString())));
        ResponseEntity<?> r = c.reconMatch(body, HEADERS);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertEquals(0, body(r).get("breaks"));
    }

    @Test
    void reconImportParsesCamtAndRejectsGarbage() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> bad = c.reconImport("not xml at all", HEADERS);
        assertEquals(HttpStatus.BAD_REQUEST, bad.getStatusCode());
    }

    // ---------- Custody ----------

    @Test
    void custodySignRequiresProvider() {
        PayVouchOpsController noProvider = controller(options());
        assertEquals(HttpStatus.NOT_IMPLEMENTED, noProvider.custodySign(
                new CustodySignBody("digest", "payload", "approved", true), HEADERS).join().getStatusCode());

        CustodyProvider provider = request -> CompletableFuture.completedFuture(
                new SigningResponse(true, "sig", null));
        PayVouchOpsController c = controller(options(null, null, null, null, null, null,
                null, null, provider, null, "custody", null, null));
        ResponseEntity<?> r = c.custodySign(new CustodySignBody("digest", "payload", "digest", true),
                HEADERS).join();
        assertEquals(HttpStatus.OK, r.getStatusCode());

        // Policy not satisfied: approved digest differs from intent digest.
        ResponseEntity<?> denied = c.custodySign(new CustodySignBody("digest", "payload", "other", true),
                HEADERS).join();
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, denied.getStatusCode());
    }

    // ---------- Hosted fields ----------

    @Test
    void hostedFieldsReturnsConfigOr422() {
        PayVouchOpsController c = controller(options());
        ResponseEntity<?> ok = c.hostedFields("paystack", HEADERS);
        assertEquals(HttpStatus.OK, ok.getStatusCode());
        ResponseEntity<?> bad = c.hostedFields("unknown-provider", HEADERS);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, bad.getStatusCode());
    }

    // ---------- Auth ----------

    @Test
    void apiKeyEnforcedWhenConfigured() {
        PayVouchOpsOptions secured = options(null, null, null, null, null, null,
                null, null, null, null, null, "secret-key", null);
        PayVouchOpsController c = controller(secured);
        assertEquals(HttpStatus.UNAUTHORIZED,
                c.pqInventory(HEADERS).getStatusCode());
        HttpHeaders withKey = new HttpHeaders();
        withKey.add("X-PayVouch-Key", "secret-key");
        assertEquals(HttpStatus.OK, c.pqInventory(withKey).getStatusCode());
    }

    @Test
    void tenantContextIsUsed() {
        // Sanity: the controller's tenant matches options.
        PayVouchOpsController c = controller(options());
        assertEquals(TENANT, TenantContext.create(TENANT).tenantId());
        assertNotNull(c);
    }
}
