package dev.payvouch.core.ledger;

import java.util.UUID;

public record LedgerAccount(UUID accountId, UUID tenantId, AccountKind kind, String currency) { }
