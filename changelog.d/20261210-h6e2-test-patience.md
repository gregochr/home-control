### Changed — test patience in one place (H6e.2, D6)

`TestPatience` now has four named values and every real wait in the five modules uses one of them instead of a number:
`PATIENCE` (`-Dhome.test.patience`, 20 s by default, 3 s under PIT), `NETWORK` (`max(PATIENCE, 8 s)`, so 8 s under PIT
and 20 s by default), `READS` (`max(2 s, PATIENCE / 10)`, replacing `PolledTicker.READ_PATIENCE` and a copy in
`SseSessionsTest`) and `SOCKET` (a fixed 20 s for a timeout handed to the code under test and for a fake server's holds).
A literal that is a manual-clock value, a hang guard or a bound on CPU work stays, named, with a comment saying why it is
not patience. A wait whose passing path includes a real production period gets the period as a floor (the starter's
`WatchdogThreadTest` waits `PATIENCE` plus the watchdog period; `NotifyServerFactoryTest` waits `NETWORK` plus the
server's 5 s). `Eventually` moves into the core fixtures (the sonos and deck copies are deleted), and `FakeSpeaker.close()`
now opens every gate a request holds on, whoever made it. Test code only; no behaviour or API change.
