### Added — platform-core foundations (step 2a)

The Spring-free base every device service shares, in `platform-core`:
- **Identity and problems:** `ResourceKind` and `ResourceId` (`hue:rooms/lounge`), and the `ProblemType` enum with every slug and status from `docs/STEP-2.md`, the `urn:home-control:problem:<slug>` type URIs, `Problem` and `CommandRejectedException`.
- **Time and liveness:** a `Scheduler` seam over `ScheduledExecutorService`, a `LivenessRegistry` of computed checks, and a `Watchdog` that evaluates every 5 s and halts through a `Halter` after 60 s of continuous failure, logging the reason at ERROR first.
- **Text:** `DeviceText.sanitize`, which strips control characters, bidi overrides and `$(` and cuts on a code-point boundary.
- **State and events:** `StateStore` with one global lock that emits a `state` event only when the state changes, an event log with a 1,000-event ring and exact resume rules (a replay only inside the ring, otherwise a snapshot), and `Subscriber` with a 256-entry coalescing queue, heartbeats through the same queue, a 30 s stall limit and a limit of 32 subscribers.
- **Wire format:** `EventCodec` over a Jackson 3 `JsonMapper` and the committed `schema/event-envelope.schema.json` for all four event types, validated in tests with networknt `json-schema-validator` 3.0.6.
- **Test fixtures jar:** `ManualClock`, `ManualScheduler` and `RecordingSubscriber`, published as a `test-jar` that holds only the `testing` package.
- **Build:** the `Dockerfile` builds with `-DskipTests` instead of `-Dmaven.test.skip=true`, so the fixtures jar exists for the services' test-scoped dependency. An ArchUnit rule fails the build if any test calls `Thread.sleep`.
