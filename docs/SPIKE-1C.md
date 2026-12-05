# Step 1c: spike on dockermacmini

Status: **plan, revised after adversarial review** (2026-12-05): safety and privacy, technical correctness. Results
are recorded in this file under each experiment, and the conclusions are folded into `docs/PLAN.md` §1 and §11.
Steps 2–7 start only after this spike.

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
- **ufw is active and enabled at boot (open question 7).** Its rules need sudo to read.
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

_To be filled in during the spike._
