# 0001 — One handwritten spec, two handwritten clients checked against it

- Status: proposed
- Date: 2026-11-29

## Context and problem

Market (the e-commerce showcase) and outside integrators need to call vintem payments from
TypeScript and from Java. The payments service does not serve an OpenAPI document. Its API is
small: 21 operations, about 30 schemas. The clients must stay in step with the server, and they
must be pleasant to read, because they are part of a portfolio.

## Considered options

1. **Full code generation** (openapi-generator for both languages). One command produces both
   clients. The output is large, follows the generator's style rather than the language's, and
   pulls a runtime (OkHttp/Gson, or axios). Idempotency keys and retry rules would have to be
   bolted on through templates.
2. **Handwritten clients, no spec.** Small and idiomatic, but nothing catches drift between the two
   clients and the server.
3. **A handwritten spec as the contract; handwritten clients checked against it.** TypeScript types
   are generated from the spec (types only, no runtime code). Java records are handwritten and a
   test compares their components with the spec's schemas.

## Decision

Option 3. `openapi/vintem-payments.yaml` is written by hand from the payments controllers and
DTOs and linted with Redocly. The TypeScript package aliases its public types to the
`openapi-typescript` output; CI regenerates that file and fails on any diff. The Java
`SpecConformanceTest` fails when a schema gains or loses a property, when an enum changes, or when
the spec gets a schema that no record maps.

## Consequences

- Each client is a few hundred lines with no runtime dependencies beyond the platform (TS) or
  Jackson (Java).
- Transport behavior (keys, retries, errors) is written twice. The two test suites use the same
  case names so a reviewer can compare them side by side.
- The spec can drift from the *server* until the server serves the spec itself. The end-to-end
  suites (run against a real vintem) are the current check. Follow-up: have payments publish
  `/v3/api-docs` and diff it against this file in CI.
