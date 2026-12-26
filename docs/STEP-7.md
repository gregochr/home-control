# Step 7: alerts, backups and the real-device smoke tests

PLAN §9 decided the shape (a dead man's switch on healthchecks.io, a nightly backup without secrets). This is the
detail. The step was to follow 9 as a whole. **Only the smoke tests need 9 finished**, so 7.1 and 7.2 are built while
CineLight (9h) waits for liminal to be live; 7.3 stays last, before the nit sweep (7a).

| PR | What | Needs |
|---|---|---|
| 7.1 | `scripts/watch.sh`, its systemd units, tests, SETUP section | A healthchecks.io check (owner) |
| 7.2 | `scripts/backup.sh`, its systemd units, tests, SETUP section; the watch checks the backup's age | Somewhere off the box (owner) |
| 7.3 | The smoke tests | 9h, and the owner in the house |

## 1. What was checked on the box (2026-12-26, read-only)

- `GET /actuator/health/liveness` answers 200 on all four apps' loopback ports.
- `GET http://127.0.0.1:8000/api/custom-variable/deck_sync_ts/value` answers the bare number, seconds old.
- `GET http://127.0.0.1:8000/int/export/full?format=json-gz` answers Companion's **own full export**, as the UI's Export
  button makes it: 250 KB, under a second, `type` `full`, with pages, connections, surfaces and variables. So the backup
  needs neither root nor a copy of Companion's live database, and what it saves is what the UI imports.
- `curl`, `jq`, `rsync` and `python3` are installed; `age`, `restic` and `sqlite3` are not.
- Another project on the box already runs a nightly backup by a systemd timer, as the deploy user, with an off-box
  `rsync`. This follows the same shape. That project once had 132 nights of a job that failed and told nobody, hence 2.4.

## 2. The watch (7.1)

A systemd timer runs `/opt/home-control/watch.sh` every 5 minutes as the deploy user (in the `docker` group, so no
sudo). If every check passes it pings; otherwise it does not, and healthchecks.io alerts after the grace (period 5
minutes, grace 10). So the box being off, the network being down and the watch itself being broken all alert too.

1. **Liveness:** each of the four apps answers 200 within 5 s on loopback.
2. **Restarts:** no container's `RestartCount` rose by 3 or more in the last hour. Samples (time, container id, count)
   are kept in a state file and those older than an hour dropped. A new container id starts a new count, so a deploy is
   not a restart. An unreadable state file is replaced, and says so.
3. **Freshness:** `deck_sync_ts`, `sonos_sync_ts` and `hue_sync_ts` are each a whole number, no more than 300 s old and no
   more than 60 s in the future. A device that is off does not alert, because its stream is still fresh.
4. **The backup (from 7.2):** the last good one is under 36 hours old, and the last off-box copy under 8 days (the
   other machine may be asleep or away). The job never judges itself: it only writes markers.

All checks run even when one has failed. A failed run posts its **reason codes** (`liveness:sonos-service`,
`stale:hue_sync_ts`) to the check's `/log` address, which does not count as a ping, so the owner can see why. Codes come
from a fixed list: never a value, room, address or response body. The journal gets the same line.

- **The ping address is a secret:** `/opt/home-control/secrets/hc-ping-url`, 0400, read into a variable and given to
  `curl` on standard input (`-K -`), never on a command line, in the journal or in an error. A missing, badly formed or
  group-readable file fails the unit.
- A deploy may miss one or two pings (it waits up to 180 s), which the grace covers. There is no "pause" to forget.
- Runs cannot overlap: a oneshot unit, with a 90 s limit and every call bounded.
- **Alerts go by e-mail** unless the owner adds the phone app or another channel in healthchecks.io.

## 3. The backup (7.2)

A timer runs `/opt/home-control/backup.sh` nightly at 02:30, `Persistent=true`, as the deploy user, with `umask 077`.

- **What:** Companion's full export, `config.yaml`, `release.json` and `compose.images.yaml`, in one dated
  `tar.gz`. **Never `secrets/`:** the files are named one by one, so nothing is swept in.
- **Checked before it counts:** the export unzips, parses, has `type` `full`, at least one page and one connection, and
  every variable in `companion/variables.txt` (copied beside the script). `/int/export/full` is Companion's own and
  undocumented, so an upgrade may break it: then there is no new marker, and the watch alerts.
- **Written whole or not at all:** built in a temporary directory on the same disk, renamed into place, then the
  marker. A failure leaves every earlier backup and the old marker alone.
- **Kept:** 14 nights and 8 Sundays. Only files matching the script's own name pattern are ever deleted, and none until
  tonight's is in place.
- **Off the box:** `rsync` over SSH to the place named in `/opt/home-control/backup.env` (not in the repo: it names
  a machine). If it is not set, or fails, the local backup still counts, and the off-box marker is left to age.
- The export may hold connection passwords, so backups are 0600 in a 0700 directory, and never enter this repo.
- **Restore** is written in SETUP, step by step, and rehearsed once in 7.3: import the export in Companion's UI (it
  **replaces** what is there), put `config.yaml` back, make the Hue key again with the link button.

## 4. Getting them onto the box

`release.sh` copies `watch.sh`, `backup.sh` and `variables.txt` with `deploy.sh`, under the same rules (all or nothing,
the old one kept). The unit files live in `scripts/systemd/`. The owner installs them once with sudo, from SETUP, and
`release.sh` says when an installed unit differs from the release's: it never runs sudo. A redeploy of a tag
from before these files leaves the installed ones as they are.

## 5. Tests

As `deploy.test.sh`: fake `docker`, `curl`, `rsync` and clock on `PATH`, run by `run-all.sh` in CI, plus ShellCheck and
`systemd-analyze verify` on the units. Each must fail with its rule removed:

- every check failing alone, and two together, sends no ping and the right codes;
- a restart count over an hour old, a new container id, a broken state file; ages at, just under and just over a limit;
  a time in the future; an empty and a non-numeric variable;
- the ping address is in no argument list, output or log, on success and on every failure;
- the backup: a truncated export, a wrong `type`, a missing variable, a full disk, a failed rename and a failed
  `rsync` each leave the old backups and the right markers; deletion spares files that are not its own; nothing from
  `secrets/` is in the archive.

## 6. The smoke tests (7.3, with the owner)

Planned in detail when 9h is done. They cover, on the real devices: each deck button, a wake and a sleep in liminal,
CineLight's lights for a film, a speaker and the bridge switched off and on, a service killed while playing, the
alert arriving when a service is stopped, and a restore. Nothing audible runs without the owner's word.

## 7. What the owner does

1. Create a check on healthchecks.io (period 5 minutes, grace 10) and put its ping address in the secret file.
2. Say where the off-box copy goes. The default is the Mac that already takes the other project's backups.
3. Install the units (one block of sudo commands in SETUP), then stop one service for 20 minutes to see the alert.

## 8. Left out

- liminal and CineLight: each is its own app in its own repository. An alarm clock that is down matters, so
  liminal gets a check of its own after go-live, planned there.
- Metrics, dashboards and log shipping (the event history in `docs/BACKLOG.md` covers the last).
