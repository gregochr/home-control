# First deploy and hardware session (Friday 2026-12-11)

The runbook for deploying `sonos-service`, `hue-service` and `deck-adapter` to the box and testing them on the real
speakers, bridge and Stream Deck. Background for each step is in [SETUP.md](SETUP.md); the numbered hardware checks
are in [STEP-4.md](STEP-4.md) (4e) and [STEP-5.md](STEP-5.md) (5d). The code side of 4e and 5d moved ahead of 5c for
this session (owner, 2026-12-10); the hardware checks themselves stay with the owner.

Who does what: every command that starts with `sudo` is the owner's. Everything else is run on the box over Tailscale
SSH as the deploy user. Claude runs only the read-only checks in step 6.

**Scope of the hardware steps.** Hue: the **Lounge zone only** (key `lounge`). Never `all-off`, and no command on any other
room or zone. Sonos: the **Lounge** room (key `lounge`), plus one other room only for the group check, and only if the
owner agrees that room may play. A step that would touch anything else is skipped on purpose.

Paths below assume `/opt/home-control`. `sha-1234567` stands for the tag chosen in step 2.

## 1. Prerequisites (owner, sudo)

Skip what is already done; each line names the SETUP section.

| Item | Check | SETUP |
|---|---|---|
| Companion installed, deck found (udev) | `systemctl is-active companion`, the deck's keys are lit | 1, 2 |
| Companion bound to `127.0.0.1` | `ss -ltn \| grep ':8000'` shows `127.0.0.1:8000` | 6 |
| The deploy folder | `ls -ld /opt/home-control` is owned by the deploy user | 4 |
| The Hue app key | `sudo ls -ln /opt/home-control/secrets/hue.app-key` shows mode `-r--------`, owner `10001` | 4 |
| `gh` 2.49+ and `jq` | `gh --version` is 2.49 or newer (from GitHub's apt repository, not Ubuntu's 2.45) and `command -v jq` prints a path | 7 |
| Docker for the deploy user | `docker info > /dev/null && echo ok` prints `ok` (else `sudo usermod -aG docker $USER`, log in again) | 9 |
| The `gh` token | `ls -l /opt/home-control/secrets/gh-token` shows mode `-r--------` | 7 |
| ufw, with the Sonos rules | `sudo ufw status verbose` lists 8781 (LAN, tailscale0), 3400/tcp (speaker subnet), 1905/udp (LAN) and 8782, and no rule for 8000 or 8783 (mDNS needs no rule of its own) | 5 |

Turn ufw on last, with a **second SSH session open** that you keep until the first one has reconnected (SETUP 5 gives
the order). Then `/opt/home-control/config.yaml` (SETUP 8): copy `config.example.yaml`, set `hue.bridge-ip` and
`hue.bridge-id`, and `chmod 0644` it. Leave the `deck` section as in the example for now.

## 2. Pick the tag and make the packages public

**Alternative: `scripts/release.sh`.** After section 1, the owner can run `scripts/release.sh` on the Mac instead of
sections 2 to 5b: it tags, publishes, waits for the packages to be made public and deploys over ssh. Choose minor or
patch: a `v0.x` tag keeps the OpenAPI check advisory, and only `v1.0.0` starts enforcement. The manual steps below stay
as the fallback.

Staged, as the manual runbook is: run `HC_MODULES="hue-service sonos-service" scripts/release.sh` for stage A (it tags
the release, so the tag exists before stage B). After pinning the keys and filling in the `deck` section, stage B is
`scripts/release.sh --redeploy vX.Y.Z` with `HC_MODULES` unset: it finishes the same release and deploys all three.

If a deploy rolls back, the rollback ran with the new `compose.yaml`. The script keeps the files it replaced as
`compose.yaml.previous` and `deploy.sh.previous` in `/opt/home-control` and prints how to put them back:
`cd /opt/home-control && mv compose.yaml.previous compose.yaml && mv deploy.sh.previous deploy.sh`.

Find the newest `main` commit whose Image workflow succeeded (owner, from any machine with `gh` logged in):

```bash
gh run list --workflow=image.yml --branch main --limit 5 --json headSha,conclusion,displayTitle --jq '.[] | "\(.headSha[0:7]) \(.conclusion) \(.displayTitle)"'
```

Expected: lines of `<7 hex> success <title>`. The tag is `sha-` plus the first `success` line's seven characters. A
`v*` tag is fine for the first deploy if it is `v0.x` (the OpenAPI check stays advisory until `v1.0.0`).

The three packages are private until made public (github.com, the owner's profile, **Packages**, each of
`home-control-sonos-service`, `home-control-hue-service` and `home-control-deck-adapter`, **Package settings**,
**Change visibility**, **Public**). Check each from a machine that is not logged in to GHCR:

```bash
for m in sonos-service hue-service deck-adapter; do docker buildx imagetools inspect ghcr.io/gregochr/home-control-$m:sha-1234567 | sed -n '1,3p'; done
```

Expected: a `Name:`, `MediaType:` and `Digest: sha256:...` for each, with no "unauthorized" or "not found". A "not
found" means that module's Publish job did not run for that commit; pick another commit.

## 3. Fetch the files onto the box

Use the full 40-character commit sha of the commit from step 2 (`git rev-parse` or the workflow run page). Read
`deploy.sh` once; it runs no `sudo`.

```bash
cd /opt/home-control && for f in compose.yaml scripts/deploy.sh config.example.yaml; do curl -fsSL -o "$(basename "$f")" "https://raw.githubusercontent.com/gregochr/home-control/<full commit sha>/$f"; done && chmod 0755 deploy.sh && ls -l compose.yaml deploy.sh config.example.yaml
```

Expected: three files listed, `deploy.sh` executable. Check compose parses: `docker compose -f compose.yaml config --quiet && echo ok`
prints `ok` (it needs `config.yaml` and `secrets/hue.app-key` to exist).

## 4. Stage A: hue and sonos

```bash
HC_MODULES="hue-service sonos-service" /opt/home-control/deploy.sh sha-1234567
```

Expected, in order: `hue-service sha-1234567 is sha256:...`, `hue-service attestation verified`, the same for
`sonos-service`, `deploying sha-1234567`, container lines, and last `sha-1234567 is live`. Check:

```bash
cat /opt/home-control/release.json | jq '{version: .current.version, modules: (.current.images | keys), previous}'
```

Expected: `"version": "sha-1234567"`, modules `["hue-service", "sonos-service"]`, `previous` is null, or the earlier hue-only release.

**Pin** (SETUP 8). Read both catalogues:

```bash
curl -s http://127.0.0.1:8782/v1/catalogue | jq '{zones: [.zones[] | {key, id, name}], scenes: [.scenes[] | {key, id, name, group}], unresolved}'
```

```bash
curl -s http://127.0.0.1:8781/v1/catalogue | jq '{rooms: [.rooms[] | {key, id, name}], favourites: [.favourites[] | {key, id, name, playable}], households, unresolved}'
```

Expected: a zone with key `lounge` and a room with key `lounge` (if a key differs, use the real one everywhere below).
Copy their ids into `config.yaml`: `hue.pins.zones.lounge`, `sonos.pins.rooms.lounge`, and the ids of any scene and
favourite you will use (`hue.pins.scenes`, `sonos.pins.favourites`). Set `sonos.default-coordinator: lounge`. Then fill
in the `deck` section (SETUP 8): `variables.sonos-rooms: [lounge]`, `hue-zones: [lounge]`, and any pinned scene keys in
`hue-scenes`. Restart to pick up the pins (a config edit does not recreate a container, so `up -d` would not):

```bash
cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml restart hue-service sonos-service
```

Check `unresolved` is empty in both catalogues again.

## 5. Stage B: all three

### 5a. Optional rollback drill (STEP-5 check 10)

This proves, on the real box, that a release that adds `deck-adapter` and fails its start-up checks rolls back
without it. It only works now, before `deck-adapter` has ever been deployed: re-running the same tag later changes no
image, so `up -d` would not restart anything. Set a wrong Companion URL (the adapter refuses any host but `127.0.0.1`):

```bash
sed -i 's|^  companion-url: .*|  companion-url: http://localhost:8000|' /opt/home-control/config.yaml
```

```bash
/opt/home-control/deploy.sh sha-1234567
```

Expected: attestation lines, `deploying sha-1234567`, then a failure line for `deck-adapter` (restarting or not
healthy), `sha-1234567 FAILED`, `rolling back to sha-1234567`, `removed deck-adapter: not in the previous release`,
`restoring hue-service sonos-service`, and last `ERROR: ... rolled back to sha-1234567, which is healthy`, exit code 1.
Check:

```bash
docker ps --format '{{.Names}}' | sort
```

Expected: the hue and sonos containers, and no `deck-adapter`. `release.json` still holds the two modules. Now put the
right URL back and carry on:

```bash
sed -i 's|^  companion-url: .*|  companion-url: http://127.0.0.1:8000|' /opt/home-control/config.yaml
```

If the drill does not roll back as above, stop and tell Claude what it printed; do not carry on to 5b.

### 5b. Deploy all three

```bash
/opt/home-control/deploy.sh sha-1234567
```

Expected: attestation verified for all three, `sha-1234567 is live`. `release.json` now lists three modules and
`previous` is the stage A release:

```bash
jq '{version: .current.version, modules: (.current.images | keys), previous: .previous.version}' /opt/home-control/release.json
```

Create the Companion variables (SETUP 10), then check none is left over:

```bash
curl -s http://127.0.0.1:8783/v1/variables | jq -r '.variables[].name'
```

```bash
curl -s http://127.0.0.1:8783/v1/variables | jq -r '.variables[] | select(.status != "ok") | "\(.name) \(.status)"'
```

Create each name from the first command in Companion (**Variables → Custom variables**, empty default). Wait up to a
minute; the second command must then print nothing.

## 6. Read-only checks (Claude, over SSH)

Liveness on all three:

```bash
for port in 8781 8782 8783; do printf '%s ' "$port"; curl -s http://127.0.0.1:$port/actuator/health/liveness; echo; done
```

Expected: `{"status":"UP"}` for each.

Sonos household:

```bash
curl -s http://127.0.0.1:8781/v1/state | jq '.resources["household/home"].reported | {online, playersFound, discovery, apiDisabled, eventsSilent, unresolved}'
```

Expected: `online: true`, `playersFound` the number of speakers, `apiDisabled: false`, `eventsSilent: false` (see SETUP 8
if not), `unresolved: []`.

Hue bridge:

```bash
curl -s http://127.0.0.1:8782/v1/state | jq '.resources["bridge/home"].reported'
```

Expected: `online: true` and **no** `tlsFailed: true` (else SETUP 8, "If the bridge's certificate is rejected").

The deployed release:

```bash
jq '.' /opt/home-control/release.json
```

Expected: three images, each `ghcr.io/gregochr/home-control-<module>@sha256:<64 hex>`.

Memory and processes (each container's limit is 512 MiB and 512 processes):

```bash
docker stats --no-stream --format 'table {{.Name}}\t{{.MemUsage}}\t{{.MemPerc}}\t{{.PIDs}}'
```

Expected: each service roughly 150 to 350 MiB (under about 70 percent) and well under 200 PIDs. If one is near its limit
(over 85 percent or close to 512 PIDs), do not raise the limit on the box: tell Claude, who raises it in `compose.yaml`
in a PR. A container that keeps restarting with exit code 137 was killed for memory.

Log scan for identifiers (counts only; each must be `0`):

```bash
cd /opt/home-control && for m in sonos-service hue-service deck-adapter; do printf '%s: ' "$m"; docker compose -f compose.yaml -f compose.images.yaml logs --no-color "$m" | grep -v '127\.0\.0\.1' | grep -c -E 'RINCON_[0-9A-Fa-f]+|uuid:|https?://[^ "]*[0-9]'; done
```

That pattern looks for speaker ids, UPnP uuids and URLs containing digits (device URIs, subscription callbacks and
SIDs sit in URLs or in `uuid:` strings). A non-zero count: ask Claude to read only the line numbers (`grep -n`) and
the logger names, not the lines, then decide. The Hue app key is scanned by the owner only (SETUP 9, last command).

## 7. Hue hardware: Lounge zone only

Every command below is a `POST` or `PUT` to the **lounge** zone. `Prefer: wait=10` makes the request return the final
outcome (`"status": "succeeded"`) instead of 202. Look at the Lounge light as you go.

1. **State before:**

   ```bash
   curl -s http://127.0.0.1:8782/v1/state | jq '.resources["zones/lounge"]'
   ```

2. **On, then off:**

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8782/v1/zones/lounge/on | jq '{status}'
   ```

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8782/v1/zones/lounge/off | jq '{status}'
   ```

   Expected: `"succeeded"` each time, and the light does the same.

3. **Brightness and colour temperature** (brightness is a percent, `mirek` is 153 to 500, warmer at 500):

   ```bash
   curl -s -X PUT -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"on":true,"brightness":30,"transitionMs":400}' http://127.0.0.1:8782/v1/zones/lounge/light | jq '{status}'
   ```

   ```bash
   curl -s -X PUT -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"brightness":80,"mirek":250,"transitionMs":400}' http://127.0.0.1:8782/v1/zones/lounge/light | jq '{status}'
   ```

   Expected: `"succeeded"`; the light dims to 30 percent, then brightens and goes cooler.

4. **A scene** (pick a Lounge scene key from the catalogue, `.scenes[] | select(.group == "zones/lounge")`; the key goes in the
   path):

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8782/v1/scenes/<scene key>/recall | jq '{status}'
   ```

   Expected: `"succeeded"` and the scene's look. If the zone has no scene, skip this and say so.

5. **Snapshot and the fade back:** snapshot, change the light, then fade back over 10 seconds.

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8782/v1/zones/lounge/snapshot | jq '{status}'
   ```

   ```bash
   curl -s -X PUT -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"on":true,"brightness":100,"mirek":153}' http://127.0.0.1:8782/v1/zones/lounge/light | jq '{status}'
   ```

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"transitionMs":10000}' http://127.0.0.1:8782/v1/zones/lounge/snapshot/restore | jq '{status}'
   ```

   Expected: `"succeeded"` for each, and the light moves smoothly from the bright, cool setting back to how it was over
   about 10 seconds.

6. **The largest transition (the maximum-transition probe).** The API accepts `transitionMs` up to **6553500** (109
   minutes; `MAX_TRANSITION_MS` in `Validation.java`, marked provisional until the bridge's own limit is measured).
   Send exactly that, then record whether the bridge accepts it (the command's `status`, and the problem if it
   failed):

   ```bash
   curl -s -X PUT -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"on":true,"brightness":20,"transitionMs":6553500}' http://127.0.0.1:8782/v1/zones/lounge/light | jq '.'
   ```

   Record: `succeeded` (the bridge accepts it), or a `failed` status with its problem detail (the bridge refused it).
   Then **send off at once**, with no transition, whatever happened:

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"transitionMs":0}' http://127.0.0.1:8782/v1/zones/lounge/off | jq '{status}'
   ```

   Check the light really is off, and that the zone's reported state agrees:

   ```bash
   curl -s http://127.0.0.1:8782/v1/state | jq '.resources["zones/lounge"].reported'
   ```

**Skipped on purpose:** `all-off` (`POST /v1/bridge/home/all-off`), room commands, and anything on a zone or room other
than Lounge.

## 8. Sonos hardware: Lounge room

Music will play in the Lounge room. Use `Prefer: wait=10` as above. The numbers are STEP-4 4e checks; write each
result down in public-safe terms (behaviour and timings only; no names or ids).

1. **Play and pause** (check 5: transport states, how long `TRANSITIONING` lasts; check 12 is for a member, later):

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8781/v1/rooms/lounge/play | jq '{status}'
   ```

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8781/v1/rooms/lounge/pause | jq '{status}'
   ```

   Expected: `"succeeded"`; the room plays then pauses (play needs something queued: start something in the Sonos app
   first, or do step 4 first). Also `.../playpause`, `.../next` and `.../previous`. The room's state, any time:

   ```bash
   curl -s http://127.0.0.1:8781/v1/rooms/lounge | jq '.reported | {online, playback, volume, source, favourite, members}'
   ```

2. **Volume set and step** (the field is `volume`, 0 to 100; every volume is clamped to `sonos.max-volume`, and the
   room's own cap if set):

   ```bash
   curl -s -X PUT -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"volume":15}' http://127.0.0.1:8781/v1/rooms/lounge/volume | jq '{status}'
   ```

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8781/v1/rooms/lounge/volume/up | jq '{status}'
   ```

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8781/v1/rooms/lounge/volume/down | jq '{status}'
   ```

   Expected: `"succeeded"`, the room's `.reported.volume` goes 15, then up by `sonos.volume-step` (3), then back. A volume
   above the cap is clamped, not refused.

3. **Group and ungroup** (checks 4, 7 and 19: who coordinates after `group`, a coordinator leaving, how long the
   regroup takes to show). Needs a second room; ask the owner which may play. `to` is the room key to join:

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"to":"<other room key>"}' http://127.0.0.1:8781/v1/rooms/lounge/group | jq '{status}'
   ```

   ```bash
   curl -s http://127.0.0.1:8781/v1/rooms/lounge | jq '.reported | {coordinator, members}'
   ```

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8781/v1/rooms/lounge/ungroup | jq '{status}'
   ```

   Expected: after `group`, `members` lists both rooms; after `ungroup`, only `lounge`. Skip this if the owner does not want
   a second room used, and say so. A group volume (every member, each capped at its own maximum) is
   `PUT /v1/rooms/lounge/group-volume` with `{"volume": 15}`, only while grouped.

4. **A favourite** (check 11 for a favourite with no `res`, check 2 for a volume set just before play, check 13 for
   whether the key survives reordering the favourites in the Sonos app). Pick a `playable: true` favourite key from
   the catalogue:

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"volume":15}' http://127.0.0.1:8781/v1/rooms/lounge/favourites/<favourite key> | jq '{status}'
   ```

   Expected: `"succeeded"`, the favourite plays at volume 15, and `.reported.favourite` is that key. A favourite the
   catalogue marks `playable: false` is refused: record which kinds are (check 11).

4b. **Mute** (check 24). Mute and unmute the Lounge room, and toggle it twice, each with `Prefer: wait=10`:

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8781/v1/rooms/lounge/mute | jq '{status}'
   curl -s http://127.0.0.1:8781/v1/rooms/lounge | jq '.reported.muted'
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8781/v1/rooms/lounge/unmute | jq '{status}'
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8781/v1/rooms/lounge/mute/toggle | jq '{status}'
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Prefer: wait=10' http://127.0.0.1:8781/v1/rooms/lounge/mute/toggle | jq '{status}'
   ```

   Expected: `"succeeded"` each time, `.reported.muted` is `true` after the mute, the toggle flips it back and forth, and
   only the named room goes quiet when it is grouped. Record whether a volume step unmutes the room (it may), and
   what a speaker with a fixed output answers to `mute`.

5. **AirPlay** (checks 17 and 18; check 23 for AirPlay 2 to two rooms picked separately). From a phone, AirPlay audio to the
   Lounge room. Then:

   ```bash
   curl -s http://127.0.0.1:8781/v1/rooms/lounge | jq '.reported | {playback, source, members, track}'
   ```

   Record `.reported.source` (does it say `airplay`?), the playback state, and whether the track metadata is filled.
   Then, **one at a time**, send `pause`, `play`, `next`, a volume set and (with the owner's say-so) `group` and
   `ungroup`, as in steps 1 to 3, and record for each whether it `succeeded`, or `failed` and the problem. Whether a
   command should be refused during AirPlay is a product decision for the owner, not a code change today.

## 9. Companion and the deck

The numbers are STEP-5 5d hardware checks.

1. **Variables update.** With music playing in the Lounge room and the Lounge light on, read the pushed values
   (`value` is plain text):

   ```bash
   for v in hue_online sonos_online sonos_room_office_playing sonos_room_office_volume hue_zone_desk_on deck_sync_ts; do printf '%s=' "$v"; curl -s http://127.0.0.1:8000/api/custom-variable/$v/value; echo; done
   ```

   Expected: `1`, `1`, `1`, the volume, `1`, and a unix time. Run the last one twice, 15 s apart: it advances (check
   "checking it works" in 5d). Change the volume in the Sonos app and see `sonos_room_office_volume` follow within
   a second or two (check 4).

2. **`/v1/variables` all `ok`:**

   ```bash
   curl -s http://127.0.0.1:8783/v1/variables | jq '[.variables[].status] | group_by(.) | map({(.[0]): length}) | add'
   ```

   Expected: only `{"ok": <count>}`. Anything else: wait one `deck.resync-period` (60 s) and look again (check 11: a
   variable created late).

3. **A button drives each service** (checks 1 and 2). In Companion, make one test button per service with the
   **Generic HTTP** module: method `POST`, no body, header `{"X-Client-Id":"deck"}`, URLs
   `http://127.0.0.1:8782/v1/zones/lounge/toggle` and `http://127.0.0.1:8781/v1/rooms/lounge/playpause`. For check 1, first
   point one at `nc -l 127.0.0.1 9099` and record what it sends (request line, `Host`, `Content-Type`,
   `Content-Length` or `Transfer-Encoding`, `Origin`, `User-Agent`, the header). Press each button and expect the light
   to toggle and the room to play or pause. Then check the services logged the deck as the client (the adapter's own
   streams show `deck_adapter`):

   ```bash
   cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml logs --no-color --since 5m hue-service | grep -c 'client=deck '
   ```

   Expected: at least 1 (and the same for `sonos-service`). Use the same press on the other buttons the deck will
   have (check 2: each returns 202).

4. **A feedback follows the state** (check 4's reported-only case): change the Lounge light in the Hue app and watch the
   key's feedback change.

5. **Stopping the adapter** (check 8, optional): `docker compose -f compose.yaml -f compose.images.yaml stop deck-adapter`
   greys the keys within about 95 s while the buttons keep working; `start deck-adapter` brings them back within one
   resync period.

## 10. Step 9 probes (owner, before 9c and 9d)

Added 2026-12-15 (`docs/STEP-9.md` section 6, item 6). Step 9's Hue and Sonos ramps depend on three answers only the
hardware can give. Probe 1 is §7 item 6 above (the largest transition); if it is not recorded yet, run it first.
These are probes 2 to 4. They can run on any later session; they don't need a new deploy.

**Scope.** Hue: the **Desk zone only** (key `desk`), whatever §7 says for itself. Probes 2 and 3 call the bridge
directly, because they ask what the bridge itself does; keep to the calls below, at least a second apart, and never
touch another group. Sonos: the **Lounge** room only. Record every result in public-safe terms: values, states and
timings only, never an address, bridge or device id, key, URI or name.

**Placeholders.** `<bridge address>` and `<bridge id>` are `hue.bridge-ip` and `hue.bridge-id` from
`/opt/home-control/config.yaml` (the id in lower case, as the bridge's certificate names it); `<key file>` is the Hue
app key file (SETUP 9); `<root CA file>` is a copy of `hue-service/src/main/resources/hue/ca/root-bridge.pem` from
the repository. `<speaker address>` is the Lounge coordinator's address (Sonos app, About My System), and
`<box address>` the box's LAN address.

**The key never appears in a command line or in output.** The helper below reads the key file under `sudo` into a
header that curl reads from a file descriptor (`-H @…`), so the key is in no process's arguments, and every probe
prints only the fields it needs. The TLS check is the service's own: the bundled root, and the bridge id as the name.
Run `sudo -v` first so the helper doesn't prompt mid-probe.

```bash
hue() { curl -s --cacert '<root CA file>' --resolve '<bridge id>:443:<bridge address>' -H @<(sudo sh -c 'printf "hue-application-key: %s\n" "$(cat "<key file>")"') "$@"; }
BRIDGE='https://<bridge id>/clip/v2/resource'
GL=$(hue "$BRIDGE/zone" | jq -r '.data[] | select(.metadata.name == "Desk") | .services[] | select(.rtype == "grouped_light") | .rid')
LIGHTS=$(hue "$BRIDGE/zone" | jq -r '.data[] | select(.metadata.name == "Desk") | .children[] | select(.rtype == "light") | .rid')
[ -n "$GL" ] && echo "Desk grouped_light found" || echo "no Desk zone"
```

2. **A read during a transition** (STEP-9 2.6: it sets the Hue watch band and the settle timeout). Start low, start
   a 20-second rise to 90 %, and read the group while it runs:

   ```bash
   hue -X PUT -H 'Content-Type: application/json' -d '{"on":{"on":true},"dimming":{"brightness":10},"dynamics":{"duration":0}}' "$BRIDGE/grouped_light/$GL" | jq '{errors}'
   ```

   ```bash
   sleep 3; hue -X PUT -H 'Content-Type: application/json' -d '{"dimming":{"brightness":90},"dynamics":{"duration":20000}}' "$BRIDGE/grouped_light/$GL" | jq '{errors}'
   for t in 5 5 5 10; do sleep $t; printf 'bridge %s  service %s\n' "$(hue "$BRIDGE/grouped_light/$GL" | jq -c '.data[0].dimming.brightness')" "$(curl -s http://127.0.0.1:8782/v1/state | jq -c '.resources["zones/desk"].reported.brightness')"; done
   ```

   Record, for the reads at about 5, 10 and 15 s and the one after the end: whether the bridge answers the
   **target** (90), the **current** value (rising through the 30s to 70s) or the **old** value (10), and what the
   service reports at the same moments (from the bridge's events).

3. **Colour temperature on `grouped_light`** (STEP-9 2.6: whether a ramp can set mirek with one group call):

   ```bash
   hue -X PUT -H 'Content-Type: application/json' -d '{"color_temperature":{"mirek":153},"dynamics":{"duration":0}}' "$BRIDGE/grouped_light/$GL" | jq '{errors}'
   ```

   ```bash
   sleep 3; hue -X PUT -H 'Content-Type: application/json' -d '{"color_temperature":{"mirek":454},"dynamics":{"duration":0}}' "$BRIDGE/grouped_light/$GL" | jq '{errors}'
   sleep 2; for l in $LIGHTS; do sleep 1; hue "$BRIDGE/light/$l" | jq -c '.data[0].color_temperature // "no colour temperature" | if type == "object" then {mirek, mirek_valid} else . end'; done
   ```

   Record: whether either call returned an error (and its text, with no id), whether the light visibly went cool
   then warm, and each light's `mirek` after the second call (454, its own clamp, or unchanged), counting lights
   without colour temperature separately. Then turn the zone off through the service:

   ```bash
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"transitionMs":0}' http://127.0.0.1:8782/v1/zones/desk/off | jq '{status}'
   ```

4. **Sonos: a drop, a pause and a source switch** (STEP-4 4e check 6; STEP-9 2.4: which states `SonosRampWatch`
   treats as a drop, which never cancels a ramp, and which as a pause or source switch, which do). Serve a long MP3
   (ten minutes or more, so the speaker can't buffer all of it) from a scratch folder on the box, so the probe can
   stop the server. If `ufw` is active, the owner allows the port from the LAN for the probe and removes the rule
   afterwards.

   ```bash
   cd "$(mktemp -d)" && cp '<a long mp3>' probe.mp3 && python3 -m http.server 8799 --bind '<box address>'
   ```

   In a second shell, a helper that reads the service's view and the speaker's own (read-only UPnP calls; only the
   transport state and the URI's scheme are printed):

   ```bash
   soap() { curl -s -H 'Content-Type: text/xml; charset="utf-8"' -H "SOAPACTION: \"urn:schemas-upnp-org:service:AVTransport:1#$1\"" -d "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$1 xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\"><InstanceID>0</InstanceID></u:$1></s:Body></s:Envelope>" 'http://<speaker address>:1400/MediaRenderer/AVTransport/Control'; }
   look() { date +%T; curl -s http://127.0.0.1:8781/v1/rooms/lounge | jq -c '.reported | {playback, source, streamTitle, track}'; soap GetTransportInfo | grep -o '<CurrentTransportState>[^<]*'; soap GetMediaInfo | grep -o '<CurrentURI>[^:<]*'; }
   curl -s -X POST -H 'X-Client-Id: claude' -H 'Content-Type: application/json' -H 'Prefer: wait=10' -d '{"url":"http://<box address>:8799/probe.mp3","title":"probe"}' http://127.0.0.1:8781/v1/rooms/lounge/stream | jq '{status}'
   ```

   Then three cases, each started from the stream playing (`look` shows `PLAYING`; restart the server and post the
   stream again between cases):
   1. **Drop:** stop the server (Ctrl-C in the first shell), then run `look` every 5 s for 90 s.
   2. **User pause:** pause the Lounge room in the Sonos app, then run `look` every 5 s for 30 s.
   3. **Source switch:** in the Sonos app, start something else on the Lounge room (a radio station), then run
      `look` every 5 s for 30 s.

   Record, for each case, the sequence of the service's `playback` and `source` (and whether `streamTitle` and
   `track` stay or clear), the speaker's transport state and URI scheme, and how long each took to change. Then
   pause the room through the service (`POST /v1/rooms/lounge/pause`), stop the server and delete the scratch folder.

**Run on 2026-12-16** (probe 4 on another room, a stereo pair, whose transport calls go to its coordinator):
results in PLAN 5.6 and 6.1 and STEP-9 section 6. **The results go into PLAN in public-safe terms:** probe 1 in 6.1 (`MAX_TRANSITION_MS`), probes 2 and 3 in 6.1 and
step 9 (the watch band, the settle timeout, and how a ramp sets mirek), and probe 4 in 5.6 (the drop check). A
result that contradicts STEP-9 becomes a plan change before 9c or 9d is briefed, never a silent code change.

## 11. Step 10 probes (owner, before the build)

Added 2026-12-21 (`docs/STEP-10.md` section 6). They ask what the bridge does with `dimming_delta` on a group: probes 5 to
9, about two minutes. **Desk zone only**, direct to the bridge, at least a second between calls. Use no other Hue control
meanwhile. The block needs no editing: it reads the bridge's address and id from the box's `config.yaml` and the key under
`sudo` (never in an argument or in the output), prints no id, stops before changing anything unless the zone has two
dimmable lights, and turns the zone off when it ends or is interrupted. Run it in **bash** on the box, after `sudo -v`:

```bash
(
C=/opt/home-control; CA=$(mktemp)
curl -fsSL -o "$CA" https://raw.githubusercontent.com/gregochr/home-control/main/hue-service/src/main/resources/hue/ca/root-bridge.pem || exit 1
cfg() { sudo awk -v k="$1:" '/^hue:/{h=1;next} /^[^ #]/{h=0} h&&$1==k{gsub(/"/,"",$2);print $2;exit}' "$C/config.yaml"; }
IP=$(cfg bridge-ip); ID=$(cfg bridge-id | tr 'A-F' 'a-f'); B="https://$ID/clip/v2/resource"
hue() { curl -s -m 10 --cacert "$CA" --resolve "$ID:443:$IP" -H @<(sudo sh -c 'printf "hue-application-key: %s\n" "$(cat "$1")"' _ "$C/secrets/hue.app-key") "$@"; }
Z=$(hue "$B/zone" | jq -c '.data[] | select(.metadata.name == "Desk")')
GL=$(jq -r '.services[] | select(.rtype == "grouped_light") | .rid' <<<"$Z"); sleep 1
IDS=$(jq -r '.children[] | select(.rtype == "light") | .rid' <<<"$Z")
L=(); while read -r i; do [ -n "$i" ] && hue "$B/light/$i" | jq -e '.data[0].dimming' >/dev/null && L+=("$i"); sleep 1; done <<<"$IDS"
echo "dimmable lights: ${#L[@]}"
if [ -z "$GL" ] || [ "${#L[@]}" -lt 2 ]; then echo "STOP: needs the Desk zone with two dimmable lights"; rm -f "$CA"; exit 1; fi
send() { printf '  errors '; hue -X PUT -H 'Content-Type: application/json' -d "$2" "$B/$1" | jq -c '[.errors[]?.description | gsub("[0-9a-f]{8}-[0-9a-f-]{27}";"<id>")]'; sleep 1; }
g() { send "grouped_light/$GL" "$1"; }
trap 'g "{\"on\":{\"on\":false}}"; rm -f "$CA"' EXIT; trap 'exit 1' INT TERM
levels() { sleep 2; printf '  group '; hue "$B/grouped_light/$GL" | jq -c '.data[0] | [.on.on, .dimming.brightness]'; n=0; for i in "${L[@]}"; do sleep 1; n=$((n+1)); printf '  light %s ' "$n"; hue "$B/light/$i" | jq -c '.data[0] | [.on.on, .dimming.brightness]'; done; printf '  service '; curl -s http://127.0.0.1:8782/v1/state | jq -c '.resources["zones/desk"].reported | [.on, .brightness]'; sleep 1; }
up() { g "{\"dimming_delta\":{\"action\":\"up\",\"brightness_delta\":$1},\"dynamics\":{\"duration\":$2}}"; }
echo "5 differences kept: first light 60, others 30, then up 10"
g '{"on":{"on":true},"dimming":{"brightness":30}}'; send "light/${L[0]}" '{"dimming":{"brightness":60}}'; levels; up 10 1000; levels
echo "6 limits: down 100, then up 100"
g '{"dimming_delta":{"action":"down","brightness_delta":100}}'; levels; up 100 400; levels
echo "7 partly lit: first light off, others 40, then up 10"
g '{"dimming":{"brightness":40}}'; send "light/${L[0]}" '{"on":{"on":false}}'; levels; up 10 400; levels
echo "8 steps during a fade: from 20, three ups of 10, each a 4 s fade, a second apart"
g '{"on":{"on":true},"dimming":{"brightness":20},"dynamics":{"duration":0}}'; sleep 2; up 10 4000; up 10 4000; up 10 4000; levels; sleep 10; levels
echo "9 off: up 10 while off, then on at 5 with a fade and an up 10 a second later"
g '{"on":{"on":false}}'; sleep 1; up 10 400; levels; g '{"on":{"on":false}}'; sleep 1
g '{"on":{"on":true},"dimming":{"brightness":5},"dynamics":{"duration":1000}}'; up 10 1000; levels
echo "done; turning Desk off"
)
```

What decides what:
- **5:** 70 and 40 means the design holds. One common level means the fallback (STEP-10 section 6).
- **6:** after the down, every light must still be on.
- **7:** the first light must stay off. Any error text here sets the rule for a partly lit group.
- **8:** about 50 means each step starts from the fade's target. Clearly less means it starts from the level in between.
- **9:** what a step does to a dark zone, and that the first second of a turn from off ends near 15.
- **service** should match **group** each time, which shows that the bridge reports a delta.

The results go into PLAN 6.1, and settle STEP-10 section 4 before the build.

## Afterwards

Put the results where they belong, in public-safe terms: the Sonos checks in PLAN section 5, the Companion ones in
PLAN section 7, and the Hue ones (including the maximum-transition result) next to the 3d measurements. A result that
contradicts the plan becomes a PLAN change and a follow-up PR (4f for Sonos), never a silent code change. Leave the
deploy at `sha-1234567`; a later `v*` release is a separate decision.
