### Tests — a flaky sonos-service test of a failing speaker is removed

`FailingRequestTest.aSpeakerThatResetsWhatItsOwnEventsAskForIsAskedOnlySoOften` is removed, with the code that held an
answer back for it: it failed by thread timing, and it stayed green with the spacing of reads after a return taken out.
The spacing is guarded by `ReturnReadsTest` and by the `GetVolume`, 401 case of `aRequestThatAlwaysFailsIsMadeOnlySoOften`,
which now also covers a speaker that resets its favourites. The backlog records what such a speaker still costs.
