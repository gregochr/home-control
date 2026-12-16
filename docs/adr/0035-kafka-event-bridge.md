# ADR-0035: A Kafka event bridge, as a client of the services

## Status

Accepted, 2026-12-16, by the owner (Kafka as an event bus, for learning; the placement and shape below were
proposed by planning in the same conversation). Notes: after v1, not built. It needs a STEP plan and reviews before
any code (`docs/BACKLOG.md`).

## Context

Each service streams its changes on `GET /v1/events` (ADR-0008). The stream opens with a snapshot and then sends full
`state` events per resource, `occurrence` and `command` events, all ordered by `seq` within an `epoch`. A resume
from `Last-Event-ID` works only while the ring still holds it. Nothing keeps that history: a client that was away
sees only the present.

The main driver is learning. The owner wants hands-on practice with Apache Kafka for work, and the house's
event streams are a good teaching dataset: keyed, ordered per resource, stateful, and with real duplicate, restart
and merge edge cases. On engineering merit alone, this house does not need a broker. SSE already gives live push,
a snapshot first and a resume; the real gap is durable history and replay. A small history table fed from SSE
would close that gap with nothing new to run (see "Options considered"). Kafka is chosen because it teaches what
the table cannot, at a cost the house can absorb, and only because it can be removed without loss.

The platform's rules constrain where it can go:
- services never call each other, and anything that combines devices is a client (ADR-0001);
- the house must keep working when an optional part is down;
- everything runs on one small host, with `network_mode: host`.

## Decision

- **Kafka sits behind a new client, `event-bridge`, never inside a device service.** The bridge follows each
  service's `/v1/events` like any other client and produces to Kafka. sonos-service and hue-service do not change,
  and they keep no Kafka dependency.
- **Topics per service and kind:**
  - `<service>.state` is compacted and keyed by resource (`rooms/office`), with the full state as the value. It is
    the durable form of `GET /v1/state`.
  - `<service>.events` holds every envelope, keyed by resource so that per-resource order holds, with time-based
    retention.
  - `<service>.commands` holds command outcomes, keyed by command id.
- **Ordering and duplicates:**
  - the key gives per-resource order, and each record carries `epoch` and `seq` as headers;
  - the bridge is at-least-once: on restart it reads its last `epoch-seq` back from Kafka and resumes with
    `Last-Event-ID`;
  - a fresh snapshot (a new epoch, or an evicted seq) is published as one `state` record per resource;
  - consumers drop a record whose `(epoch, seq)` is not newer than the last one they applied for that resource.
- **Existing clients are unchanged.** The deck, admin-app, CineLight and liminal stay on REST and SSE. Kafka is
  additive, so if it is down, nothing in the house stops; the bridge reconnects and resumes.
- **Commands never go through Kafka.** They stay REST with 202 and an outcome (ADR-0005). Kafka is for state and
  history, not control.
- **Runtime:** one Apache Kafka broker in KRaft mode (no ZooKeeper) in `compose.yaml`, bound to `127.0.0.1`, with
  memory and disk limits.
- **Tests:** a Pact message consumer test for the bridge against both services' event contracts, plus Testcontainers
  Kafka for the producer and for the resume and duplicate paths. The repository's gates apply in full.
- **First consumer:** an event history store ("when were the lights on last week?"). A Kafka Streams "movie mode"
  and the Apple Home bridge are later candidates.

## Options considered

- **The bridge as a client (chosen).** It keeps ADR-0001, needs no change in the services, and Kafka stays optional.
  The cost is a hop: an extra process, and a second copy of the event order to reason about.
- **The services publish to Kafka themselves.** This is lower latency, and it is exactly-once friendly with
  transactions. But every device service gains a hard dependency and new failure modes. Rejected.
- **Kafka replaces SSE for clients.** Every client would change, the deck path would gain a broker, and an outage
  would stop the house. Rejected.
- **Redpanda instead of Kafka.** It is lighter and speaks the Kafka API, but the goal is learning Apache Kafka
  itself. It stays available if memory is tight.
- **No bus: SSE plus a history table (the simpler option, rejected for learning reasons only).** A small client
  follows both `/v1/events` streams and writes each record to SQLite or Postgres. That gives durable history
  ("when were the lights on last week?") and replay for new consumers by reading the table, with one table, plain
  SQL and no new container. Joins such as a "movie mode" can be a client that follows two streams and keeps a
  little state. For a house of this size it is the better engineering choice. It is rejected only because it
  teaches nothing about partitions, consumer groups, offsets, compaction or Kafka Streams. If learning Kafka stops
  being a goal, or the broker costs more than it teaches, this is the option to fall back to, and the bridge's
  Kafka output can be swapped for a table without touching the services or any other client.

## Consequences

- Good:
  - a durable, replayable history of every state change and command outcome;
  - new consumers can be added without touching the services;
  - real practice with partitioning, keys, compaction, offsets, consumer groups and idempotent consumers.
- Bad:
  - another stateful container to run, back up and alert on (step 7's alerting must cover it);
  - roughly 1–1.5 GB of memory on the host;
  - history kept on disk is personal data about the household, so retention is set deliberately and the broker is
    bound to loopback.
- Kafka must stay optional. No client may depend on Kafka alone for something the house needs. If one ever
  would, for example an Apple Home bridge that reads only from Kafka, that is a new decision with its own ADR,
  justified on engineering merit rather than on learning.
- Risk: the bridge reports what SSE showed, and SSE merges pending `state` events for a slow subscriber (ADR-0008),
  so the history can miss intermediate states. Records are state samples, not every transition.

## Related

- ADR-0001 (services never call each other), ADR-0005 (commands), ADR-0008 (the event stream).
- `docs/BACKLOG.md`, "Kafka event bridge".
- CLAUDE.md, "Out of scope for v1".
