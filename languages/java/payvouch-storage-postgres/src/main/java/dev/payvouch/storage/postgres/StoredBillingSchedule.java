package dev.payvouch.storage.postgres;

import java.sql.Date;
import java.util.UUID;

/** A stored recurring billing schedule (PV-53). */
public record StoredBillingSchedule(UUID scheduleId, UUID tenantId, String customerRef, String payeeRef,
                                    long amountMinor, String currency, String frequency,
                                    Date startDate, String consentRef, String status) { }
