namespace PayVouch.Core.Ledger;

public enum AccountKind { Asset, Liability, Equity, Revenue, Expense }

public sealed record LedgerAccount(Guid AccountId, Guid TenantId, AccountKind Kind, string Currency);

public sealed record LedgerLine(Guid AccountId, int LineNo, long AmountMinor, string Currency);

public sealed record LedgerJournal(
    Guid JournalId,
    Guid TenantId,
    string BusinessEventId,
    string Description,
    Guid? ReversalOf,
    IReadOnlyList<LedgerLine> Lines);
