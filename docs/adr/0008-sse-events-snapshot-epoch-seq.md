# ADR-0008: Server-sent events: snapshot first, epoch and seq, resume

## Status

Accepted, 2026-12-05, by planning (`CLAUDE.md`, "State out"; `docs/PLAN.md` §3.4). "Replay only within the buffer"
came from Codex's review of PR #3; the single ordered subscriber queue and `seq` under the state-store lock from
the second review (2026-12-05); the per-address cap from the API review.

Notes: matches the code (`EventLog`: a 1,000-event ring, at most 32 subscribers; `Subscriber`: a 256-entry queue;
the starter's SSE endpoint with an 8-per-address cap and a 15 s heartbeat). The only client today is planned:
deck-adapter (step 5a).

Amended 2026-12-10 (H5 design review, `docs/H5-REVIEW.md` D14): an occurrence's `data` always carries a `name`
(required in the envelope schema), and `catalogue-changed` is a platform constant rather than a string each service
writes. An occurrence a client must not miss across a reconnect is also recorded in state, because occurrences are
not replayed past the 1,000-event ring and a snapshot does not repeat them.

## Context

Clients need current state and every change to it: the deck must reflect a press made in the Sonos app; liminal
must see a stream drop. Polling would load the devices' services for nothing and still miss changes between polls.
Clients disconnect (restarts, network blips, deploys) and must catch up without missing a change and without
trusting a partial replay. The service restarts too, and a client must notice that its view belongs to an old
process.

## Decision

- **`GET /v1/events`** is a server-sent event stream with one envelope defined in `platform-core`:
  `{"type","service","resource","seq","epoch","ts","data"}`, with four types: `snapshot` (every resource's state;
  it opens every stream), `state` (the full state of one resource, never a delta), `occurrence` (something that
  must not be merged; first `catalogue-changed`) and `command` (an outcome). A JSON Schema for it is committed.
- **`seq`** increases per service; **`epoch`** is a random id that changes when the service restarts. Each event's
  SSE id is `<epoch>-<seq>`. Every event gets its `seq` and enters the ring under the state-store lock, so `seq`
  order is delivery order. Ordering is per service only.
- **Resume**: a `Last-Event-ID` is replayed from the 1,000-event ring only if its epoch is current and everything
  after it is still in the ring. Anything else (an old epoch, an evicted `seq`, a malformed id, a `seq` ahead) gets
  a fresh snapshot. A partial replay is never sent.
- **Slow consumers**: each subscriber has one ordered queue of 256 entries; a new `state` event replaces that
  resource's pending one. A full queue or a 30 s stall disconnects it, and it gets a snapshot on reconnect. At most
  32 subscribers, and 8 from one address. A comment heartbeat every 15 s goes through the same queue.
- A `state` event is emitted only when the resource's state actually changes (Sonos repeats radio metadata every
  10 s).

## Options considered

- **SSE with snapshot, epoch and seq (chosen).** Plain HTTP, works through every proxy and with curl, one direction
  is all clients need, and resume is a header. Cost: the ring, the per-subscriber queue and the resume rules are
  platform code to get right.
- **Polling `GET /v1/state`.** Simple, but either slow or wasteful, and it misses short-lived states.
- **WebSockets.** Two-way, which nothing needs; harder to test and to debug with curl.
- **Webhooks to clients.** The service would need to know its clients and retry deliveries; the boundary is the
  wrong way round.
- **Deltas instead of full resource state.** Smaller events, but a missed or coalesced delta corrupts the client's
  view; full state makes coalescing and resync trivial.
- **Partial replay from an older `seq`.** Rejected: it would leave the client silently stale (Codex, PR #3).

## Consequences

- Good: a client's view is always one snapshot plus later events; "a snapshot after `Last-Event-ID` means you
  missed events" is the only rule a client needs.
- Good: coalescing per resource bounds memory per subscriber whatever the event rate.
- Bad: gaps in `seq` are normal for a subscriber (coalescing), so a client cannot use `seq` to detect loss; only a
  snapshot says so.
- Bad: a resumed client learns it is caught up only at the first heartbeat queued behind the replay; there is no
  end-of-replay marker.
- Risk accepted: no cross-service ordering; a combining client must not need it.

## Related

- `docs/PLAN.md` §3.4 and §3.7; `docs/STEP-2.md` 2a ("State store and event log") and 2c (`GET /v1/events`);
  `docs/STEP-5.md` 5a ("Resume, epoch and ordering").
- ADR-0004, ADR-0012, ADR-0016.

## Amendment, 2026-12-28: a heartbeat says the service's time

Each heartbeat is followed, in the same write, by a comment of its own: `:ts <time>`, UTC with three decimals, from the
clock that stamps events, read and queued under the state store's lock. It means every event of the service from before
that time is ahead of the line, or replaced by a newer `state` event that is. A client that records what it hears (the
history, STEP-13) can then say how far it has really heard, however late it reads the line.

To keep that true, a new `state` event that replaces a queued one also drops the heartbeats queued behind the replaced
one. The opening heartbeat says the time the snapshot or replay was taken.

Rejected: the client's own clock with a rule for stalls (leave heartbeats out after a long silence). After a freeze the
bytes already buffered look as fresh as live ones, so it can claim time that nobody heard. Rejected too: putting the
time on the heartbeat line itself, as a client that compares the whole line would no longer know it.

The change is additive: the heartbeat line is byte for byte what it was, and the new line is a comment, which a client
ignores unless it wants it.
