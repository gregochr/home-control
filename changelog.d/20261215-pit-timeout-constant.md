### Changed — PIT's timeoutConstant is 12 s

The shared `pit` profile sets `timeoutConstant` to 12000 ms (default 4000), so mutants that only "died" by timing
out on a loaded machine are no longer counted as kills by accident. Thresholds and exclusions are unchanged.

The longer limit exposed seven hue-service bridge mutants that had only "died" by timing out. New tests kill them:
`BridgeHealth` timeouts that must not force a reconnect, `EventBuffer.end` waking a blocked waiter (on a
`BlockingWaiter`), `BridgeMonitor` ticks skipping a same-named worker still running, and `StreamSession` ending a
connection after a refused or foreign-bridge full read, on a forced reconnect, and closing its stream. `FakeStream`
gains `awaitClientGone(Duration)`, because the JDK test server itself closes a response after 5 s, which had looked
like the client closing it.
