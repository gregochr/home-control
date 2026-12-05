# Step 1c: spike on dockermacmini

Status: **run on 2026-12-05.** The plan below was revised after an adversarial review (safety and privacy,
technical correctness) before the session. Results are under [Results](#results), and the conclusions are folded
into `docs/PLAN.md`. Steps 2–7 start only after this spike.

## Purpose

`docs/PLAN.md` rests on assumptions that haven't been tested against the real devices:
- the Hue certificate chain and the CA material to ship;
- the bridge's real rate limit, and whether the event stream can be buffered across a resync;
- Sonos SSDP and GENA over host networking and through ufw;
- Companion's HTTP API, its read-back, and its time variable.

This spike checks each one with throwaway scripts. Nothing from it is merged except this document.

## Ground rules

`dockermacmini` is a production box shared with other services, and Companion drives the household's deck.

- **Read-only by default.** The only changes to the host are listed in "Changes this spike makes", each undone or
  kept on purpose.
- **ufw is never enabled, disabled or reset, and default policies never change.** Only two `allow` rules are added,
  each with a `home-control` comment.
- **Secrets never appear in argv, stdout or shell history.**
  - The Hue key is created straight into a 0600 file.
  - Python scripts read the key from that file and send it in a header.
  - No script uses `set -x`, and no key or password is passed as a command-line argument (`ps` would show it).
  - Every connection that carries the key verifies the bridge first (see B2).
  - If a Companion password is ever needed, it is read with `read -rs` and passed through `curl -K -`.
- **Music-service tokens stay private.** Sonos favourite and track URIs can carry them, so scripts print only URI
  schemes, counts and element names. Raw SOAP, NOTIFY and DIDL bodies are never printed or saved.
- **Public-safe results.** This repo is public. Results record models, firmware versions, certificate issuers, CA
  fingerprints, counts, timings and behaviour. They never record:
  - bridge ID, MAC addresses, serials, USNs, `RINCON_` UUIDs, household IDs or SIDs;
  - device IP addresses or the Tailscale address;
  - room, scene or favourite names;
  - the leaf certificate fingerprint;
  - anything about other services' exposure.

  Private detail goes only to `/opt/home-control/spike/` on the box, mode 0700, and is never copied off it.
- **Scripts carry no addresses, names or keys.** Everything comes from arguments or the private folder. The
  `spike/1c` branch stays local; the scripts reach the box by `scp`.
- **Nothing left running.** Every subscription is unsubscribed. Every container runs with `--rm`, and the spike
  image is removed at the end. Companion goes back to its pre-spike export, apart from the admin password and the
  legacy-API setting.

## Who does what

- **Sonnet** writes the scripts on the local branch `spike/1c`, under `spikes/1c/`. They use Python 3 stdlib (run
  with `python3 -I`) or bash with curl, jq and openssl, and must pass ShellCheck.
- **Claude (Opus)** copies them to the box and runs the read-only parts over Tailscale SSH as the login user, with
  no sudo.
- **The owner** runs everything that needs sudo, the Hue link button, the Hue and Sonos apps, and Companion's web
  UI. Each of those steps is marked **(owner)**.

## Before the session (owner)

1. Pick **one Hue room** for B5b and B6, whose lights will flicker for a few minutes, and a time when no film is
   playing (CineLight shares the bridge) and nobody is in that room.
2. Pick **one Sonos room** for C4 (one play/pause and one volume change).
3. Get the bridge's IP from the Hue app: Settings → My Hue system → the bridge → (i).
4. If you have a Hue developer account, download the Hue root CA from the developer portal. B2 needs it if the
   bridge's chain ends there.
5. Choose a Companion admin password and keep it in your password manager.
6. Create the working folders:
   ```bash
   sudo install -d -m 0755 -o root -g root /opt/home-control
   sudo install -d -m 0700 -o root -g root /opt/home-control/secrets
   sudo install -d -m 0700 -o "$USER" -g "$USER" /opt/home-control/spike
   ```

Expected time: about 2½ hours, of which you're needed for about 1¼ hours.

## Already known (read-only check, 2026-12-05)

- Ubuntu 24.04, 8 cores, 16 GB RAM (about 11.7 GB available). Docker is running; Python 3, curl, jq and openssl are
  installed.
- One LAN interface on a /24 by **DHCP**, plus Tailscale and several Docker bridges.
- ufw is installed and its boot service is enabled. Its status needed sudo to read; A1 found it **inactive**.
- Companion listens on all interfaces. Ports 8781, 8782, 8783, 3400 and 1905 are free.
- Docker-published ports bypass ufw. One existing port outside home-control is affected; that has been reported
  to the owner privately. home-control's services use host networking and publish no ports, so ufw applies to
  them.

## Experiments

### A. Firewall, network and outbound

| Step | How | Record |
|---|---|---|
| A1 Rules **(owner)** | `sudo ufw status verbose` | Default policies; existing rules as categories only (for example "SSH on tailscale0") |
| A2 Negative control | Run C1 (host) and one C4 SUBSCRIBE **before** adding any rule | Whether SSDP replies or NOTIFYs arrive. Expected: none. If they do arrive, a before-rule or the default policy already admits them; record which. |
| A3 Rules **(owner)** | `sudo ufw allow in on <lan-if> from <lan>/24 to any port 1905 proto udp comment 'home-control SSDP replies'`, and the same for `3400 proto tcp` with `comment 'home-control Sonos NOTIFY'` | That both were added |
| A4 Counters **(owner)** | After C1 and C4: `sudo iptables -L ufw-user-input -v -n` | Packet counts on the two rules (proves they're what admits the traffic) |
| A5 Routes | `ip route get 239.255.255.250` and `ip route get <speaker-ip>` | Which interface and source address each uses (§5.2's local-address rule) |
| A6 Outbound | `curl -fsS -m 10 -o /dev/null -w '%{http_code}' https://hc-ping.com/` | Status code only: outbound HTTPS and DNS for §9's heartbeat |

Also: recommend a DHCP reservation for this box's LAN address. Speakers send events to the address the service
advertises.

### B. Hue bridge

All Hue scripts are Python stdlib. They use one persistent `http.client.HTTPSConnection` per run, the way
hue-service will.

| Step | How | Record |
|---|---|---|
| B1 Identity | `curl -sk https://<ip>/api/0/config \| tee /opt/home-control/spike/b1.json \| jq '{modelid,swversion,apiversion}'` (no key involved) | `modelid` (expect BSB002), `swversion`, `apiversion` |
| B2 Certificate | `openssl s_client -connect <ip>:443 -showcerts`, run twice: with no SNI (as the JDK client will) and with `-servername <bridgeid-lower>`. Full output goes to the private folder. Then, for each candidate CA (the legacy "root-bridge" CA, published in the OpenHue spec repository, and the Hue root from step 4 above): `openssl verify -CAfile <ca> -untrusted <intermediates-sent> leaf.pem`. | Chain length; each certificate's issuer; whether the root or an intermediate is sent; whether the leaf differs with SNI (yes/no); the leaf's SAN types and whether any DNS SAN equals the bridge ID (yes/no); whether the CN equals the bridge ID, lowercased (yes/no); `openssl verify` pass/fail for each CA, with that CA's SHA-256 fingerprint. If none verifies, which intermediate is missing. **The CA that verifies is what §6.5 ships.** The leaf's SHA-256 is saved privately, for pinning. |
| B3 App key **(owner presses the link button)** | `spikes/1c/hue_create_key.py <ip>` within 30 s, under `umask 077`. It refuses to run if the key file exists, verifies the bridge as in B2 before sending, POSTs `{"devicetype":"home-control#dockermacmini"}` to `/api` (no `generateclientkey`, per §6), and writes `.[0].success.username` to `/opt/home-control/spike/hue.app-key` (0600). It prints only "key stored". On error type 101 it prints "press the link button"; on any other error, only `error.description`. | That a key was created. It is the real key for step 3, and B3 is never rerun: an old key can't be deleted through the v2 API. |
| B4 Inventory | `GET /clip/v2/resource/{room,zone,scene,grouped_light,bridge_home}` | Counts per type. Names go to the private folder for Q3. |
| B5 Event stream | Hold `/eventstream/clip/v2` (with `Accept: text/event-stream`) open for the **whole session**. **(owner)** toggles a light in the app around minutes 2 and 8. Event types, `rtype` values and timestamps are printed; full events go to the private folder. | `Content-Type`; any `: hi` or comment lines and their interval; delay from toggle to event; batching; the event shape for `grouped_light` and `light`; any close or reset over the session, with its time |
| B5b Resync ordering **(owner toggles)** | Open a second stream connection. As soon as the headers arrive, the owner toggles the test room. 1 s later, `GET /clip/v2/resource/grouped_light/<id>`. Log timestamps for headers, first byte, each event and the GET response. Three runs. | Whether the toggle's event can arrive before **and** after the GET response, and whether the GET reflects it. This decides §6.3's buffer-then-replay order. |
| B6 Rate **(owner confirms room and time)** | First record the room's `on` and `dimming`. Then send PUTs with one request in flight at a time, paced by a monotonic clock, while B5 runs. Bursts of 10 s of alternating on/off, an even number ending on `on`, at 0.5, 1 and 2 per second, 30 s apart. Run 5 per second only if 2 per second was clean. At the first 429, stop that rate and every higher one, and wait for `Retry-After` (or 60 s). Then 10 s of grouped-light PUTs interleaved with scene recalls at 1 per second in total (§6.2's single limiter). Finally restore the recorded `on` and `dimming`. | For each rate: the send rate achieved, HTTP statuses, the 429 body and `Retry-After`, p50/p95 latency, `grouped_light` events seen against commands sent, the lag from the last command to its event, and whether the room ended in the commanded state (owner checks visually). **§6.2's rate is the highest rate at which every command produced its event and the final state was right, not the rate of the first 429.** |

**Ownership change at the end of the spike (owner):** `sudo install -m 0400 -o 10001 -g 10001
/opt/home-control/spike/hue.app-key /opt/home-control/secrets/hue.app-key && shred -u
/opt/home-control/spike/hue.app-key`.

### C. Sonos

Spike containers run like production, as `docker run --rm --network host --user 10001 --cap-drop ALL --read-only
--security-opt no-new-privileges:true -v <scripts>:/s:ro python:3.13-alpine@sha256:<digest> python -I /s/…`.
Anything private they produce goes to stdout, which the host script redirects into the private folder.

Protocol details:
- **GetZoneGroupState:** `POST /ZoneGroupTopology/Control` on port 1400, with `SOAPACTION:
  "urn:schemas-upnp-org:service:ZoneGroupTopology:1#GetZoneGroupState"`.
- **Browse:** `POST /MediaServer/ContentDirectory/Control`, with `SOAPACTION:
  "urn:schemas-upnp-org:service:ContentDirectory:1#Browse"`, `ObjectID` `FV:2`, `BrowseFlag`
  `BrowseDirectChildren`, `Filter` `*`, `StartingIndex` 0, `RequestedCount` 100 and an empty `SortCriteria`.
- **Event URLs:** `/MediaRenderer/AVTransport/Event`, `/MediaRenderer/RenderingControl/Event` and
  `/ZoneGroupTopology/Event`.
- **SUBSCRIBE** sends `HOST`, `CALLBACK: <http://<lan-ip>:3400/spike>`, `NT: upnp:event` and `TIMEOUT`. A renewal
  sends only `SID` and `TIMEOUT`.
- **Firmware:** `GET :1400/xml/device_description.rhtml` gives `softwareVersion` and `displayVersion`.

| Step | How | Record |
|---|---|---|
| C1 Discovery | `ssdp.py`: an M-SEARCH for `urn:schemas-upnp-org:device:ZonePlayer:1`, MX 2, sent three times, from a socket bound to `<lan-ip>:1905`, with `IP_MULTICAST_IF` set to `<lan-ip>` and TTL 2. Run before and after A3, on the host and in the container. | Responder count and models; the source and destination port of every reply (expect 1900 to 1905); household count only; whether host and container see the same responders |
| C2 Topology | GetZoneGroupState to one responder; firmware from its device description | Group count; visible, invisible and satellite member counts; household count; firmware versions. Room names go to the private folder (Q3). |
| C3 Favourites | Browse `FV:2` on one responder | `NumberReturned` and `TotalMatches`; count per URI scheme; whether `r:resMD` is present. Titles go to the private folder. **No URIs printed.** |
| C4 Events | `notify_listener.py` in the container on `:3400` answers 200 with an empty body at once. It prints method, `SEQ`, `NT`, the `Host` header, source address, body size and LastChange element names; SIDs go to the private folder. SUBSCRIBE (`TIMEOUT: Second-300`) to AVTransport and RenderingControl on the test room's player and to ZoneGroupTopology on one player. One extra subscription asks for `Second-1800` (the plan's value). **(owner)** play/pause, then change the volume and return it to where it was. Renew once, then UNSUBSCRIBE everything. | `TIMEOUT` returned for each request; the first NOTIFY's `SEQ` (expect 0), its delay and whether it carries full state; event delay after each app action; the `Host` header form (§5.8 checks it); whether the SID survives renewal; UNSUBSCRIBE status codes |
| C5 Topology events | Compare the ZoneGroupTopology NOTIFY with C2 | Whether the event carries the full `ZoneGroupState` or a reduced form (§5.3) |
| C6 Access | Note any 401 or 403 in C2 to C4 | Confirms Q6 (UPnP on, authentication off) |

If the container sees nothing while the host does, or C4 receives no NOTIFY after A3, then §5.2 or §3.5 changes
before step 4.

### D. Companion

From the v5.1.3 source (`companion/lib/Service/HttpApi.ts`, `companion/lib/Internal/Time.ts`):
- `GET /api/custom-variable/<name>/value` exists, returning 404 for an unknown variable.
- The HTTP API has no password or token check; its only gate is the "HTTP API" setting.
- The legacy API, if enabled, sends `Access-Control-Allow-Origin: *`.
- `$(internal:time_unix)` updates every 500 ms.

The spike confirms these points.

| Step | How | Record |
|---|---|---|
| D0 Backup **(owner)** | Export the full configuration (Import/Export → Export) to `/opt/home-control/spike/companion-before.companionconfig` | That the export exists |
| D1 Variables **(owner creates `spike_test` in the UI)** | `curl -X POST -H 'Content-Type: text/plain' -d 42 localhost:8000/api/custom-variable/spike_test/value`; GET the same URL; POST to `…/spike_missing/value` | Status codes; that GET returns the value (§9's alert timer reads variables back); that `spike_missing` did **not** appear in the variable list |
| D2 Settings **(owner sets the admin password)** | Repeat D1. Record the "HTTP API" and "legacy HTTP API" settings, and turn the legacy API **off**. | Whether the HTTP API is unaffected by the password (expected); both settings |
| D3 Staleness feedback **(owner)** | On a **new, empty page**, add a test button with the expression feedback `$(internal:time_unix) - $(custom:spike_test) > 90`. POST `$(date +%s)` to `spike_test`, then touch nothing. | Whether the button greys out within about 95 s with no input (§7's per-service freshness depends on this) |
| D4 Exposure | Note: Companion listens on all interfaces, with no auth on its HTTP API | Input to step 3's ufw rule for 8000 (tailscale0 and localhost only). Record as an accepted risk in §3.5: a browser on localhost or the tailnet could still POST `text/plain` to it. |

If D2 shows the HTTP API does need the password, §7 and `docs/SETUP.md` change. If D3 shows feedbacks don't
re-evaluate without input, deck-adapter must push a staleness flag instead of a timestamp.

## Changes this spike makes, and cleanup

| Change | Kept? |
|---|---|
| `/opt/home-control/` (0755 root) and `secrets/` (0700 root) | **Kept**, for step 3 |
| ufw: 1905/udp and 3400/tcp from the LAN, commented `home-control` | **Kept** if A2 to A4 show they're needed and sufficient (they are §3.5's rules). Otherwise removed with `sudo ufw delete allow in on <lan-if> from <lan>/24 to any port 1905 proto udp`, and the same for 3400/tcp. |
| `/opt/home-control/secrets/hue.app-key` (0400, uid 10001) | **Kept**: the real key for step 3 |
| `/opt/home-control/spike/` (0700): private results and the Companion export | **Deleted** once the conclusions are in PLAN.md, after the owner has copied what Q3 needs |
| Companion admin password; legacy HTTP API off | **Kept** |
| Companion test page, button and `spike_test` variable | Deleted. The configuration then matches the pre-spike export apart from the two settings above. |
| Hue test room | Restored to its recorded state in B6 |
| Sonos test room | Volume returned by the owner in C4 |
| Sonos subscriptions | Unsubscribed in C4. Any left over expire within 5 minutes; the `Second-1800` one is unsubscribed explicitly. |
| Containers and image | `--rm`; `docker image rm` the spike image at the end |

## Results

Run on 2026-12-05, about 17:30–18:30 UTC. Every identifier stayed in the private folder on the box. Where a step
didn't go as planned, it says so.

### A. Firewall, network and outbound

- **A1: ufw is inactive.** It is installed and its boot service is enabled, but the firewall is off, so every
  listening port on the box is reachable from the LAN and the tailnet. This answers open question 7.
- **A2–A4 were skipped.** With no firewall, a negative control and rule counters prove nothing. No rules were
  added. Enabling ufw is a separate, planned change with the owner (SSH and existing services first), made before
  step 3's first deploy.
- **A5:** multicast to `239.255.255.250` and unicast to a speaker both route out of the LAN interface, with the
  LAN address as source. §5.2's local-address rule holds.
- **A6:** `https://hc-ping.com/` answers 301, so outbound HTTPS and DNS work for §9's heartbeat.

### B. Hue bridge

- **B1:** BSB002 (the square Bridge v2), `swversion` 1978753000, `apiversion` 1.78.0.
- **B2: the legacy chain.**
  - The bridge sends **only the leaf** (chain length 1), the same with and without SNI.
  - The leaf is issued by `CN=root-bridge, O=Philips Hue, C=NL`: the legacy CA, not the newer Hue root.
  - The leaf has **no SAN** at all. Its CN equals the bridge ID, lowercased.
  - So hue-service ships the legacy "root-bridge" CA. The newer root isn't needed on this firmware.
  - `openssl verify` against the CA file itself was **not run**, because the CA PEM wasn't downloaded during the
    session. It is a step 3 task: the CA's fingerprint goes into §6.5 and a test verifies a leaf against it. The
    spike's later steps used the privately pinned leaf.
- **B3:** an app key was created on the second attempt (the first came before the link button). It went straight to
  a 0600 file and was never displayed.
- **B4:** 1 room, 3 zones, 19 scenes, 5 `grouped_light`s (one per room and zone, plus `bridge_home`). Each GET took
  9–56 ms. Names went to the private folder for Q3. With only one room, most deck targets will be **zones**, which
  §6.4 already resolves by name.
- **B5: the event stream.**
  - `Content-Type: text/event-stream; charset=utf-8`; headers in 8 ms; one `: hi` comment on connect.
  - A light toggle arrives as a `light` event, then a `grouped_light` event about 1 s later, in separate batches.
    Events carry a `creationtime`.
  - **The stream held for the full hour** (58 batches, 83 events). It ended at exactly 3600 s, which is the
    script's own limit, with no close or reset from the bridge.
  - **The bridge sends no keep-alive.** After the opening `: hi` there was no comment or heartbeat all hour, and
    the longest quiet gap between events was about 20 minutes. So silence can't tell a dead stream from a quiet
    house, which confirms §6.3's 30 s liveness probe.
- **B5b: resync ordering — not exercised.**
  - The probe opened a second stream, waited 1 s, and read the group's state.
  - In all three runs the owner's toggle landed **after** the GET (at +3 to +6 s), never inside the 1 s window.
  - So it did not show whether an event from that window arrives before or after the GET response.
  - What it did show: no event was lost, and the GET's state matched the latest event every time.
  - §6.3's buffer-then-replay order doesn't depend on this: replaying absolute values is safe either way. A probe
    that issues its own PUT inside the window would settle it, if it ever matters.
- **B6: the rate test** ran on one zone, one request in flight at a time:

  | Rate | HTTP | p50 / p95 latency | `grouped_light` events / commands | Final state right |
  |---|---|---|---|---|
  | 0.5/s | 200 ×6 | 55 / 76 ms | 6 / 6 | yes |
  | 1/s | 200 ×10 | 58 / 61 ms | 9 / 10 | yes |
  | 2/s | 200 ×20 | 59 / 81 ms | 10 / 20 | yes |

  - **No 429 at any rate,** so the bridge accepted every command.
  - **The bridge merges events.** It sends about one `grouped_light` event per second whatever the command rate.
    So at 1/s and above, some commands get no event of their own. Nothing was lost: the last event always matched
    the final state.
  - 5/s was skipped because 2/s wasn't clean by that measure.
  - The interleaved scene-recall burst was not run (no scene was chosen).
  - The zone ended in its recorded state, which the owner checked visually.
- **The script faults** in B5b and B6 (a reader-thread traceback when a stream closed) were in the spike scripts,
  not the bridge.

### C. Sonos

- **C1: discovery.**
  - **4 responders** (models ZPS13 ×1, ZPS27 ×2, ZPS31 ×1), 1 household, firmware 98.0-82170.
  - **Replies come from random source ports**, not 1900, to destination 1905. A firewall rule must match the
    destination port only, as §3.5's does.
  - **The container sees the same 4** as the host, running as uid 10001 with every capability dropped and a
    read-only root.
  - **The very first run got no replies.** A diagnostic and the rerun found all four. The miss was intermittent
    multicast over Wi-Fi, which supports §5.2's repeated M-SEARCH plus static seed IPs.
- **C2: topology.** 3 groups; 3 visible members, 1 invisible, no satellites. The invisible member is the second
  speaker of a **stereo pair**: the pair is one room, and its visible speaker is the group coordinator. That is the
  case §5.3 already handles: commands and subscriptions go to visible players.
  - The firmware read failed with 404: the spike requested `/xml/device_description.rhtml`, and this firmware
    doesn't serve that path. C1 had already recorded the firmware.
- **C3: favourites.**
  - 5 favourites (`NumberReturned` = `TotalMatches` = 5), and every one has `r:resMD`.
  - Two have an `x-sonosapi-stream:` URI (radio).
  - **Three have no `res` element at all**, so no URI.
  - §5.5 assumed every favourite has a URI to route by scheme, so it changes (see PLAN §5.5).
- **C4: events, on the stereo-pair room.**
  - **Timeouts:** the speaker returned exactly what was asked for (`Second-300` and `Second-1800`).
  - **First event:** each subscription's first NOTIFY arrived immediately after it (all four within 0.5 s), with
    `SEQ` 0 and the full state of its service (for AVTransport, every LastChange variable).
  - **`Host` header:** an IPv4 literal with the port, as §5.8 checks.
  - **App actions:** two volume steps produced exactly two Volume-only RenderingControl events. Play/pause and track
    changes came through AVTransport.
  - **Radio metadata churn:** with a live radio stream playing, AVTransport sent a track-metadata event **every
    10 s** with nothing that matters to a button changing. The state store must not emit an event when the derived
    state is unchanged (see PLAN §3.4).
  - **Renewal within the timeout keeps the same SID** and returns the requested timeout.
  - **One subscription per service and callback.** A second SUBSCRIBE from the same callback to the same service on
    the same speaker **silently replaces the first**. The first SID then gets **412** on renewal and on
    UNSUBSCRIBE. This was repeated on purpose and reproduced. The other UNSUBSCRIBEs returned 200, and none were
    left.
- **C5:** the ZoneGroupTopology NOTIFY carries the **full** `ZoneGroupState` (3 groups, 4 members), the same counts
  as C2, both in its first event and later ones.
- **C6:** no 401 or 403 anywhere. UPnP is on and authentication off, as Q6 says.

### D. Companion

Companion **v5.1.3**.

- **D0:** the configuration export is saved privately. It was nearly empty (820 bytes): Companion is a fresh
  install with no buttons of its own yet.
- **D1:**
  - POST returns 200, and GET returns exactly the value posted, including non-ASCII text (`▶ 12%`).
  - POST to an unknown variable returns 404 and does **not** create it.
  - Its grid is 4 rows × 8 columns. That is Companion's default page size, not the attached Mini's 2×3.
- **D2: protocol settings and the admin password.**
  - In Settings → Protocols, before the spike: **HTTP API on; "Deprecated HTTP API" already off**. Also off: the
    REST API (`/api/v2`), TCP, UDP, OSC, Satellite button subscriptions, RossTalk, Ember+ and Art-Net.
  - D1 passed with the deprecated API off, so **`/api/custom-variable/<name>/value` belongs to the main HTTP API,
    not the deprecated one**.
  - The admin password ("Enable Locking", Settings → Advanced, 5-minute session timeout) was then set. With it on,
    POST still returns 200 and the unknown variable still returns 404. **The lock guards only the web UI, never the
    HTTP API.** Companion's own note says the lock is not security.
- **D3: the staleness feedback works.**
  - The test button used the internal "Variable: Check boolean expression" feedback with
    `$(internal:time_unix) - $(custom:spike_test) > 90`, styled red.
  - The current Unix time was posted to `spike_test` at 18:27:01 UTC.
  - The button showed the value on black (expression false), then turned red by itself after about 90 s with no
    input. So feedbacks re-evaluate on Companion's clock, and §7's `*_sync_ts` design works as planned.
- **D4:** Companion's HTTP API listens on all interfaces with no authentication, and its UI lock doesn't cover the
  API. Only the firewall can protect port 8000: §3.5's rule (8000 from `tailscale0` and localhost only) is
  required, and needs ufw enabled first (A1).

### Cleanup state

| Change | State |
|---|---|
| `/opt/home-control/` and `secrets/` | Kept, for step 3 |
| ufw rules | None added (A1) |
| Hue app key | In the spike folder (0600). Moving it to `secrets/hue.app-key` (0400, uid 10001) and shredding the copy is an owner step at the end of the session. |
| Sonos subscriptions | All unsubscribed. The replaced SIDs had already been dropped by the speaker (412). |
| Hue test zone | Restored by B6 |
| Companion | Admin password on, deprecated API off (as it was). Test button 1/0/1 and `spike_test` to be deleted by the owner. |
| Spike container image | To be removed at the end of the session |
| `/opt/home-control/spike/` | Deleted once the owner has copied what Q3 needs |

### What changes in the plan

Folded into `docs/PLAN.md` in the same PR:
- §1 and §6.5: the bridge sends only the leaf, issued by the legacy "root-bridge" CA. Only that CA ships, and the
  leaf has no SAN.
- §1 and §6.2: no 429 up to 2/s, and events are merged to about one per second per group. v1's 1/s limit stays.
  Reported state comes from the event stream's latest value, not from one event per command.
- §3.4: an event is emitted only when a resource's derived state actually changes (the 10 s radio metadata churn).
- §5.5: favourites without a `res` URI.
- §5.7: one subscription per (speaker, service). Never subscribe twice, and a 412 means re-subscribe.
- §3.5, §7 and `AGENTS.md`: the custom-variable route is on the main HTTP API, not the deprecated one, and the
  Companion lock doesn't guard it.
- §11: Q7 is answered (ufw installed but inactive). Enabling it is a prerequisite for step 3.
