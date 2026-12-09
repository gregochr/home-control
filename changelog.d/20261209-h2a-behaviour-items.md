### Fixed — sonos-service: three behaviour items from the 4c review, and the problem type asserted on every API error test

- **A per-room volume cap with no value** (`sonos.max-volume-per-room.<room>:` with nothing after it) stopped start-up with a `NullPointerException` that did not say which room. It now fails at config binding with `sonos.max-volume-per-room.<room> has no value: it must be from 0 to 100`.
- **`RoomStates.refresh` published the catalogue before a new room's state**, so a client that read `GET /v1/catalogue` and then `GET /v1/rooms/<new room>` in that instant got a 503. It now publishes every room's state first, then makes the catalogue visible, then sends `catalogue-changed`; a reader that finds a room in the catalogue always finds its state. A new test checks the catalogue after every call the assembler makes to its sink.
- **Shutdown order** (the link stops scheduling, then the queues stop accepting, then the unsubscribes, then the listener) was only tested for its second half. `ShutdownOrderTest` wraps the link in a spy, notes what a command enqueued at each of the three calls is told, and fails if `stopScheduling` runs after the queues refuse commands.
- Every API error test in sonos-service and hue-service that checked only the status (bad body, not JSON, unknown name, offline, the unknown-room cases on the topology endpoints) now also checks `application/problem+json` and the problem `type`.

### Changed — tests: mutation-score headroom

The hue-service `catalogue` package is at 100% (was 94%: `CatalogueBody` had no test of its content at all) and the sonos-service `link` shard has more headroom (`SonosLink`, `Recovery`, `Lane`, `Bootstrap`, `HouseholdFinder`). No production code changed for these.
