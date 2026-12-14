### Fixed — `HouseholdLocksProbe` branch coverage no longer depends on the schedule

`HouseholdLocksProbeTest` now covers every branch of the probe itself: no lock for the player, a lock with nothing queued, and a lock with a parked thread, for the coordinator, volume and volume-write maps. Before, some branches were reached only by other tests' polling loops, so the class's 90% branch rule failed on some runs.
