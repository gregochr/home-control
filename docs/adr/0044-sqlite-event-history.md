# ADR-0044: The event history is SQLite in its own module, and a roll-back leaves a newer file alone

## Status

Accepted, 2026-12-27, by planning (`docs/STEP-13.md`, reviewed through two lenses before the first PR).
Notes: only the store is built (13b.1a). The app that follows the streams, the API, retention and the nightly copy are
13b.1b and 13b.2. The database's writable mount, the platform's first, comes with 13b.3.

## Context

ADR-0035 decided the history is a table fed from the event streams. It left open which database, how the position
survives a crash, and what a release that is rolled back does with a schema written by the newer one. The box is small,
the writer is one process, and the queries are a person's.

## Decision

- **SQLite, one file, in the `history` module's `store` package**, with `java.sql` only (no Spring Data, Spring JDBC or
  migration tool; an ArchUnit rule) and the `sqlite-jdbc` driver in runtime scope, at version 3.55 (pinned in the root
  pom) until Spring Boot manages 3.55 or later (the pin is for CVE-2026-119373, -119374, -119379 and -119586). Every
  statement is a compile-time constant with bound values. WAL, `synchronous=FULL`, `busy_timeout` 5 s,
  `journal_size_limit` 64 MB.
- **An event and the stream's position are one transaction**, so a crash replays and never skips. There is no queue in
  memory. A thinned ramp state waiting to be written is in the file too (`held`), in the same transaction.
- **The file says it is ours** (`application_id`). A file that is corrupt or another program's is left alone and never
  retried. It is never deleted or replaced, and it is first looked at read-only; where a journal left by a kill keeps
  that look from answering, the file's own header decides. A new one is created `0640`.
- **A change is judged by member of `reported`, and the service says what it does not know.** A restarted service has
  not read everything yet, and null also means empty, so no timer can tell the two apart. `reported.unknown` names the
  members not known yet: they say nothing and keep their last value. Every other member is said, null and missing
  included. A difference is live only if the report of the resource directly before it, in the same unbroken stream,
  said the member; every other is a change found late (`event.found`: each member with its own last moment, or null),
  dated by when the stream was last heard before the chain first broke. That moment is kept per member, so no gap
  number or clock is needed. A service that sends no `unknown` is taken at its word. The rules are in
  `docs/STEP-13.md` section 4.
- **Errors are called by what they are.** Only the free-space floor and SQLite's "full" are `disk-low`; the other
  errors that trying again can cure are `cannot-write`; corrupt and foreign files are `bad-file`; everything else is
  `fault`.
- **Schema changes are numbered steps**, each with its `PRAGMA user_version` in one transaction. They only add, and
  each records in `schema_meta.oldest_writer` the oldest schema version whose app may still write. An older app that
  finds a newer file it may not write reports `schema-newer`, reads no events and leaves the file alone.

## Options considered

- **SQLite (chosen).** A file, no server, plain SQL on the box, a copy is a backup. Needs a native library in the
  image and one writer at a time.
- **Postgres.** A second stateful container to run, back up and watch for one writer. Rejected.
- **H2 or another JVM database.** No command-line tool on the box, and no case for it over SQLite. Rejected.
- **Flyway or Liquibase.** A dependency and its own table for a handful of additive steps. Rejected.

## Consequences

- Good: plain SQL answers any question; a roll-back cannot damage what a newer release wrote.
- Bad: a release that must change a table's meaning cannot, without a new ADR: steps only add.
- Additions to the table first planned: `held` (so a kill does not lose the count of what was thinned),
  `schema_meta`, `event.found`, and what `latest` keeps to judge each member (`silent`, `unsure`, `broke`, `epoch`,
  `ramping`).
- Bad: until a service sends `unknown`, what it has not read after a restart is taken as cleared, and then as changed
  live when it is read.

## Amendment, 28 Dec 2026: what the app needs of the store

- **Last heard is never the store's clock.** A heartbeat carries the service's own time (ADR-0008's stream), or
  none, and then last heard stands still. A heartbeat read late would otherwise claim a stretch nobody listened to.
  The time sets last heard even when it is earlier than the last event's `ts`: on one connection that only happens
  when the service's clock stepped back, and holding the later time would leave what was not heard after the step
  outside every gap. (The design for 13b.1b had the opposite rule, and it was dropped for this reason.)
- **A paused stream can say why** (`pausing`), though it lost nothing itself, so its gap is not called
  too far behind when the disk was the cause.
- **A new gap reason, `fault`**, for an event skipped because the store cannot take it. It is a value in the `gap`
  table's text column, so the schema does not change.
- The free-space floor is a setting, 5 GB unless configured.
- **A gap over a clock set back has no end** (`clock-moved-back`, `gap.to_ts` null). Swapping the two ends, as the
  first store did, made a range that looked exact and was not. It is told by a snapshot earlier than last heard, or,
  within one run of the store, by the service's time running more than a minute short of the monotonic ticker's.
  Every gap has `resumed_ts`, the snapshot's time, and nothing found after such a gap is dated from before it. A
  clock set back while the history was restarted, with the snapshot still later than last heard, cannot be told.
  While connected, a time more than a second earlier than last heard forgets every moment kept for the service, and breaks nothing, as nothing was missed.
- The `gap` table is changed in place, in schema step 1, with no migration: no database is live anywhere yet. This is
  the one exception to "steps only add".

## Related

- ADR-0035, ADR-0008. `docs/STEP-13.md` section 4.
