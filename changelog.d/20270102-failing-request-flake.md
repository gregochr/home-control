### Tests — a sonos-service test of a failing speaker no longer fails by timing

`FailingRequestTest` asserted that a round of events had gone through in one order, which thread timing did not always
allow. The assertion is gone; the spacing of reads after a return is held by `ReturnReadsTest`. The backlog records
what a speaker that keeps failing one request still costs.
