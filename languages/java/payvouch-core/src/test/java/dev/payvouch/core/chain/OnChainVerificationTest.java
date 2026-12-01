package dev.payvouch.core.chain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** T-P6.2-S1-U/I/S: on-chain verification and finality (ported from dotnet OnChainVerificationTests). */
class OnChainVerificationTest {

    @Test
    void policy() {
        OnChainTransfer transfer = new OnChainTransfer(
                "tx-1", "ethereum", "USDC", "0xfrom", "0xto", 10000, 12);
        assertTrue(OnChainVerification.verify(transfer, "0xto", 10000));

        assertFalse(OnChainVerification.verify(transfer, "0xother", 10000));
        assertFalse(OnChainVerification.verify(transfer, "0xto", 9999));

        OnChainTransfer lowConf = new OnChainTransfer(
                "tx-1", "ethereum", "USDC", "0xfrom", "0xto", 10000, 5);
        assertFalse(OnChainVerification.verify(lowConf, "0xto", 10000));
    }

    @Test
    void reorgAndLookAlikeToken() {
        OnChainTransfer reorged = new OnChainTransfer(
                "tx-1", "ethereum", "USDC", "0xfrom", "0xto", 10000, 12, true);
        assertFalse(OnChainVerification.verify(reorged, "0xto", 10000));

        OnChainTransfer fake = new OnChainTransfer(
                "tx-1", "ethereum", "FAKE", "0xfrom", "0xto", 10000, 12);
        assertFalse(OnChainVerification.verify(fake, "0xto", 10000));
    }

    @Test
    void verifyOneTransferSmoke() {
        OnChainTransfer transfer = new OnChainTransfer(
                "tx-1", "polygon", "USDC", "0xfrom", "0xto", 10000, 128);
        assertTrue(OnChainVerification.verify(transfer, "0xto", 10000));
    }
}
