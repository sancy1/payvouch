#!/usr/bin/env python3
import hashlib
import json

base = {
    "amount": {"amountMinor": "10000", "currency": "NGN"},
    "expiresAt": None,
    "intentId": "0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0d",
    "limits": None,
    "metadata": {},
    "methods": [],
    "payee": {"ref": "payee_001"},
    "payer": {"ref": "payer_001"},
    "purpose": "order-1001",
    "tenantId": "0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0e",
    "version": 1,
}


def jcs(o):
    return json.dumps(o, sort_keys=True, separators=(",", ":"), ensure_ascii=False)


mut = json.loads(json.dumps(base))
mut["amount"]["amountMinor"] = "10001"
print("MUT", hashlib.sha256(jcs(mut).encode()).hexdigest())

reqs = [
    {"op": "charge", "tenantId": "t1", "amount": {"amountMinor": "10000", "currency": "NGN"}, "idemKey": "order-1001"},
    {"op": "charge", "tenantId": "t1", "amount": {"amountMinor": "10001", "currency": "NGN"}, "idemKey": "order-1001"},
    {"op": "charge", "tenantId": "t2", "amount": {"amountMinor": "10000", "currency": "NGN"}, "idemKey": "order-1001"},
]
for r in reqs:
    print("FP", jcs(r), hashlib.sha256(jcs(r).encode()).hexdigest())
