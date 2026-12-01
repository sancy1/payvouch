package dev.payvouch.storage.postgres;

/** Hosted fields/pages interface. No card data reaches the server. */
public interface HostedFields {
    /** Returns hosted field configuration for a provider. Never accepts card data. */
    HostedFieldsConfig getConfig(String provider);
}
