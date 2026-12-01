package dev.payvouch.core.evidence;

import java.util.List;

/** A portable payment evidence receipt (IN-03). */
public record EvidenceReceipt(
        String receiptId,
        List<EvidenceRecord> records,
        String signature,
        String salt) { }
