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

Review fixes: multipart parsing is off and the container's form cap is 16 KB, so neither bypasses the body limit
(an overflow is 413 even when it escapes a filter); a new event stream after shutdown starts is 503
`shutting-down`; the health exemption is an exact match on the raw URI; the framework's 503 stays 503 and 429 stays
429; the Host check ignores one trailing dot, judges the server name as well as the header, and a
`home.allowed-hosts` entry with a port fails startup; a request that fails in the chain is logged as 500.
