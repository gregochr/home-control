### Added — music-service, the owner's list of things to play (step 12.3b.1)

A new module on port 8785 that serves `music/music.yaml`: the entries and how the list stands (`ok`, `stale` or
`incomplete`, with each mistake's line and a fixed reason) as resources with state and events, `GET /v1/entries/{key}`
and `GET /v1/catalogue`. A change to the file is picked up without a restart once two reads running agree, and a wrong
file keeps the last good list and never makes the service unhealthy. It plays nothing and takes no commands. It is not
in `compose.yaml` or the image pipeline yet (12.3b.2). `global-player` stations are now an item in platform-core;
sonos-service still refuses them (400).
