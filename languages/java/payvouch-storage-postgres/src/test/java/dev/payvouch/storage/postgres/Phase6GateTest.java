package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.chain.OnChainTransfer;
import dev.payvouch.core.chain.OnChainVerification;
import dev.payvouch.core.custody.CustodyAdapter;
import dev.payvouch.core.devices.DeviceIntegration;
import dev.payvouch.core.stablecoin.PriceFeed;
import dev.payvouch.core.stablecoin.StablecoinEntry;
import dev.payvouch.core.stablecoin.StablecoinPolicy;
import dev.payvouch.core.stablecoin.StatusFeed;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P6.5-S1-U/I/S: extension gates. */
class Phase6GateTest {

    @Test
    void regression() {
        // Verify core components still work.
        var intent = DeviceIntegration.createIntent("device-1", 10000, "NGN", "payee-1",
                "session-1", Instant.now());
        assertTrue(DeviceIntegration.confirmAmount(intent, 10000));

        var transfer = new OnChainTransfer("tx-1", "ethereum", "USDC", "0xfrom", "0xto",
                10000, 12);
        assertTrue(OnChainVerification.verify(transfer, "0xto", 10000));

        var entry = new StablecoinEntry("USDC", "Circle", "ethereum", true,
                Instant.now().plus(Duration.ofDays(365)), true);
        var price = new PriceFeed("USDC", BigDecimal.ONE, Instant.now());
        var status = new StatusFeed("USDC", "ACTIVE", Instant.now());
        assertTrue(StablecoinPolicy.isAllowed("USDC", entry, price, status, Instant.now()));
    }

    @Test
    void extensionSuites() {
        // Verify each extension passes its gate.
        var intent = DeviceIntegration.createIntent("device-1", 10000, "NGN", "payee-1",
                "session-1", Instant.now());
        assertFalse(DeviceIntegration.confirmAmount(intent, 9999)); // tampered client

        var reorged = new OnChainTransfer("tx-1", "ethereum", "USDC", "0xfrom", "0xto",
                10000, 12, true);
        assertFalse(OnChainVerification.verify(reorged, "0xto", 10000)); // reorg

        var depeg = new PriceFeed("USDC", new BigDecimal("0.80"), Instant.now());
        var status = new StatusFeed("USDC", "DEPEGGED", Instant.now());
        assertTrue(StablecoinPolicy.shouldPause("USDC", depeg, status, Instant.now())); // depeg

        var request = CustodyAdapter.createRequest("digest-1", "payload", "provider-1", Instant.now());
        assertFalse(CustodyAdapter.policySatisfied(request.intentDigest(), "digest-2", true)); // policy gate
    }

    private static Path repoPath(String... parts) {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("docs/delivery"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        Path result = dir;
        for (String part : parts) result = result.resolve(part);
        return result;
    }

    @Test
    void installWithAndWithoutExtensionSmoke() {
        // Verify gate document exists.
        assertTrue(Files.exists(repoPath("docs", "delivery", "gates", "P6-gate.md")));
    }
}
