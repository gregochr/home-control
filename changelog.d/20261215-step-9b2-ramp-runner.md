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

Second review of the mark fixes: the install's follow-up for a nudge that settled before the ramp showed is the nudge's
own follow-up (rebase to what it applied, gated by the mark), so it can no longer erase a rebase; marks are given back
only by the ramp that holds them; a dropped nudge releases its mark after its queue has published; a nudge that
started on a member after the install read it is marked after the ramp is published.

A nudge followed up late never rolls a ramp back to an older level: the ramp keeps the settle stamp of the newest nudge it
rebased to (the order the writes reached the devices, not the order they were accepted), and a nudge that settled
earlier only gives back its mark.

Every rebase of a ramp (a nudge's, a member's report, the ramp's own report) carries a settle stamp through the
ledger call, so none can move a ramp back past a later one.
- The stamped rebase is no longer on the public `CommandLedger`: it is package-private on `RampLink`, so no caller outside the queues can pass a made-up settle stamp.
- Codex review round: `appliedSequence` counts cross-resource writes; the install reconciles nudges that settled in its window; noop ramps end without the pacer and a failed end fails at its grace on the runner's wake; the stuck-lock fallback fences the running point; a wait never answers `queued` once the ramp is installed; `DELETE` holds a glide that has a point in flight.
- The install's reconcile of nudges that settled in its window also covers a starter that recorded no member sequences (the floor is the ramp command's own sequence); the starter must read `appliedSequence` before the members' levels.
