### Added — CineLight's pact with hue-service is verified

`pacts/external/cinelight-hue-service.json` (catalogue, state, scene recall, snapshot, restore, a restore with no
snapshot, a recall while the bridge is offline and a recall of an unknown scene) is written by CineLight's consumer
test and verified by the new `HueExternalPactTest` against the running hue-service. CI's pact-delete step does not
touch the folder, and the verifier does not ignore a missing pact. No API change.
