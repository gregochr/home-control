### Added — liminal's read of the command listing is verified

`pacts/external/liminal-sonos-service.json` now includes `GET /v1/commands?resource=rooms/lounge`, which liminal
uses to see whether another client has paused a room, and `SonosExternalPactTest` verifies it against the running
service. No API change.
