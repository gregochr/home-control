### Fixed — flaky `SubscriberTest.anIdleSubscriberIsNeverClosedByTheStallCheck`

The test advanced the manual clock ten minutes in one step while the subscriber's real sender thread delivered the 15 s heartbeat on real time, so the synchronous stall checks could see a 30 s "stall" and close the subscriber (it failed PIT's baseline run). It now advances one heartbeat interval at a time and waits for each heartbeat to be delivered first. `RecordingSubscriber` gains `heartbeats()`. Test-only; `Subscriber` is unchanged.
