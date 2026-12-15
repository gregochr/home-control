### Changed — The 7a leftovers: typed OpenAPI, a miss limit on favourite re-reads, a clearer lock-wait problem

Both services' committed `openapi.json` now describe every command's request body and the `reported` and `desired`
state of each kind of resource, so a generated client gets field types (the wire does not change). `reported` and `pendingCommandId` are nullable as they are on the wire, and rules the
service enforces (`on` false with a brightness, a transition with a position) are written as `not` clauses, and a JSON null counts as absent, as it does to the service. A test checks every
request body against its schema and the service's own validation. A favourite alias
that is not found asks for a re-read of the favourites at most once every 30 seconds. A play's lock-wait timeout
names the room and the favourite. `HouseholdFinder` has one constructor and an explicit "no player check" value in
place of a null. `docs/NITS.md` is empty: every item is fixed or ticked with the reason.
