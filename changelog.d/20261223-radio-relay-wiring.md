### Added — Radio that survives cut connections (step 11b)

sonos-service now uses the relay from step 11a. A radio favourite's station address is learned from the speaker while
it plays; once the station is judged suitable the room is moved to the relay, and later plays go there from the
start. Anything the relay cannot serve well plays directly, as before, and a room on the relay is moved back to its
station if the audio stops, joins keep failing, or the speaker cannot connect. The service hands rooms back when it
stops, and recovers rooms left on the relay when it starts. `household/home` reports `relay` (`on`, `off` or
`unreachable`), and the service's own moves appear as `reload` commands. New optional settings:
`sonos.relay.enabled` (default true) and `sonos.relay.port` (default 8791), which needs a firewall rule
(`docs/SETUP.md` section 5).

A move or play through the relay that fails leaves the room playing its station directly; a room that a failed call
leaves stopped is started again, up to five tries, unless someone has stopped or changed it meanwhile. Recovering
from a failed call, nothing more is sent once a room has been commanded or regrouped.

platform-core: `CommandQueues.enqueue` can tell its caller when a command is accepted.
