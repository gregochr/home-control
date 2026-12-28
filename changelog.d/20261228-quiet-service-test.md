### Fixed — a test that could lose the end of a stream

`StreamResumeQuietServiceTest` could close its fake service's `HttpExchange` while the opening heartbeat was still being
written. The exchange's stream is not thread-safe, so the heartbeat could go out in place of the chunk that ends the
stream, and the test then waited for ever for the drop. Writes and the close now take turns.
