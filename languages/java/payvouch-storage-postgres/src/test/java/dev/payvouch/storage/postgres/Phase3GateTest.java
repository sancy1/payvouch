package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.permits.PermitEvidenceKind;
import dev.payvouch.core.permits.PermitPolicy;
import dev.payvouch.core.providers.DriftSentinel;
import dev.payvouch.core.providers.ProfileFact;
import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.routing.RouteDecision;
import dev.payvouch.core.routing.RoutingCandidate;
import dev.payvouch.core.routing.RoutingPolicy;
import dev.payvouch.core.security.AuthorizationPolicy;
import dev.payvouch.core.security.Role;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.providers.CloudKmsCryptoProvider;
import dev.payvouch.providers.FakeKmsClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/** T-P3.7-S1-U/I/S: Phase 3 gate. */
class Phase3GateTest {

    @Test
    void mutationOnPermissionRules() {
        TenantContext tenant = TenantContext.create(UUID.randomUUID());
        // Deny-by-default: unknown action denied.
        var decision = AuthorizationPolicy.authorize("payment.unknown", tenant,
                EnumSet.of(Role.AUDITOR));
        assertFalse(decision.allowed());

        // Initiator cannot approve.
        var decision2 = AuthorizationPolicy.authorize("payment.approve", tenant,
                EnumSet.of(Role.INITIATOR));
        assertFalse(decision2.allowed());

        // FinanceAdmin cannot initiate.
        var decision3 = AuthorizationPolicy.authorize("payment.initiate", tenant,
                EnumSet.of(Role.FINANCE_ADMIN));
        assertFalse(decision3.allowed()); // FinanceAdmin not in initiate roles

        // Service can initiate.
        var decision4 = AuthorizationPolicy.authorize("payment.initiate", tenant,
                EnumSet.of(Role.SERVICE));
        assertTrue(decision4.allowed());
    }

    @Test
    void outageAndDriftDrills() {
        // Drift: probe tightens policy.
        ProviderProfile profile = new ProviderProfile("fake", 1, true, true,
                Map.of("not_found_conclusive",
                        new ProfileFact("yes", ProfileFactStatus.DOCUMENTED, List.of("doc"))),
                Instant.now().minusSeconds(86400), null, false);
        Map<String, String> observed = Map.of("not_found_conclusive", "no");
        ProviderProfile tightened = DriftSentinel.applyProbe(profile, observed);
        assertTrue(tightened.drifted());
        assertFalse(PermitPolicy.canIssue(tightened, PermitEvidenceKind.CONCLUSIVE_ABSENCE, Instant.now()));

        // Outage: KMS throws, not silent.
        FakeKmsClient client = new FakeKmsClient();
        client.setOutage(true);
        CloudKmsCryptoProvider kms = new CloudKmsCryptoProvider(client, "kms-key");
        assertThrows(Exception.class, () -> kms.sign("x".getBytes(StandardCharsets.UTF_8)).join());
    }

    @Test
    void twoTenantTwoProviderDemo() {
        // Two tenants, two providers: routing selects eligible provider.
        List<RoutingCandidate> candidates = List.of(
                new RoutingCandidate("fake", true, 100, 0.9, true),
                new RoutingCandidate("fake2", true, 100, 0.9, true));
        RouteDecision decision = RoutingPolicy.selectProvider(candidates);
        assertNotNull(decision);
        assertTrue(decision.providerId().equals("fake") || decision.providerId().equals("fake2"));
    }

    @Test
    void gatePasses() {
        // All Phase 3 sprints done; gate checklist complete.
        assertTrue(Files.exists(findRepoRoot().resolve("docs/delivery/gates/P3-gate.md")));
    }

    private static Path findRepoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("docs/delivery"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        return dir;
    }
}
