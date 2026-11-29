#!/usr/bin/env python3
"""Throwaway digest check for P0.4-S1 (allowed by the sprint constraint).
Builds canonical JCS JSON for the intent vectors and prints SHA-256 digests.
The same canonical strings are hashed independently in PowerShell for cross-check."""
import hashlib
import json

INTENTS = [
    {
        "intentId": "0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0d",
        "version": 1,
        "tenantId": "0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0e",
        "amount": {"amountMinor": "10000", "currency": "NGN"},
        "payer": {"ref": "payer_001"},
        "payee": {"ref": "payee_001"},
        "purpose": "order-1001",
        "methods": [],
        "expiresAt": None,
        "limits": None,
        "metadata": {},
    },
    {
        "intentId": "0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0f",
        "version": 2,
        "tenantId": "0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0e",
        "amount": {"amountMinor": "2500", "currency": "USD"},
        "payer": {"ref": "payer_002"},
        "payee": {"ref": "payee_002"},
        "purpose": "invoice-77",
        "methods": ["card", "bank_transfer"],
        "expiresAt": "2026-12-01T12:00:00Z",
        "limits": {"maxCaptures": 1},
        "metadata": {"order": "A-1", "note": "utf8-✓"},
    },
    {
        "intentId": "0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c10",
        "version": 1,
        "tenantId": "0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0e",
        "amount": {"amountMinor": "9223372036854775807", "currency": "JPY"},
        "payer": {"ref": "payer_003"},
        "payee": {"ref": "payee_003"},
        "purpose": "boundary-max",
        "methods": ["bank_transfer"],
        "expiresAt": None,
        "limits": None,
        "metadata": {},
    },
]


def jcs(obj):
    # RFC 8785 subset sufficient here: sorted keys, no whitespace, ensure_ascii=False
    # (JCS uses minimal escaping; our vectors avoid characters needing escapes except the check mark,
    #  which JCS emits raw in UTF-8).
    return json.dumps(obj, sort_keys=True, separators=(",", ":"), ensure_ascii=False)


for i, intent in enumerate(INTENTS, 1):
    canon = jcs(intent)
    digest = hashlib.sha256(canon.encode("utf-8")).hexdigest()
    print(f"--- vector {i} ---")
    print(canon)
    print(digest)
