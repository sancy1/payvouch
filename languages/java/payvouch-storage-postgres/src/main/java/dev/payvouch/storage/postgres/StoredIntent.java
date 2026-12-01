package dev.payvouch.storage.postgres;

import java.util.UUID;

/** A persisted intent row: the canonical form and its digest. */
public record StoredIntent(UUID tenantId, UUID intentId, int version, String canonicalJson,
                           String digest, int canonVersion) { }
