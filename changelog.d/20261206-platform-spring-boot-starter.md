### Added — platform-spring-boot-starter

The Spring Boot starter every device service will use. Two auto-configurations: the web one (problem JSON for every
error, the Host and Origin gate, the 16 KB body limit, the client label and one log line per request, liveness
wired into Boot's health probes, platform defaults for virtual threads, shutdown timeouts and ECS JSON logging) and
the service one, which switches on when an application declares a `ServiceDescriptor` and adds the command queues,
the state store and the shared `/v1` endpoints: `state`, `events` (server-sent events, resumable, at most 32
streams and 8 per remote address), `commands/{id}` and `commands`, with `Prefer: wait` answered as in docs/PLAN.md
section 3. A service supplies a `CommandExecutor` and a `FamilyProjection`, and registers its resources.

platform-core gained what the starter needs: `StateStore.snapshot()`, `OutcomeStore.recent(...)` for the command
listing, and public wire shapes in `EventCodec` so REST and event JSON cannot drift apart.

Build configuration to note: the starter's `pit` profile sets `failWhenNoMutations=false`. PIT excludes the whole
`org.gregochr.home.platform.web` package (its behaviour is proved by the Spring tests, which are tagged `spring`),
so the starter has no mutants, and PIT would otherwise fail on that. platform-core's 85% threshold is unchanged.
The starter's tests also set `spring.test.context.cache.pause=never`, because a service's lifecycle is one-way.
