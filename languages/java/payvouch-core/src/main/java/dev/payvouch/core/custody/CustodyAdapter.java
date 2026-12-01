package dev.payvouch.core.custody;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Custody and threshold-signing adapter (PV-51). Sends signing requests to qualified
 * custodians, multi-signature wallets or MPC services under PayVouch approval policy.
 * No private keys or MPC code in the library.
 */
public final class CustodyAdapter {
    private CustodyAdapter() { }

    /** Creates a signing request with intent digest. */
    public static SigningRequest createRequest(String intentDigest, String payload, String provider, Instant now) {
        return new SigningRequest(
                "sign_" + UUID.randomUUID().toString().replace("-", ""),
                intentDigest,
                payload,
                provider,
                now);
    }

    /** Checks if policy is satisfied before signing. */
    public static boolean policySatisfied(String intentDigest, String approvedDigest, boolean multiPartyApproved) {
        return intentDigest.equals(approvedDigest) && multiPartyApproved;
    }

    /** Sends a signing request if policy is satisfied. */
    public static CompletableFuture<SigningResponse> requestSignature(
            CustodyProvider provider,
            SigningRequest request,
            String approvedDigest,
            boolean multiPartyApproved) {
        if (!policySatisfied(request.intentDigest(), approvedDigest, multiPartyApproved))
            return CompletableFuture.completedFuture(null); // no signature request without satisfied policy

        return provider.sign(request);
    }
}
