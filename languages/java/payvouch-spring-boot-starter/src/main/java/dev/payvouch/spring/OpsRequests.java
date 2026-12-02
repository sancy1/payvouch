package dev.payvouch.spring;

import java.util.List;
import java.util.UUID;

/** Request body records for the PayVouch operations endpoints. Mirrors the C# nested records. */
public final class OpsRequests {

    private OpsRequests() { }

    public record ResolveBody(String operatorId, String reason, String targetState) { }

    public record ConfirmBody(long amountMinor, String currency, String providerRef) { }

    public record RefundBody(UUID operationId, String publicRef, long amountMinor, String currency) { }

    public record DisputeBody(UUID operationId, String providerId, long amountMinor, String currency,
                              String reason, String deadline) { }

    public record OpenCaseBody(UUID operationId, String caseType, long deadlineSeconds) { }

    public record BillingScheduleBody(String customerRef, String payeeRef, long amountMinor, String currency,
                                      String frequency, String startDate, String consentRef) { }

    public record BillingStatusBody(String status) { }

    public record InvoiceBody(UUID scheduleId, String period, String consentRef, int failureCount) { }

    public record MethodBody(String provider, String providerToken) { }

    public record IsoMessageBody(String messageId, String endToEndId, long amountMinor, String currency,
                                 String debtorName, String creditorName, String debtorAccount,
                                 String creditorAccount, String remittanceInfo) { }

    public record IsoValidateBody(String messageId, String endToEndId, long amountMinor, String currency,
                                  String debtorName, String creditorName, String debtorAccount,
                                  String creditorAccount, String remittanceInfo, String corridor) { }

    public record ChainVerifyBody(String txHash, String chain, String asset, String from, String to,
                                  long amountMinor, int confirmations, boolean reorged,
                                  String expectedTo, long expectedAmountMinor) { }

    public record CustodySignBody(String intentDigest, String payload, String approvedDigest,
                                  boolean multiPartyApproved) { }

    public record StablecoinBody(String asset, PriceFeedBody priceFeed, StatusFeedBody statusFeed) { }

    public record PriceFeedBody(String asset, String priceUsd, String timestamp) { }

    public record StatusFeedBody(String asset, String status, String timestamp) { }

    public record PqSignBody(String data) { }

    public record PqVerifyBody(String data, String classicalSignature, String pqSignature, String publicKey) { }

    public record ReplayBody(List<ReplayEventBody> events, boolean reviewed) { }

    public record ReplayEventBody(String at, String type, String data) { }

    public record DeviceIntentBody(String deviceId, long amountMinor, String currency, String payeeRef,
                                   String sessionId) { }

    public record DeviceAttestBody(String deviceId, String platform, String attestationToken) { }

    public record DeviceConfirmBody(String intentId, String deviceId, long amountMinor, String currency,
                                    String payeeRef, String sessionId, String createdAt, boolean attested,
                                    long confirmedAmountMinor) { }

    public record ActionBody(String kind, String url, String operationRef, long ttlSeconds,
                             List<String> allowedHosts) { }

    public record ActionReturnBody(String actionId, String kind, String url, String expiresAt,
                                   String resumptionCode, String operationRef) { }

    public record ReceiptBody(List<ReceiptRecordBody> records) { }

    public record ReceiptRecordBody(String type, String id, String data) { }

    public record ReceiptVerifyBody(String receiptId, List<ReceiptRecordBody> records,
                                    String signature, String salt) { }

    public record ConformanceBody(String stage, String approvedAmount, String approvedCurrency,
                                  String observedAmount, String observedCurrency,
                                  List<ExpectedDiffBody> expectedDifferences) { }

    public record ExpectedDiffBody(String field, String expectedValue, String reason) { }

    public record RiskBody(long amountMinor, String currency, boolean isHighValue,
                           List<RiskSignalBody> signals) { }

    public record RiskSignalBody(String name, String source, double value, long ageSeconds) { }

    public record PayeeBody(String accountNumber, String bankCode, String expectedName) { }

    public record MandateCheckBody(String mandateId, String principalRef, String agentRef,
                                   long maxPerPaymentMinor, long maxPerPeriodMinor, String allowedPayee,
                                   String allowedCategory, String expiresAt, String deviceId,
                                   long approvalThresholdMinor, boolean revoked,
                                   long amountMinor, String payeeRef, String category,
                                   long periodTotalMinor) { }

    public record BudgetCheckBody(String mandateId, long amountMinor, long periodTotalMinor) { }

    public record FuseCheckBody(String payeeRef, long amountMinor) { }

    public record RoutingBody(List<RoutingCandidateBody> candidates) { }

    public record RoutingCandidateBody(String providerId, boolean eligible, long costMinor,
                                       double successRate, boolean healthy) { }

    public record SettlementBody(String stage, long amountMinor, long riskLimitMinor, String settledAt) { }

    public record AuthChallengeBody(long amountMinor, String currency, String payeeRef, String merchantRef,
                                    String operationRef, long ttlSeconds) { }

    public record AuthVerifyBody(String approvalId, String digest, String nonce, String approvedAt,
                                 String expiresAt, boolean used, long amountMinor, String currency,
                                 String payeeRef, String merchantRef, String operationRef) { }

    public record StepUpBody(String userRef, long amountMinor, boolean isSensitiveOperation, String currency) { }

    public record ReconMatchBody(List<ReconExternalBody> external, List<ReconInternalBody> internal) { }

    public record ReconExternalBody(String reference, long amountMinor, String currency, String date,
                                    String source) { }

    public record ReconInternalBody(String reference, long amountMinor, String currency, String date) { }

    public record ReconBreakBody(String classification, String owner, String reference, Long amountMinor,
                                 String currency, String evidence) { }
}
