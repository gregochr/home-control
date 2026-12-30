### Changed — the history's store takes the service's time, and says why a stream was paused

Ahead of the history's app: when a stream was last heard now comes from the service's heartbeat and never from the
history's own clock, a stream paused by a disk trouble gives that as its gap's reason, a skipped event has the reason
`fault`, and the free-space floor can be configured. Nothing follows the streams yet, so nothing runs differently.
