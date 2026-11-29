# 0003 — Webhook verification on the raw body, with event types as open strings

- Status: proposed
- Date: 2026-11-29

## Context and problem

vintem signs webhooks with the Standard Webhooks scheme (vintem ADR 0007): HMAC-SHA256 over
`<webhook-id>.<webhook-timestamp>.<body>`, sent as `webhook-signature: v1,<base64>`. Receivers get
the request through web frameworks that like to parse JSON before user code sees it. A parsed and
re-serialized body has different bytes and never verifies.

## Decision

- `verifyWebhook` / `Webhooks.verify` take the raw body (string or bytes) and the headers, check
  the timestamp against a 300-second window in both directions, compare every `v1,` signature in
  the header in constant time, and only then parse and return the event.
- Failures carry a reason (`missing-header`, `invalid-timestamp`, `timestamp-out-of-tolerance`,
  `invalid-signature`, `invalid-secret`) so a receiver can log why it answered 400.
- A new event type on the server must not break a receiver built against an older SDK. Java keeps
  `type` a `String` with constants for the six known types. TypeScript types it as the union of
  the six (generated from the spec) and does not check it at runtime, so an unknown type arrives
  as is; receivers keep a `default` branch.
- `fixtures/webhook-vectors.json` holds signatures computed independently (Python `hmac`, checked
  with `openssl` and with vintem's own `WebhookSignature.verify`). Both SDKs run the same vectors.

## Consequences

- Express users need `express.raw({type: 'application/json'})` on the webhook route; Spring users
  take `@RequestBody String`. The README shows both.
- Deduplication on `webhook-id` is the receiver's job; the SDK does not keep state.
