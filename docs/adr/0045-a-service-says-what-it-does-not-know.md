# ADR-0045: A service says what it does not know; null means empty

## Status

Accepted, 2026-12-28, by planning, for the event history (`docs/STEP-13.md`). It binds every device service.

## Context

A `reported` state is built from what a device has said so far. Until it has said something, the member has had to
show a value anyway: null, `false` or an empty list. A live client does not mind, since the next event corrects it.
A client that keeps history does: after a restart a room showed no favourite, then a favourite, and nothing could
tell whether the favourite had been chosen then or had been there all along. The same value, null, meant both "there
is none" and "not read". No timer in the reader can tell them apart, because a read can fail for minutes and a
speaker that is idle says nothing at all.

Only the service knows which it is.

## Decision

- **What a service does not know, it says; null means empty** is part of the reported-state contract. "Does not know"
  includes "can't tell which", such as two favourites at one address.
- `reported.unknown` is an optional array of member names, sorted, left out when empty. A member named there says
  nothing, whatever value it shows (`online` included): the value is a placeholder.
- Every member not named is the service's word. A null or a missing member means there is none.
- A member is named until a successful read or event has answered that member. A read that fails says nothing, except
  where the failure is itself an answer: a first contact that fails says offline. A member worked out from several
  reads is said only when all of them are.
- Knowledge is given back: when a speaker goes to sleep or is gone, what was read of it is unknown until read again.
- The construction keeps the rule: each member is a `Known` (said, with a value that may be none, or unknown), each
  state type has one builder that must be given every member, and `unknown` is derived from them, so the two cannot
  disagree.
- The member is additive. It changes no other member's value or meaning, costs no device call, and emits no event of
  its own beyond those where `unknown` itself changes.
- Commands, `desired` and settling do not read it.
- A client that shows the current state may ignore it. A client that records or compares must not take a named
  member as a change.
- The type and its OpenAPI field are shared (`Unknown` in `platform-core`, `FieldSpec.unknownMembers()` in the
  starter). A new device service follows this rule with them.

## Consequences

- A reader of history needs no timer and no knowledge of how a service reads its device.
- Every new `reported` member must answer when it is known, and is tested unread, read as empty and read as a value.
- A service written without the member is taken at its word: everything it shows is said.
- Some answers depend on what the service itself did before a restart (the title of a stream it started). Those are
  unknown, not empty, while what was there before the restart is still there.
