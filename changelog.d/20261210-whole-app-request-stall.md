### Fixed — a test request to the running service could be answered by another process (found by the H6e.2 loops)

On macOS a socket bound to `127.0.0.1` can share its port number with one bound to the wildcard, and a connection to
`127.0.0.1:port` goes to the more specific one. `WholeApplicationTest` and `ShutdownOrderTest` start the service on
port 0 with no address, so it took the wildcard; a loopback listener in another test JVM that was given the same port
number then received the request and never answered it, and the test hung for about ten minutes inside `HttpClient.send`.
Both now start the service with `--server.address=127.0.0.1`, so the kernel sees the clash and gives out another port. A
new test fails if the service is bound to the wildcard. The requests keep a `NETWORK` timeout as a hang guard; the retry
that turned a timeout into an empty answer is gone, so a failed request now fails the test with its cause. Test code
only; the services still bind as configured.
