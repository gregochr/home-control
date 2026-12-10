### Fixed — StreamBackoffTest join-timeout flake (test only)

`StreamBackoffTest.aJoinThatTimesOutOpensNoNewConnectionAndRecordsNoProgress` failed about once in 400 runs under
load (and in PIT's coverage run, after 8 s). The test sent the snapshot, whose announcement the test's listener
holds, and only then waited for the idle watch. The loop schedules that watch when the response headers are
answered, and the JDK client may answer the headers on the same virtual thread that is delivering the held body, so
the watch could be scheduled only after the hold was over. The test now waits for the idle watch before it sends the
snapshot. No production code changed.
