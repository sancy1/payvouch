package dev.payvouch.core.evidence;

/** Result of evidence chain verification. */
public record VerifyResult(VerifyStatus status, Long firstBadSeq, String reason) {
    public static final VerifyResult OK_RESULT = new VerifyResult(VerifyStatus.OK, null, null);
}
