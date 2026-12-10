### Changed — `online` and `gone` are reserved members of `reported` (H6b, D1 and D2)

Every resource's `online` now means "commands can work", and each service folds its own vetoes into it. A Sonos room
or household whose speaker refuses the API now reports `online: false` (it reported true before; the flag stays as a
diagnostic). A Hue bridge whose app key was refused (`keyRejected`) reports `online: false` on `bridge/home` and its
rooms and zones, and its commands get 503 at enqueue, from the same source. `GoneState` moved to `platform-core`, and
the schema and PLAN section 3.4 document both members and the `home` status-resource rule (ADR-0004, amended). The
deck reads only `online` and `gone`: its Sonos `apiDisabled` special case is gone.
