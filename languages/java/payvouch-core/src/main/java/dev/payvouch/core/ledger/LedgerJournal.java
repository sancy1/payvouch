package dev.payvouch.core.ledger;

import java.util.List;
import java.util.UUID;

public record LedgerJournal(
        UUID journalId,
        UUID tenantId,
        String businessEventId,
        String description,
        UUID reversalOf,
        List<LedgerLine> lines) { }
