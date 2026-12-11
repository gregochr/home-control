### Fixed — a test request could be answered by another process's loopback listener (found by the H6e.2 loops)

On macOS a socket bound to `127.0.0.1` can share its port number with one bound to the wildcard, and a connection to
`127.0.0.1:port` goes to the more specific one. The tests that start a service on port 0 took the wildcard; a loopback
listener in another test JVM that was given the same port number then received the request and never answered it, and
`WholeApplicationTest` hung for about ten minutes inside `HttpClient.send`. The hue, sonos and starter modules now have a
test `application.properties` with `server.address=127.0.0.1` (the deck's own `application.yaml` already binds loopback),
so every Spring test server listens on loopback only and a future test cannot forget it. `LoopbackBinding` (core test
fixtures) proves it, and one real-server test per module uses it. The requests keep a `NETWORK` timeout as a hang
guard; the retry that turned a timeout into an empty answer is gone, so a failed request fails the test with its cause.
Test code only; the services still bind as configured.
