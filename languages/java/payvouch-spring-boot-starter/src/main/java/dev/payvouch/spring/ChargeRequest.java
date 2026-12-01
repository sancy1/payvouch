package dev.payvouch.spring;

import java.util.List;

/** Charge request body for POST /payvouch/charge. */
public record ChargeRequest(String idemKey, long amountMinor, String currency,
                            String payerRef, String payeeRef, String purpose,
                            List<String> methods) { }
