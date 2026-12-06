### CI — PIT runs as parallel shards

The single 30-minute PIT job could not hold the growing run. PIT now runs as one shard per module (`platform-core`,
`platform-spring-boot-starter`) and two for `hue-service` (the `bridge` package, and everything else), 45 minutes
each, with the same mutators, threshold, exclusions and threads, each checking the threshold on its own. A gate job
named `Mutation testing (PIT)` (the required check) fails unless every shard succeeded or the change was docs-only.
New root-pom properties `pit.targetClasses` and `pit.excludedClasses.extra` let the command line pick a shard's
classes; their defaults leave a local run unchanged. The "rest" shard sets `failWhenNoMutations=false` until step 3b
adds packages outside `bridge`.
