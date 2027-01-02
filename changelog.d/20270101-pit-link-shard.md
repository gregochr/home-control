### Changed — sonos-service PIT runs in one more shard again

The `sonos-service-link` PIT shard reached its 45 minute limit, so the `S*` and `Mdns*` classes of `upnp.link` have a shard of their own, `sonos-service-link-s`, about half the work by time. The other classes of the package, and any new one not so named, stay in `sonos-service-link`. The same classes are mutated, each in one shard, with the same settings, threshold and limit.
