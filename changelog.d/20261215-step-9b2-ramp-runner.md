### Added — the ramp runner (step 9b2)

`platform-core` gains the ramp lane of a resource's queue and the runner that drives it: an installed ramp
(`Outcome.Ongoing`), its internal points issued on the shared scheduler with `tryLock` only, the watch and the
nudge/rebase paths, `DELETE` with a hold for a gliding device, and the `ramp` state member kept through every state
path and cleared on shutdown. `Prefer: wait` on a ramp answers 202 `running` with `Preference-Applied: wait` once the
ramp is installed. The starter builds the runner only when a service supplies a `RampPacer`; neither service does
yet, so both run unchanged and no ramp can be created.

Review fixes: the runner never waits for a queue lock and never loses a wake; a ramp past its commit point ends and
is never replaced (`conflict`, `ramp-ending`); a sweep by a command spares ramps accepted after it; nudge marks are
made when the nudge runs and always given back; a nudge never moves a ramp that is still pending; an idempotent
re-post is answered while the device is offline; `Prefer: wait` reports whether the ramp installed.

PR review fixes: a queued ramp command swept by supersession leaves no pending entry (a re-post is a fresh command) and
a cancel mark already recorded still decides its outcome; a nudge that settles between the install's member read and
the ramp becoming visible gives its mark back (the install re-checks after publishing, and a nudge's follow-up now
reads the holders after its own queue has published).
