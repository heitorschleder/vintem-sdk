# 0002 — The SDK owns idempotency keys and retries only what is safe

- Status: proposed
- Date: 2026-11-29

## Context and problem

Payment POSTs need an `Idempotency-Key`. A client that times out after the server committed a card
authorization does not know whether the payment exists. If it retries with a new key, the customer
is charged twice. Other POSTs (webhook endpoints, API keys, blocklist, delivery retry) have no
server-side dedupe, and a repeated `DELETE /webhook-endpoints/{id}` answers 404.

## Considered options

1. Make the caller always pass a key and never retry inside the SDK.
2. Generate a key per HTTP attempt and retry everything.
3. Generate a key per logical call when the caller gives none, reuse it on every retry, and retry
   only requests the server can dedupe.

## Decision

Option 3.

- Every POST under `/payments` sends `Idempotency-Key`: the caller's, or a UUID v4 generated once
  per call. The result returns the key and `replayed` so the caller can store the key with its
  order and reuse it after a crash.
- A request is retried only if it is a GET or carries an `Idempotency-Key`. Conditions: connection
  error or timeout, `503` (the ledger is down; the server recorded the operation and finishes it on
  retry), and `409 idempotency-in-progress`.
- `maxRetries` defaults to 2. Delay: `Retry-After` when present (capped at 10 s), otherwise
  `min(5 s, 500 ms × 2^(attempt−1))` with ±20 % jitter.

## Consequences

- A dropped connection on a card authorization ends as one payment, reported with `replayed: true`.
- Creating a webhook endpoint or an API key is not retried. A timeout there surfaces as a
  connection error, and the caller checks the list before trying again.
- The key reuse only spans one SDK call. When the retries run out, the thrown error carries the
  key, so the caller can try again later without a second charge. Surviving a process crash needs
  the caller to persist the key (the README shows that pattern with an order id).
