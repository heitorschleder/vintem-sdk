# S2b — vintem-sdk checked against vintem's OpenAPI document — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** CI in `vintem-sdk` fails when the SDK's spec (`openapi/vintem-payments.yaml`) drifts from the OpenAPI document vintem payments serves (`docs/openapi/payments.json`, P8).

**Architecture:** Keep the handwritten spec as the SDK's contract (it carries `required`, nullability, error codes and the webhook event, which the served document lacks) and check it structurally against a vendored copy of vintem's document. Chain: payments → (vintem CI, P8) committed document → (this item) handwritten spec → (existing `check:generated` + `SpecConformanceTest`) both clients. A sync script refreshes the vendored copy from GitHub; `scripts/e2e.sh` also checks against the live `/v3/api-docs`.

**Tech Stack:** Node 22 ESM script, `node --test`, `yaml` package; existing Redocly lint, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-11-29-portfolio-roadmap-design.md`; backlog item S2b in `2026-11-29-roadmap-backlog.md`.

## Global Constraints

- Public text in English; study guide `docs/how-it-works.pt-BR.md` in Portuguese.
- No secrets: CI cannot read the private vintem repo, so the document is vendored, not fetched in CI.
- No new runtime dependencies in either SDK.
- Every commit ends with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- P8 (vintem#17) is still open: vendor the document from branch `p8-payments-openapi`; say so in the PR body.

## Comparison rules (decided here)

Operations are matched by `METHOD path` with path parameter names normalised to `{}`.

1. Every upstream operation is in the spec, unless listed in `NOT_IN_SDK` with a reason; every spec operation is upstream. A `NOT_IN_SDK` entry that is no longer upstream, or that the spec has, is an error (stale).
2. Parameters: same `(in, name, required)` set.
3. Request body: both or neither; schemas compared in request mode.
4. Responses: same set of 2xx codes; each 2xx JSON schema compared in response mode; upstream 2xx header names ⊆ spec header names. Spec-only 4xx/5xx are fine (upstream has one `default` problem response).
5. Schemas (both sides `$ref`-resolved; `type: [T, 'null']` and `oneOf/anyOf: [X, {type: 'null'}]` unwrapped):
   - same `type`;
   - upstream `format` other than `int32` must be equal in the spec (int64 money must stay int64); a spec-only format (`uri`) is fine;
   - same `enum` set (null removed);
   - same property names, recurse; arrays recurse into `items`;
   - request mode: upstream `required` ⊆ spec `required` (the spec may be stricter: primitives with `@Positive` are required in practice). Response `required` is not checked (upstream does not mark it).
6. `ACCEPTED` differences: exact message → reason. An accepted entry that no longer occurs is an error (stale). Initial entry: delivery `payload` — upstream says `string`, the server sends raw JSON (`@JsonRawValue`), spec says `PaymentEvent` object. Follow-up for vintem.

Each difference is one line: `<METHOD path> <where>: <what>` where `<where>` is e.g. `200 .data[].status` or `request .card.expMonth`.

## Review Focus

- vintem adds a payment status → enum difference on every operation returning a payment (test `enum_drift_is_reported`).
- vintem renames a property → reported as missing on one side, not silently ignored (test `property_only_upstream`).
- int64 amount documented as int32/no format in spec → error (test `int64_must_match`).
- Upstream starts requiring a request field the spec leaves optional → error; spec stricter → fine (tests `request_required`).
- Stale exceptions hide nothing (tests `stale_not_in_sdk`, `stale_accepted`).

---

### Task 1: The checker

**Files:**
- Create: `scripts/openapi-diff.mjs` (pure: `diffSpecs(spec, upstream) -> string[]`)
- Create: `scripts/check-upstream.mjs` (CLI: loads spec YAML + upstream JSON from path or URL, applies `NOT_IN_SDK`/`ACCEPTED`, prints, exit 1 on any)
- Create: `scripts/openapi-diff.test.mjs`
- Modify: `package.json` (devDependency `yaml`; scripts `test:scripts`: `node --test 'scripts/**/*.test.mjs'`, `check:upstream`: `node scripts/check-upstream.mjs`)

**Interfaces:**
- Produces: `diffSpecs(spec: object, upstream: object): string[]`; `applyExceptions(diffs, {notInSdk, accepted}): string[]` (adds stale-entry errors).

- [ ] Step 1: tests on small inline documents: identical → `[]`; operation only upstream → `GET /x: not in the SDK spec`; only in spec → `GET /x: not served by payments`; `{id}` vs `{paymentId}` match; enum drift; property only upstream / only spec; int64 vs no format; int32 vs none ok; spec-only `uri` ok; nullable `oneOf` unwrapped; request required subset rule both ways; 2xx code set; 4xx in spec only ok; stale `NOT_IN_SDK`; stale `ACCEPTED`.
- [ ] Step 2: `npm run test:scripts` → FAIL (module missing).
- [ ] Step 3: implement.
- [ ] Step 4: `npm run test:scripts` → PASS. Commit.

### Task 2: Vendored document, sync script, CI

**Files:**
- Create: `openapi/upstream/payments.json` (from vintem `p8-payments-openapi`), `openapi/upstream/SOURCE` (`heitorschleder/vintem@<sha> docs/openapi/payments.json`)
- Create: `scripts/sync-upstream.sh [ref]` (uses `gh api` raw contents of vintem at `ref`, default `main`; writes both files)
- Modify: `scripts/check-upstream.mjs` lists (`NOT_IN_SDK`: `POST /admin/merchants` operator API; `GET /merchant`, `GET /payments/summary`, `GET /payments/{}/operations` dashboard reads not in the SDK yet)
- Modify: `.github/workflows/ci.yml` spec job: `npm run test:scripts`, `npm run check:upstream`
- Modify: `scripts/e2e.sh`: after the stack is up, `npm run check:upstream -- http://localhost:8411/v3/api-docs`

- [ ] Step 1: run `npm run check:upstream`; fix every real drift in the spec (regenerate TS types with `npm run generate` in `typescript/`; Java records if a property changes), or add an `ACCEPTED` entry with a reason when the server document is wrong.
- [ ] Step 2: `npm run check:upstream` exits 0; mutate the vendored copy (add an enum value) → exits 1 with the message; revert.
- [ ] Step 3: full suites: `npm run lint:spec`, `npm run test:scripts`, `cd typescript && npm run check:generated && npm run typecheck && npm test`, `cd java && ./gradlew build`. Commit.

### Task 3: Docs

- ADR 0004 "Spec checked against the served document" (options: generate from served doc — loses required/nullable/webhook event and gives `list_4` names; vendored copy + structural check — chosen; fetch in CI — needs a secret). ADR 0001 consequence updated to point to 0004.
- README: diagram + "Keeping the spec in step with vintem" section (sync, check). pt-BR guide: short section.
- Commit.
