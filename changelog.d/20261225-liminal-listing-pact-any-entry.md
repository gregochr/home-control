### Tests — liminal's listing pact asks that one entry names its client

The command listing interaction in liminal's external pact now uses an `arrayContains` matcher: one of the entries
must carry a `clientId`, rather than every entry.
