package dev.payvouch.storage.postgres;

/** Hosted fields configuration for a provider. Never accepts card data. */
public record HostedFieldsConfig(String provider, String fieldsUrl, String publicKey) { }
