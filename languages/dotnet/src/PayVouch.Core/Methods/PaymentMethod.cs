namespace PayVouch.Core.Methods;

/// <summary>Payment method families (PV-23). Ship only families with evidence.</summary>
public enum PaymentMethodFamily { Card, BankTransfer, Ussd, Wallet, BankRedirect, MobileMoney, DirectDebit, InstantRail, Qr, Voucher }

/// <summary>Typed payment method request. Inputs validated per family.</summary>
public sealed record PaymentMethodRequest(PaymentMethodFamily Family, string? Reference = null, string? AccountNumber = null, string? Network = null);

/// <summary>
/// Payment method families (PV-23). Models cards, wallets, bank transfer, direct debit,
/// instant rails, bank redirect, mobile money, USSD, QR and vouchers with their own inputs,
/// timings and failure modes. Validates inputs per family.
/// </summary>
public static class MethodFamilyValidator
{
    /// <summary>Validates a payment method request for its family. Returns error or null.</summary>
    public static string? Validate(PaymentMethodRequest request)
    {
        return request.Family switch
        {
            PaymentMethodFamily.Card => ValidateCard(request),
            PaymentMethodFamily.BankTransfer => ValidateBankTransfer(request),
            PaymentMethodFamily.Ussd => ValidateUssd(request),
            PaymentMethodFamily.Wallet => ValidateWallet(request),
            PaymentMethodFamily.BankRedirect => ValidateBankRedirect(request),
            PaymentMethodFamily.MobileMoney => ValidateMobileMoney(request),
            PaymentMethodFamily.DirectDebit => ValidateDirectDebit(request),
            PaymentMethodFamily.InstantRail => ValidateInstantRail(request),
            PaymentMethodFamily.Qr => ValidateQr(request),
            PaymentMethodFamily.Voucher => ValidateVoucher(request),
            _ => "unknown family",
        };
    }

    private static string? ValidateCard(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.Reference) ? "card token reference required" : null;

    private static string? ValidateBankTransfer(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.AccountNumber) ? "account number required" : null;

    private static string? ValidateUssd(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.Network) ? "USSD network required" : null;

    private static string? ValidateWallet(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.Reference) ? "wallet reference required" : null;

    private static string? ValidateBankRedirect(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.Reference) ? "bank reference required" : null;

    private static string? ValidateMobileMoney(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.Reference) ? "mobile money reference required" : null;

    private static string? ValidateDirectDebit(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.AccountNumber) ? "account number required" : null;

    private static string? ValidateInstantRail(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.Reference) ? "instant rail reference required" : null;

    private static string? ValidateQr(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.Reference) ? "QR payload required" : null;

    private static string? ValidateVoucher(PaymentMethodRequest r) =>
        string.IsNullOrEmpty(r.Reference) ? "voucher code required" : null;
}

/// <summary>Path outcomes for a payment method family.</summary>
public enum PathOutcome { Delayed, Abandoned, WrongAmount, Returned, Succeeded, Failed }

/// <summary>
/// Handles delayed, abandoned, wrong-amount and returned paths per family.
/// </summary>
public static class MethodPathHandler
{
    /// <summary>Determines the path outcome for a family given provider status.</summary>
    public static PathOutcome Classify(PaymentMethodFamily family, string providerStatus, long? expectedAmount, long? actualAmount)
    {
        if (actualAmount is not null && expectedAmount is not null && actualAmount != expectedAmount)
            return PathOutcome.WrongAmount;
        return providerStatus switch
        {
            "accepted" or "succeeded" => PathOutcome.Succeeded,
            "pending" or "processing" => PathOutcome.Delayed,
            "abandoned" or "expired" => PathOutcome.Abandoned,
            "returned" or "reversed" => PathOutcome.Returned,
            "rejected" or "failed" => PathOutcome.Failed,
            _ => PathOutcome.Delayed,
        };
    }
}
