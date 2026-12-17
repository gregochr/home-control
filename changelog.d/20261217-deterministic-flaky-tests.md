### Tests — three flaky tests made deterministic

`RampStarterTest` (the "ends once" tests) no longer subscribes before a trigger steps the manual clock, so a delivery in
flight cannot be seen as stalled and close the subscriber; `PusherTest` waits for Companion to be reported down instead
of reading it right after the fake saw the call; `StreamHardeningTest`'s reconciliation tests run without a probe, so
one cannot take the bridge offline in the middle of a forced reconnect. Backlog: the compose healthcheck's idle CPU.
