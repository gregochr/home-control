### Added — the store of the event history

A new module, `history`, holds the database of step 13: SQLite, with each event and the stream's position saved in one
transaction, gaps wherever the house was not listened to, changes found after a restart marked as found, and running
ramps thinned. Nothing follows the streams yet, so nothing runs differently.
