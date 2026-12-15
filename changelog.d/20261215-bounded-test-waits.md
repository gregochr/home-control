### Tests — every wait in a test is bounded

Tests no longer wait forever on a future or a thread: `join()` calls go through the new `Bounded` helper (or
`orTimeout`), so a hang fails in seconds instead of timing out the build, and under mutation testing it is a failed
assertion rather than TIMED_OUT. The starter's `pit` profile now sets `home.test.patience=3` like every other module,
and a new test kills the `signalIdle()` mutant in `ResourceQueue.enqueue`, which the timeouts had been hiding.
