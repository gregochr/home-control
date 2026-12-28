# ADR-0044: platform-client holds what clients of the services share

## Status

Accepted, 2026-12-28, by the owner (STEP-13 section 3; D31 in `docs/PLAN.md` section 10).

## Context

The history app (13b) must follow both services' event streams, as deck-adapter does. deck-adapter's follower
already connects, resumes, orders, backs off and pauses, and its edges were found by review and fixed one at a time.
13a.1 split it from the deck's half inside deck-adapter.

## Decision

A library module, `platform-client`, holds the follower (`org.gregochr.home.platform.client.follow`). It depends on
`platform-core` only, with the JDK, Jackson and SLF4J. Its test jar holds the fake event server and the other helpers
a client's tests need (`org.gregochr.home.platform.client.testing`). A client may use it; a service does not.

## Options considered

- **Copy the follower into the history app.** Rejected: two copies of the hardest code in a client.
- **Put it in `platform-core`.** Rejected: every service would carry client code, and `ClientRules` already draws the
  line between what a client and a service use.
- **Put it in the starter.** Rejected: the starter is the services' web layer.

## Consequences

- The follower has its own coverage and mutation score: what deck-adapter's tests of its own half covered in passing
  no longer counts.
- The follower's logger names are `org.gregochr.home.platform.client.follow.*`.
- A change to the follower is a change for every client that follows a stream.
