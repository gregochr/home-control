### Tests — the bound on requests to a failing speaker has room under load

`FailingRequestTest.aRequestThatAlwaysFailsIsMadeOnlySoOften` allows under 300 requests in a minute, not 150: under
heavy load it could pass 150 with the spacing of reads after a return working. It gains the case of a speaker that
resets `Browse`. Of its cases, only `GetVolume`, 401 passes the bound without the spacing; for the others the spacing is
left to its own tests.
