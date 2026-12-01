package dev.payvouch.core.ledger;

import java.util.UUID;

public record LedgerLine(UUID accountId, int lineNo, long amountMinor, String currency) { }
