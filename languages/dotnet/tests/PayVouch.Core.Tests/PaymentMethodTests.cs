using PayVouch.Core.Methods;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.4-S3-U/I/S: payment method families.</summary>
public class PaymentMethodTests
{
    [Fact]
    public void Typed_request_tests()
    {
        // Card requires token reference.
        Assert.NotNull(MethodFamilyValidator.Validate(new PaymentMethodRequest(PaymentMethodFamily.Card)));
        Assert.Null(MethodFamilyValidator.Validate(new PaymentMethodRequest(PaymentMethodFamily.Card, Reference: "tok_123")));

        // Bank transfer requires account number.
        Assert.NotNull(MethodFamilyValidator.Validate(new PaymentMethodRequest(PaymentMethodFamily.BankTransfer)));
        Assert.Null(MethodFamilyValidator.Validate(new PaymentMethodRequest(PaymentMethodFamily.BankTransfer, AccountNumber: "0123456789")));

        // USSD requires network.
        Assert.NotNull(MethodFamilyValidator.Validate(new PaymentMethodRequest(PaymentMethodFamily.Ussd)));
        Assert.Null(MethodFamilyValidator.Validate(new PaymentMethodRequest(PaymentMethodFamily.Ussd, Network: "mtn")));
    }

    [Fact]
    public void All_families_validate()
    {
        var families = Enum.GetValues<PaymentMethodFamily>();
        foreach (var family in families)
        {
            var valid = family switch
            {
                PaymentMethodFamily.Card => new PaymentMethodRequest(family, Reference: "tok"),
                PaymentMethodFamily.BankTransfer => new PaymentMethodRequest(family, AccountNumber: "123"),
                PaymentMethodFamily.Ussd => new PaymentMethodRequest(family, Network: "mtn"),
                PaymentMethodFamily.Wallet => new PaymentMethodRequest(family, Reference: "wal"),
                PaymentMethodFamily.BankRedirect => new PaymentMethodRequest(family, Reference: "bank"),
                PaymentMethodFamily.MobileMoney => new PaymentMethodRequest(family, Reference: "momo"),
                PaymentMethodFamily.DirectDebit => new PaymentMethodRequest(family, AccountNumber: "123"),
                PaymentMethodFamily.InstantRail => new PaymentMethodRequest(family, Reference: "rail"),
                PaymentMethodFamily.Qr => new PaymentMethodRequest(family, Reference: "qr"),
                PaymentMethodFamily.Voucher => new PaymentMethodRequest(family, Reference: "vch"),
                _ => new PaymentMethodRequest(family),
            };
            Assert.Null(MethodFamilyValidator.Validate(valid));
        }
    }

    [Fact]
    public void Delayed_abandoned_wrong_amount_returned_paths()
    {
        // Delayed.
        Assert.Equal(PathOutcome.Delayed, MethodPathHandler.Classify(PaymentMethodFamily.BankTransfer, "pending", 10000, 10000));
        // Abandoned.
        Assert.Equal(PathOutcome.Abandoned, MethodPathHandler.Classify(PaymentMethodFamily.BankTransfer, "expired", 10000, 10000));
        // Wrong amount.
        Assert.Equal(PathOutcome.WrongAmount, MethodPathHandler.Classify(PaymentMethodFamily.BankTransfer, "accepted", 10000, 9999));
        // Returned.
        Assert.Equal(PathOutcome.Returned, MethodPathHandler.Classify(PaymentMethodFamily.BankTransfer, "returned", 10000, 10000));
        // Succeeded.
        Assert.Equal(PathOutcome.Succeeded, MethodPathHandler.Classify(PaymentMethodFamily.Card, "accepted", 10000, 10000));
    }

    [Fact]
    public void Each_shipped_family_passes_four_path_tests()
    {
        var shipped = new[] { PaymentMethodFamily.Card, PaymentMethodFamily.BankTransfer, PaymentMethodFamily.Ussd };
        foreach (var family in shipped)
        {
            Assert.Equal(PathOutcome.Delayed, MethodPathHandler.Classify(family, "pending", 10000, 10000));
            Assert.Equal(PathOutcome.Abandoned, MethodPathHandler.Classify(family, "expired", 10000, 10000));
            Assert.Equal(PathOutcome.WrongAmount, MethodPathHandler.Classify(family, "accepted", 10000, 9999));
            Assert.Equal(PathOutcome.Returned, MethodPathHandler.Classify(family, "returned", 10000, 10000));
        }
    }

    [Fact]
    public void One_transfer_smoke()
    {
        var request = new PaymentMethodRequest(PaymentMethodFamily.BankTransfer, AccountNumber: "0123456789");
        Assert.Null(MethodFamilyValidator.Validate(request));
        var outcome = MethodPathHandler.Classify(PaymentMethodFamily.BankTransfer, "accepted", 10000, 10000);
        Assert.Equal(PathOutcome.Succeeded, outcome);
    }
}
