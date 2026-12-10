### Changed — commands reach the ledger through their context (H6c.2, D3 second half); fixed — B8

A command now reaches the applied ledger, `clearSettling` and the sweep of older commands through
`ExecutionContext.ledger()` (`CommandLedger`, `platform-core`), which the queues fill in when they start a command.
Every `Supplier<CommandQueues>` and `ObjectProvider<CommandQueues>` in the Sonos and Hue command classes and beans is
deleted, and so are the lazy executor beans' queue parameters; `SonosCommands` and `HueCommands` keep the queues for
`enqueue`. `CommandQueues` does not implement the interface, and a context made without queues carries a ledger that
throws. The supersession methods are provisional until D13. ADR-0003, PLAN section 3.3 and AGENTS.md are updated.

Fixed (H5 finding B8): a regroup made in the Sonos app between a volume command reading the topology and taking the
volume lock of that group's coordinator could let two commands for one room hold different locks, so an older write
could land after a newer one. `set-volume` and the volume steps now read the room's group again once the lock is held
and retry once on the new coordinator, then end `conflict` `group-changed`; `group-volume` ends `group-changed` with
nothing written if its group changed. A window of microseconds between that check and the write remains and is
documented. No API shape change.
