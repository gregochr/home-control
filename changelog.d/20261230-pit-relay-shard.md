### Changed — sonos-service PIT runs in one more shard

The `sonos-service-rest` PIT shard reached its 45 minute limit, so `relay` and `device` have a shard of their own, `sonos-service-relay`. The same classes are mutated, each in one shard, with the same settings and threshold.
