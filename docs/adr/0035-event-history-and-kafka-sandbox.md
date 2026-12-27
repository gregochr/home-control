# ADR-0035: Event history is a table fed from SSE; Kafka is a learning sandbox outside the platform

## Status

Accepted, 2026-12-16, by the owner, in a planning conversation about Kafka as an event bus.
Notes: this replaces the first version of this ADR, merged the same day, which planned a Kafka `event-bridge`
module after v1. Nothing had been built. Neither the history client nor the sandbox exists. The history client is
planned for after v1; the sandbox is optional (`docs/BACKLOG.md`).
Amended 2026-12-27 (owner): the history client is built straight after music sources, before v1. The plan is
`docs/STEP-13.md`.

## Context

Each service streams its changes on `GET /v1/events` (ADR-0008): a snapshot first, then full `state` events per
resource, `occurrence` and `command` events, ordered by `seq` within an `epoch`, resumable from a 1,000-event ring.
Each subscriber has its own queue, so a client never receives an event from before it subscribed. Nothing keeps
history: a client that was away gets a new snapshot, not what happened in between.

The owner asked whether Kafka should be the event bus, partly to learn it for work. Working it through:
- The house is level-triggered. Sonos and Hue clients act on current state, and a snapshot is always enough for
  them. The deck, CineLight and liminal need the present, not the past.
- Three SSE clients (deck-adapter now, liminal and CineLight in step 9) are far inside the services' limit of 32
  subscribers. Fan-out is not a problem the house has.
- History does matter for things that happen once and leave no state: a doorbell press, a door opening, counting
  heating hours, and debugging ("why did the lights come on at 3 a.m.?"). Those arrive with future services.
- Kafka's strength, many independent consumers each replaying a durable log at their own pace, is not a need here.
  Putting a broker in the house would add a stateful component, and making a live client depend on it would mean
  the deck stops updating when the broker is down.

## Decision

- **History is a table fed from SSE, built after v1** (owner, 2026-12-16). A small client follows the services'
  `/v1/events` like any other client and writes each event to SQLite (or Postgres), keyed by service, resource,
  `epoch` and `seq`. Queries are plain SQL. It covers Sonos and Hue state, and what the deck, liminal and CineLight
  did: their commands reach it as `command` events carrying the caller's `clientId`, so the clients need no change.
  A future heating service joins by being one more stream, and its temperature history is what an optimum-start
  heating planner would learn from. The device services and the existing clients do not change, and it is
  optional: if it is down, nothing in the house stops. It needs a STEP plan and the repository's full gates.
- **Kafka is a learning sandbox, outside the platform.** It lives in its own folder or repository with its own
  throwaway compose file: one Apache Kafka broker in KRaft mode bound to `127.0.0.1`, and a read-only SSE client
  that produces the house's real events to topics for experiments (keys and partitions, consumer groups and
  rebalances, compaction, at-least-once resume and duplicates, Kafka Streams). It is not in `compose.yaml`, no
  client depends on it, home-control's gates do not apply to it, and it can be deleted at any time.
- **Live clients stay on SSE, and commands stay on REST** with 202 and an outcome (ADR-0005).
- **No home-control client may depend on a message broker** without a new ADR justified on the house's needs, not
  on learning.

## Options considered

- **A history table fed from SSE, plus a Kafka sandbox (chosen).** It meets every need the house can name, adds
  nothing to run until history is needed, and keeps the learning where its cost does not touch the house.
- **A Kafka `event-bridge` module in the platform (the first version of this ADR).** Durable, replayable history
  and real practice, but a broker to run, back up and alert on, held to the full gates, for a need a table meets.
  Rejected.
- **deck-adapter (and later clients) consuming Kafka.** The event-backbone pattern from work, but the most-used
  client would depend on the least necessary component, and events would pass through three ordering layers
  (`seq`, the bridge's resume, partitions). Rejected.
- **The services publish to Kafka themselves.** Every device service gains a hard dependency. Rejected.
- **No history until a device needs it** (the doorbell, say). Fine for today's devices, but the owner wants the
  record of what the house and its clients did, and the heating planner will need months of data before it starts.
  Rejected in favour of building it after v1.

## Consequences

- Good:
  - the platform stays as it is: no new stateful component, no new failure mode for the deck;
  - a record of what the house and each client did, from soon after v1, and the data a heating planner needs;
  - Kafka can still be learnt on the house's real event stream, at no cost to the house.
- Bad:
  - the sandbox is not held to the gates, so lessons from it are not production evidence;
  - a table has one reader pattern (queries), not independent consumers with their own offsets.
- Risk: the history client records what SSE shows. SSE merges a resource's pending `state` events only for a
  subscriber that is behind (ADR-0008), so the history is complete while the client keeps up, and samples during
  bursts or across a resume that falls back to a snapshot. Occurrences are never merged, but one sent while the
  client was away and outside the ring is lost; a doorbell that must not miss a press needs more than this.

## Related

- ADR-0001 (services never call each other), ADR-0005 (commands), ADR-0008 (the event stream).
- `docs/BACKLOG.md`, "Event history and a Kafka sandbox".
- CLAUDE.md, "Out of scope for v1".
