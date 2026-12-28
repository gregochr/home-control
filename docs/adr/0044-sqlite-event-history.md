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
  migration tool; an ArchUnit rule) and the `sqlite-jdbc` driver in runtime scope at Spring Boot's version. Every
  statement is a compile-time constant with bound values. WAL, `synchronous=FULL`, `busy_timeout` 5 s,
  `journal_size_limit` 64 MB.
- **An event and the stream's position are one transaction**, so a crash replays and never skips. There is no queue in
  memory. A thinned ramp state waiting to be written is in the file too (`held`), in the same transaction.
- **The file says it is ours** (`application_id`). A file that is corrupt or another program's is left alone and never
  retried. It is never deleted or replaced.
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
- Three additions to the table of STEP-13 section 4: `held` (so a kill does not lose the count of what was thinned),
  `schema_meta`, and `latest.epoch` with `latest.reported_at` (to know whether a resource has been seen in this run, and
  `not_before`).

## Related

- ADR-0035, ADR-0008. `docs/STEP-13.md` section 4.
