package dev.payvouch.core.payee;

import java.util.concurrent.CompletableFuture;

/** Name-enquiry adapter for the first market. */
public interface NameEnquiryAdapter {
    CompletableFuture<NameEnquiryResult> enquire(String accountNumber, String bankCode);
}
