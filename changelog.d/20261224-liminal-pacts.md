### Added — liminal's new pacts with sonos-service and hue-service are verified (step 9g, L2)

`pacts/external/liminal-sonos-service.json` and `liminal-hue-service.json` now cover what liminal calls on
home-control: both catalogues, the snapshots, `GET /v1/state`, favourite plays with their 404, 409 and 503, `unmute`,
the volume and light writes and reading a command's outcome. `SonosExternalPactTest` and `HueExternalPactTest` verify
them against the running services. `docs/SETUP.md` §5 gains the firewall rules for a client in its own Docker network.
No API change.
