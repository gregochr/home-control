### CI — sonos-service's PIT run is four shards

`sonos-service-rest` had grown too big for its job: 37 minutes on one run, and over the 45-minute limit on another.
The `command` package, about half of its mutants, now has its own shard, `sonos-service-command`. A second root-pom
property, `pit.excludedClasses.extra2`, lets `rest` leave out two packages; it matches no class by default. Mutators,
threshold, exclusions, threads and the time limit are unchanged, and every class is still mutated in exactly one shard.
