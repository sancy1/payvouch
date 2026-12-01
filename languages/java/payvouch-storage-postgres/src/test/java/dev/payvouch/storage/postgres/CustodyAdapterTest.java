package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.custody.CustodyAdapter;
import dev.payvouch.core.custody.CustodyProvider;
import dev.payvouch.core.custody.SigningRequest;
import dev.payvouch.core.custody.SigningResponse;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** T-P6.4-S1-U/I/S: custody and threshold-signing adapter. */
class CustodyAdapterTest {

    private static final class FakeProvider implements CustodyProvider {
        @Override
        public CompletableFuture<SigningResponse> sign(SigningRequest request) {
            return CompletableFuture.completedFuture(
                    new SigningResponse(true, "sig_" + request.requestId(), null));
        }
    }

    @Test
    void policyGate() {
        Instant now = Instant.now();
        SigningRequest request = CustodyAdapter.createRequest("digest-1", "payload", "provider-1", now);

        // Policy not satisfied: no signature.
        assertFalse(CustodyAdapter.policySatisfied(request.intentDigest(), "digest-2", true));
        assertFalse(CustodyAdapter.policySatisfied(request.intentDigest(), "digest-1", false));

        // Policy satisfied.
        assertTrue(CustodyAdapter.policySatisfied(request.intentDigest(), "digest-1", true));
    }

    @Test
    void providerSandbox() {
        CustodyProvider provider = new FakeProvider();
        Instant now = Instant.now();
        SigningRequest request = CustodyAdapter.createRequest("digest-1", "payload", "provider-1", now);

        // Policy satisfied: signature returned.
        SigningResponse response = CustodyAdapter.requestSignature(provider, request, "digest-1", true).join();
        assertNotNull(response);
        assertTrue(response.success());
        assertNotNull(response.signature());

        // Policy not satisfied: no signature.
        SigningResponse denied = CustodyAdapter.requestSignature(provider, request, "digest-2", true).join();
        assertNull(denied);
    }

    @Test
    void oneTestSignatureSmoke() {
        CustodyProvider provider = new FakeProvider();
        Instant now = Instant.now();
        SigningRequest request = CustodyAdapter.createRequest("digest-1", "payload", "provider-1", now);
        SigningResponse response = CustodyAdapter.requestSignature(provider, request, "digest-1", true).join();
        assertNotNull(response);
        assertTrue(response.success());
    }
}
