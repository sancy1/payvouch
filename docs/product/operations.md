# Operations catalogue

Sprint P0.1-S1. Status: draft for owner approval.

Columns: **Moves money?** = can change the amount of money that exists or moves. **May end Unknown?** = the result can be genuinely unclear after a timeout or lost response. **Own identity?** = gets its own operation identity (UPOI), separate from any parent. **First phase** = earliest phase whose sprints implement it.

| Operation | Moves money? | May end Unknown? | Own identity? | First phase |
|---|---|---|---|---|
| Initiate / charge | Yes | Yes | Yes | P1 (P1.5) |
| Status query | No (read) | No — returns evidence, not a verdict | No (reads an operation) | P1 (P1.5-S3) |
| Webhook receive | No (informs) | No | No (event identity per delivery) | P1 (P1.6-S1) |
| Authorise (hold) | Yes (reserves) | Yes | Yes | P3 (PV-23 families) |
| Capture | Yes | Yes | Yes (child of authorisation) | P3 |
| Cancel / void | Yes (releases) | Yes | Yes | P2 (P2.6) |
| Refund | Yes | Yes | Yes | P2 (P2.6) |
| Payout / transfer | Yes | Yes | Yes | P3 (P3.3 routing); fuse limits from P2.9 |
| Reconciliation import | No (reads files) | No | No (batch identity) | P2 (P2.8) |
| Mandate / agent spend | Yes | Yes | Yes (per mandate period) | P5 (PV-31, IN-06) |
| Recurring billing charge | Yes | Yes | Yes (per invoice period) | P5 (PV-53) |
| On-chain verify / custody sign | Yes | Yes | Yes | P6 (PV-50, PV-51) |

## Rules that apply to every money-moving operation

1. Identity and attempt are committed **before** any provider call.
2. A timeout, lost connection or unclear answer is **Unknown**, never failure.
3. No second attempt without a single-use Execution Permit backed by proof (Phase 2, IN-01). Phase 1 makes no second attempt at all.
4. Every operation carries its tenant; every key and query includes it.
5. Refunds, payouts and captures are separate operations with their own identities — never hidden inside the original charge.
6. Late money (e.g. a bank transfer arriving after expiry) is recorded and routed, never ignored.
