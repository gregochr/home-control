### Changed — commands reach the ledger through their context (H6c.2, D3 second half); fixed — B8

A command now reaches the applied ledger, `clearSettling` and the sweep of older commands through
`ExecutionContext.ledger()` (`CommandLedger`, `platform-core`), which the queues fill in when they start a command.
Every `Supplier<CommandQueues>` and `ObjectProvider<CommandQueues>` in the Sonos and Hue command classes and beans is
deleted, and so are the lazy executor beans' queue parameters; `SonosCommands` and `HueCommands` keep the queues for
`enqueue`. `CommandQueues` does not implement the interface, and a context made without queues carries a ledger that
throws. The supersession methods are provisional until D13. ADR-0003, PLAN section 3.3 and AGENTS.md are updated.

Fixed (H5 finding B8): a regroup made in the Sonos app between a volume command reading the topology and taking the
volume lock of that group's coordinator could let two commands for one room hold different locks, so an older write
could land after a newer one, because the volume lock is keyed by a coordinator an outside regroup can change. Every
volume write (`set-volume`, the steps, each member of a `group-volume`, each room of a play's volume) is now one atomic
step under a per-player volume-write lock: the check for a newer write, the device call and the record. The shape is
unchanged and there is no new outcome for `set-volume` or the steps; `group-volume` keeps the `group-changed` it
already ended with when its group changed under T.
