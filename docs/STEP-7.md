# Step 7: alerts, backups and the real-device smoke tests

PLAN §9 decided the shape (a dead man's switch on healthchecks.io, a nightly backup without secrets). This is the
detail. The step was to follow 9 as a whole. **Only the smoke tests need 9 finished**, so 7.1 and 7.2 are built while
CineLight (9h) waits for liminal to be live; 7.3 stays last, before the nit sweep (7a). **Reviewed adversarially
(2026-12-26); the findings are folded in.**

| PR | What | Needs |
|---|---|---|
| 7.1 | `scripts/watch.sh`, its units, how `release.sh` copies it, tests, SETUP | A healthchecks.io check (owner) |
| 7.2 | `scripts/backup.sh`, its units, tests, SETUP; the watch checks its age | A second check, a place off the box (owner) |
| 7.3 | The smoke tests | 9h, and the owner in the house |

## 1. What was checked on the box (2026-12-26, read-only)

- `GET /actuator/health/liveness` answers 200 on all four apps' loopback ports.
- `GET http://127.0.0.1:8000/api/custom-variable/deck_sync_ts/value` answers the bare number, seconds old.
- `GET http://127.0.0.1:8000/int/export/full?format=json-gz` answers Companion's **own full export**, as the UI's Export
  button makes it: 250 KB, under a second, `type` `full`, with pages, connections, surfaces and variables. So the backup
  needs neither root nor a copy of Companion's live database, and what it saves is what the UI imports.
- `curl`, `jq`, `rsync` and `python3` are installed; `age`, `restic` and `sqlite3` are not.
- Another project on the box already runs a nightly backup by a systemd timer, as the deploy user, with an off-box
  `rsync`. This follows the same shape. That project once had 132 nights of a job that failed and told nobody, hence
  2.4.

## 2. The watch (7.1)

A systemd timer (`OnCalendar=*:0/5`, `AccuracySec=10s`) runs `/opt/home-control/watch.sh` every 5 minutes as the deploy
user (in the `docker` group, so no sudo). If every check passes it pings; otherwise it does not, and healthchecks.io
alerts after the grace (period 5 minutes, grace 13, about 18 minutes after the last good ping: with a grace of 10, two
missed pings would be a race). So the box being off, the network being down and the watch itself being broken all alert
too.

1. **Liveness:** each deployed app answers 200 within 5 s on loopback. The apps are those in `release.json`, so a
   redeploy from before `admin-app` does not fail for ever.
2. **Restarts:** a container's `RestartCount` rose by 3 or more in the last hour. Samples (time, container id, count)
   are kept in a state file: those of the last hour, and the newest one before it as a **baseline**, so that a restart
   seen just inside the hour is still counted. A baseline more than 600 s older than the hour (two runs) is dropped, so
   that restarts from when the watch was not running are not charged to this hour. The rise is the **sum of the
   increases between consecutive samples** whose later one is within the hour: `docker compose restart` puts the count
   back to 0 under the same id, so a lower count means a start from 0. A new container id starts afresh, so a deploy is
   not a crash. **Once tripped it goes on failing for 30 minutes**, or the window could move on before the grace runs
   out and nothing would be sent. An unreadable state file is replaced, and says so.
3. **Freshness:** `deck_sync_ts`, `sonos_sync_ts` and `hue_sync_ts` are each a whole number, no more than 300 s old and
   no more than 60 s in the future. A device that is off does not alert, because its stream is still fresh.

**The backup has a check of its own** (from 7.2), because healthchecks.io sends only when a check changes state: sharing
one, a backup that is overdue would hide a service that dies later. The watch pings the second check while the last good
backup is under 36 hours old and, when a place off the box is set (section 3), the last copy there under 8 days 12 hours
(the other machine may be asleep or away, and the half day keeps the alert out of the night). A missing marker counts as
too old. The backup job never judges itself: it only writes markers.

Each check has its own address file. One that does not exist means "not set up": that check is skipped, the journal says
so, and `release.sh` prints it. So installing 7.2 before its timer sends no false alert.

All checks run even when one has failed. A failed run posts its **reason codes** (`liveness:sonos-service`,
`stale:hue_sync_ts`) to the check's `/log` address, which does not count as a ping, so the owner can see why. Codes come
from a fixed list: never a value, room, address or response body. The journal gets the same line.

- **A ping address is a secret:** `/opt/home-control/secrets/hc-ping-url` (and `hc-ping-url-backup`), 0400, read into a
  variable and given to `curl` on standard input (`-q -f -K -`), never on a command line, in the journal or in an error.
  A badly formed or group-readable file fails the unit. An address the site refuses is logged as `ping-refused`.
  Only status 200 with the body `OK` counts as arrived: healthchecks.io answers 200 to an address it does not know
  (`OK (not found)`) and to a ping it ignores (`OK (rate limited)`).
- A good deploy may miss one or two pings, which the grace covers. One that fails and rolls back can take longer and
  alert, which is right. There is no "pause" to forget.
- Runs cannot overlap: a oneshot unit with `TimeoutStartSec=90` and every call bounded.
- **Alerts go by e-mail** unless the owner adds the phone app or another channel in healthchecks.io.

## 3. The backup (7.2)

A timer runs `/opt/home-control/backup.sh` nightly at 02:30, `Persistent=true`, as the deploy user, with `umask 077`.

- **What:** Companion's full export, `config.yaml`, `release.json`, `compose.images.yaml` and a note of Companion's
  version, in one dated `tar.gz`. **Never `secrets/`:** the files are named one by one, so nothing is swept in.
- **Checked before it counts:** the export unzips, parses, has `type` `full`, at least one page and one connection, and
  the variables the deck uses. Those names come from the adapter's own `GET /v1/variables`; `companion/variables.txt`
  holds only the example house's. If the adapter does not answer, the fixed names (`deck_*`, `*_link`, `*_sync_ts`) must
  do. `/int/export/full` is Companion's own and undocumented, so an upgrade may break it: then there is no new marker,
  and the watch alerts.
- **One release:** the three files are copied while holding `deploy.sh`'s lock (waited for up to 60 s, held for the
  copies only), and `release.json`'s images must be those in `compose.images.yaml`, or the run fails.
- **Written whole or not at all:** built in a temporary directory on the same disk, renamed into place, then the
  marker. A failure leaves every earlier backup and the old marker alone. The next run removes what a killed one left.
- **Tried again:** it waits up to 5 minutes for Companion (a catch-up run may start before it at boot), and a failed run
  is retried twice, 15 minutes apart (`Restart=on-failure` with a start limit).
- **Kept:** 14 nights and 8 Sundays. Only files matching the script's own name pattern are ever deleted, and none until
  tonight's is in place.
- **Where:** `/var/lib/home-control-backup`, the units' `StateDirectory` (0700): the archives in `backups/`, the markers
  `last-backup` and `last-copy` (each a time) beside it, and `last-copy.of`, which backup the last copy was made of.
- **Off the box:** `backup.sh --copy`, on a timer of its own at 03:00 and every 4 hours after, because the other machine
  is often asleep at 02:30. It does nothing once the latest backup has gone, so a run before 02:30 does not use up the
  day. `rsync` over SSH goes to the place named in `/opt/home-control/backup.env` (not in the repo: it names a machine).
  **The far side is never pruned** and `--delete` is never passed.
- **A place being set:** `backup.env` holds one `COPY_TO=[user@]host:path` line, read as data, besides blank lines and
  comments. The watch reads the file itself: any other line, or a file it cannot read, counts as a place being set, so a
  wrong one fails the copy and its age alerts. With no place set there is no off-box check, and the journal says so.
- **Bounded:** `TimeoutStartSec=10min` on both units (a oneshot has no limit by default), `rsync --timeout`, and SSH
  with `BatchMode=yes` and `ConnectTimeout`. SETUP covers the key and the known host, since a unit cannot answer a
  prompt.
- The export holds connection passwords, so backups are 0600 in a 0700 directory, and never enter this repo.
- **Restore** is written in SETUP and rehearsed once in 7.3. In order: Companion at the version noted, **its
  `/etc/companion/config.yaml` with the loopback address first** (without it, Companion's API is open to the LAN), then
  the import in its UI (it **replaces** what is there). Then what a backup leaves out on purpose and a deploy cannot
  start without: the Hue key by the link button and the `gh` token. Then `config.yaml` and a deploy, and last the ping
  addresses, `backup.env`, the SSH key and the units.

## 4. Getting them onto the box

- `release.sh` copies `watch.sh` and `backup.sh` with `deploy.sh`. **Which files a tag has is decided on the Mac, from
  the tag** (`git cat-file -e`, as `admin-app` is), file by file: a tag from before one of them must still redeploy, and
  on the host a failed download cannot be told from a file that never existed.
- Only the download is all or nothing. The files are then moved one at a time, so the new ones go **before**
  `compose.yaml` and `deploy.sh`, each keeps a `.previous`, and each has its own message for a failed move. A redeploy
  of a tag from before these files leaves the installed ones as they are.
- **The units are templates** (`home-control-watch@.service` with `User=%i`), so the deploy user's name is not in the
  repo and the installed files are never edited. They live in `scripts/systemd/`. The owner installs them once with
  sudo, from SETUP, and `release.sh` says when an installed one differs from the release's: it never runs sudo.

## 5. Tests

As `deploy.test.sh`: fake `docker`, `curl`, `rsync` and clock on `PATH`, run by `run-all.sh` in CI, plus ShellCheck and
`systemd-analyze verify` on the units. Each must fail with its rule removed:

- every check failing alone, and two together, sends no ping and the right codes;
- a restart count over an hour old, a new container id, **the same id going 5, 0, 3**, restarts spread over 55 minutes
  still failing long enough to alert, a broken state file; ages at, just under and just over a limit; a time in the
  future; an empty and a non-numeric variable;
- a backup that is overdue stops only its own ping; a check with no address file is skipped and said;
- the ping address is in no argument list, output or log, on success and on every failure;
- the backup: a truncated export, a wrong `type`, a missing variable, a full disk, a failed rename and a failed
  `rsync` each leave the old backups and the right markers; Companion slow to start; real names that are not the
  example's; deletion spares files that are not its own; nothing from `secrets/` is in the archive;
- `release.sh`: tags with neither file, one and both; a failed move at each step.

`systemd-analyze verify` checks that the scripts exist, so CI puts stand-ins at their paths first.

## 6. The smoke tests (7.3, with the owner)

Planned in detail when 9h is done. They cover, on the real devices: each deck button, a wake and a sleep in liminal,
CineLight's lights for a film, a speaker and the bridge switched off and on, a service killed while playing, the
alert arriving when a service is stopped, and a restore. Nothing audible runs without the owner's word.

## 7. What the owner does

1. Create two checks on healthchecks.io, the services' and the backup's (both period 5 minutes, grace 13), and put each
   ping address in its secret file. A new check never alerts before its first ping, so see that both turn green.
2. Say where the off-box copy goes. The default is the Mac that already takes the other project's backups.
3. Install the units (sudo commands in SETUP), then stop one service for 25 minutes to see the alert.

## 8. Left out

- liminal and CineLight: each is its own app in its own repository. An alarm clock that is down matters, so
  liminal gets a check of its own after go-live, planned there.
- Metrics, dashboards and log shipping (the event history in `docs/BACKLOG.md` covers the last).
