# Money and currency (PV-01)

Status: draft for approval (P0.4-S1). Language-neutral; every language implements identically.

## Representation

- An amount is a **signed 64-bit integer count of minor units** plus an **ISO 4217 currency code** (three uppercase letters).
- Never floating point. `float`, `double`, `decimal`-as-float and JSON numbers for money are forbidden in public APIs.
- Minor units are defined per currency by its **exponent** (ISO 4217): `minor = major × 10^exponent`. NGN/USD/EUR/GBP/GHS/ZAR have exponent 2; JPY/KRW have 0; KWD/BHD have 3.
- The exponent table is data, generated from one shared file. It covers every ISO 4217 code; unknown codes are rejected.

## Arithmetic

- Add, subtract, multiply-by-integer: **checked** — overflow is an error, never a wrap.
- Comparison and equality require the **same currency**; cross-currency arithmetic is a type or runtime error. Conversion is out of scope: the application supplies rates (PV-17, Phase 4).
- Negation and absolute value are allowed (ledger corrections need signed amounts); payment intents require positive amounts.

## Allocation (largest remainder)

`allocate(amount, weights[])` splits a non-negative amount into parts proportional to positive integer weights:

1. `total_weight = Σ weights` (must be > 0).
2. Each part gets `floor(amount × weight_i / total_weight)`; the remainder units go to the parts with the largest fractional remainders.
3. Ties go to the **earliest** part.
4. Parts always sum exactly to `amount`; intermediate maths must not overflow (use 128-bit or checked bigint internally).
5. Vectors: `conformance/vectors/money-allocation.json`.

## Serialisation

- JSON: `{"amountMinor": "10000", "currency": "NGN"}` — minor units as a **string**, currency as a string. JavaScript and other languages must never lose precision.
- Parsing rejects: JSON numbers for amounts, floats, exponents, leading `+`, whitespace inside digits, unknown currencies, amounts exceeding int64.
- Display formatting (major units with correct decimals) is a presentation concern; the stored form is always minor units.

## Invariants

- No public method accepts a floating-point number.
- `parts.sum() == amount` for every allocation (property test).
- Round-trip: parse(serialize(m)) == m for every valid m.
