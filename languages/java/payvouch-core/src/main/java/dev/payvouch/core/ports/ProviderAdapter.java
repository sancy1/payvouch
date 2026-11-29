package dev.payvouch.core.ports;

/** DRAFT contract. Confirm in sprint P0.4-S2 before building on it. */
public interface ProviderAdapter {
    /** A financial write. Must not retry. If the outcome is not established, report UNKNOWN. */
    ProviderResult initiate(InitiateRequest request);

    /** Read only. */
    ProviderResult query(String reference);
}
