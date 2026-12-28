### Changed — the event streams' heartbeats say the time

Each heartbeat is followed by a comment line, `:ts 2027-01-10T08:00:15.000Z`, the service's time when it was queued:
every event of the service from before then has been sent ahead of it. The heartbeat line is unchanged, and a client may
ignore both. A periodic heartbeat is left out if a newer state event replaces one queued ahead of it.
