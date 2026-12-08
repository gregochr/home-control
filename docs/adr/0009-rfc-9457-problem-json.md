# ADR-0009: RFC 9457 problem JSON with URN types

## Status

Accepted, 2026-12-05, by planning (`CLAUDE.md`, "Architecture"; `docs/PLAN.md` §3.1; `docs/STEP-2.md` 2a and 2c).
The URN form is recorded in `AGENTS.md`'s deliberate decisions. Types `device-error`, `device-timeout` and
`payload-too-large` were added by the API review (2b.1).

Notes: matches the code (`ProblemType.URI_PREFIX` is `urn:home-control:problem:`; the starter's advice extends
`ResponseEntityExceptionHandler` and writes the core's `ProblemWire`, and the filters write the same shape).

## Context

Errors come from many places: request validation, unknown resources, a full queue, an offline device, a device
fault, a filter rejecting an origin, Spring's own 404, 405 and 415, and a failed command whose outcome arrives
later in an event. Clients range from Companion buttons (which only care about the status) to CineLight (which must
tell `no-snapshot` from an offline bridge to pick its fallback). One error shape for REST responses and for failed
outcomes in events means one parser in every client.

## Decision

- **Every error is RFC 9457 problem JSON** (`application/problem+json`), from controllers, filters, the error
  controller and outcomes alike, built from one wire record in `platform-core`.
- **One type per error**, from a closed enum with a slug and a status: `unknown-resource`, `not-found`,
  `invalid-request`, `conflict`, `stale`, `queue-full`, `device-offline`, `api-disabled`, `rate-limited`,
  `shutting-down`, `subscriber-limit`, `forbidden-origin`, `payload-too-large`, `device-error`, `device-timeout`,
  `internal` and the HTTP-level 405, 406 and 415.
- The `type` URI is **`urn:home-control:problem:<slug>`**: stable, and resolves nowhere, which RFC 9457 allows.
- Extensions are strings: `failedStep` (which step of a multi-step command failed), `reason` (a machine-readable
  cause within a type, such as `no-snapshot` or `lock-wait`) and `invalidMembers` (comma-separated keys).
- `internal` never carries a stack trace or exception message; device text in a `detail` passes through the
  sanitiser first.
- 429 and 503 carry `Retry-After` in seconds.

## Options considered

- **RFC 9457 with URN types (chosen).** A standard shape any HTTP client understands, a stable machine key in `type`,
  and room for extensions. Cost: the starter must override Spring's error funnel and `/error` so nothing escapes as
  Boot's default body.
- **Spring's built-in `ProblemDetail`.** Less code, but a second wire shape next to the one events need, and less
  control over what reaches the body.
- **`https://` type URIs that resolve to documentation.** Friendlier, but the services have no public host, and a
  URL implies a page someone must keep alive.
- **Ad hoc `{"error": "…"}` bodies.** No standard, and clients would parse messages.
- **Array-valued extensions** (for `invalidMembers`). Deferred: the extension map is strings until a real need widens
  it (STEP-2, 2b.1).

## Consequences

- Good: clients branch on `type` and `reason`, never on text; the same problem appears in a 4xx response, a
  `Prefer: wait` result and a `command` event.
- Good: adding a type is additive inside `/v1` (clients must tolerate unknown types).
- Bad: string-only extensions force comma-joined lists.
- Bad: a URN that resolves nowhere gives a human no link to follow; `docs/API.md` (step 6) has to carry the
  explanation.

## Related

- `docs/PLAN.md` §3.1 (the type list and the URN), §3.2 (`Prefer: wait` results); `docs/STEP-2.md` 2a ("Problem
  types"), 2b.1 and 2c ("Problem JSON"); `AGENTS.md` ("Problem `type` URIs").
- ADR-0004, ADR-0005.
