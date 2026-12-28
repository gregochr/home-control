# Setup

How to set up the host that runs everything: `dockermacmini`, Ubuntu 24.04 on x86_64, reached over Tailscale SSH.
It must be on the same LAN as the Sonos speakers and the Hue bridge.

| Part | Runs as | Port |
|---|---|---|
| Bitfocus Companion (owns the USB Stream Deck) | systemd service `companion` | 8000 (web UI and HTTP API) |
| `sonos-service` | Docker, host network | 8781, plus 3400 for speaker events and 8791 for the radio relay |
| `hue-service` | Docker, host network | 8782 |
| `deck-adapter` | Docker, host network | 8783 |
| `admin-app` | Docker, host network | 8784, loopback only |
| `music-service` | Docker, host network | 8785 |

## 1. Companion

Done on 2026-12-05 with Companion 5.1.3 and a Stream Deck Mini (USB id `0fd9:0063`, 6 keys).

Companion needs Ubuntu 22.04 or later on amd64 or arm64. The installer runs as root:

```bash
curl -fsSL https://raw.githubusercontent.com/bitfocus/companion-pi/main/install.sh | sudo bash
```

```bash
sudo systemctl start companion
```

It installs a few apt packages, creates a `companion` user, clones `bitfocus/companion-pi` to
`/usr/local/src/companionpi`, installs the current stable Companion to `/opt/companion`, writes
`/etc/companion/config.yaml`, and enables the `companion` service so it starts on boot. `sudo companion-update`
changes the installed version later.

Then open `http://dockermacmini:8000` and go through the **Welcome to Companion** wizard. The admin password it
offers protects the web UI only, not the HTTP API the services use.

## 2. The udev check

Companion 4.3 and later writes its udev rules when it starts (`/etc/udev/rules.d/50-companion.rules`), giving the
`companion` group access to Elgato devices. A Stream Deck that was **already plugged in** keeps its old, root-only
permissions, and Companion logs this every second:

```
Error opening discovered surface streamdeck:…: cannot open device with path /dev/hidraw0 … Permission denied
```

Check the device:

```bash
lsusb | grep -i elgato
```

```bash
ls -l /dev/hidraw*
```

The Stream Deck's `hidrawN` must show group `companion` (`crw-rw----+ 1 root companion`). If it shows `root root`,
unplug and replug the deck, or apply the rules to the device in place:

```bash
sudo udevadm trigger --subsystem-match=hidraw --action=add
```

Companion stops retrying after the first failures, so finish with **Surfaces → Rescan USB** in the web UI. The deck
then appears as `Elgato Stream Deck Mini` and its keys light up.

## 3. Check the HTTP API

`deck-adapter` sets Companion custom variables through `POST /api/custom-variable/<name>/value`. From the host:

```bash
curl -s -o /dev/null -w "%{http_code}\n" http://127.0.0.1:8000/api/custom-variable/does_not_exist/value
```

`404` is the right answer for a variable that does not exist: the API is reachable and needs no token. Every
variable `deck-adapter` pushes must be created in Companion first (**Variables → Custom variables**); section 10
says how. There is no Companion export yet (build step 6), so for the first deploy they are made by hand.

Use `127.0.0.1`, never `localhost`: `deck-adapter` accepts no other host for Companion, and `localhost` may resolve to
`::1`, where Companion does not listen.

## 4. The Hue application key

`hue-service` reads the key from a file, `/run/secrets/hue.app-key` in the container (a compose secret, mounted only
into `hue-service`). The key is never in `config.yaml`, an environment variable, a command line or a log.

**Every command in this document that starts with `sudo` is the owner's. Claude does not run them.**

First create the host folder (the owner), with `<deploy-user>` the account that runs `deploy.sh`:

```bash
sudo install -d -o <deploy-user> -g <deploy-user> -m 0755 /opt/home-control
```

```bash
sudo install -d -o <deploy-user> -g <deploy-user> -m 0700 /opt/home-control/secrets
```

### Moving the spike's key

The key made during the spike lives in the spike's folder. Move it (the owner), without printing it or putting it on
a command line:

```bash
sudo install -m 0400 -o 10001 -g 10001 <spike folder>/<spike key file> /opt/home-control/secrets/hue.app-key
```

uid 10001 is the user inside the image, so only that user can read the file. Check the result: mode `-r--------`,
owner `10001`.

```bash
sudo ls -ln /opt/home-control/secrets/hue.app-key
```

Once the service has started with it (section 9), destroy the spike copies (the owner). `shred` overwrites in place,
which is only a best effort on a journalling file system or an SSD, so treat the old key as exposed if the spike
folder was ever backed up or synced, and revoke it (below):

```bash
sudo shred -u <spike folder>/<spike key file>
```

```bash
sudo rm -rf <spike folder>
```

### Making a new key, or revoking the old one

A new key takes a minute. Press the bridge's link button, then within 30 seconds ask the bridge for a new application
key (`POST https://<bridge IP>/api` with `{"devicetype":"home-control#hue-service"}`) from a trusted shell, and write
the `username` it returns straight into the key file without echoing it. To revoke a key, remove it from the bridge's
authorised applications in the Hue app, which lists them. Don't use the bridge's old `DELETE …/config/whitelist/…`
call: it puts the key in the URL, where it lands in shell history, process listings and logs. A key must never
appear on a command line.

If the bridge refuses the key (it was revoked, or the file holds a wrong one), `hue-service` logs one ERROR that
points here, and `bridge/home` shows `keyRejected: true` until the bridge accepts a call again. Make a new key as
above, write it into the key file and restart `hue-service`.

## 5. The firewall (ufw)

Enabling ufw in the wrong order locks the owner out of SSH. Do it in this order, all as the owner, in a session that
has a second SSH connection open. Replace `192.0.2.0/24` with the real LAN subnet throughout.

1. Allow what must keep working **before** anything is denied. Everything arriving over Tailscale is allowed: the
   tailnet is the trust boundary (CLAUDE.md), and other services on the box may be published only there (with
   `tailscale serve`, on 443, 8443 or other ports), so a port-22-only rule would cut them off. From the LAN, SSH:

   ```bash
   sudo ufw allow in on tailscale0
   ```

   ```bash
   sudo ufw allow from 192.0.2.0/24 to any port 22 proto tcp
   ```

   Check `ss -ltn` for anything else that LAN machines reach on a host port, and allow it from the LAN too. Ports a
   container **publishes** (`0.0.0.0:<port>->…` in `docker ps`) are not affected either way: Docker writes its own
   iptables rules ahead of ufw's, so ufw neither blocks nor protects them.

2. Then the defaults.

   ```bash
   sudo ufw default deny incoming
   ```

   ```bash
   sudo ufw default allow outgoing
   ```

3. Then `hue-service`'s port from the LAN (Tailscale is already allowed):

   ```bash
   sudo ufw allow from 192.0.2.0/24 to any port 8782 proto tcp
   ```

4. Then `sonos-service`'s ports. 8781 is its API, from the LAN. 3400/tcp is where the speakers call back with their
   events: allow it from the **speaker subnet only** (the speakers and this host are normally on the same LAN).
   1905/udp takes the replies to the SSDP search; they come from random source ports, so the rule is by
   **destination port only**, from the LAN.

   mDNS discovery needs no rule: the speakers answer the service's query by multicast to 5353/udp, and ufw's stock
   `before.rules` already accepts that. If ufw is ever made stricter than the stock rules, allow `5353/udp` from
   the LAN only.

   ```bash
   sudo ufw allow from 192.0.2.0/24 to any port 8781 proto tcp
   ```

   ```bash
   sudo ufw allow from 192.0.2.0/24 to any port 3400 proto tcp
   ```

   ```bash
   sudo ufw allow from 192.0.2.0/24 to any port 1905 proto udp
   ```

5. Then the radio relay's port, 8791/tcp (`sonos.relay.port`), from the speakers' subnet only: the speakers fetch
   radio from it (ADR-0037). Without the rule radio still plays, directly from the station: after three tries that no
   speaker connects for, the service warns once and `household/home` shows `relay: unreachable` for an hour. On a box
   where ufw is already on, add the rule by itself.

   ```bash
   sudo ufw allow from 192.0.2.0/24 to any port 8791 proto tcp
   ```

6. A client that runs in its own Docker network on this box (liminal, step 9g) reaches `sonos-service` and
   `hue-service` through that network's gateway, so its calls arrive from the network's subnet and need their own
   rules. Fix the subnet in the client's compose file so that it never moves, and add one rule per port for it
   (here `198.51.100.0/24`, gateway `198.51.100.1`):

   ```bash
   sudo ufw allow from 198.51.100.0/24 to any port 8781 proto tcp
   ```

   ```bash
   sudo ufw allow from 198.51.100.0/24 to any port 8782 proto tcp
   ```

   Point the client at the gateway's **IP address** (`http://198.51.100.1:8781` and `:8782`), not at a name: the
   services' Host check refuses a name that is not in `home.allowed-hosts` (section 8), and an IP address always
   passes.

7. Turn it on, and check from a second terminal that SSH still connects, over Tailscale **and** over the LAN address,
   before closing the first:

   ```bash
   sudo ufw enable
   ```

   ```bash
   sudo ufw status verbose
   ```

Ports 8000 (Companion), 8783 (`deck-adapter`) and 8784 (`admin-app`) get **no rule**: all are bound to the loopback
address (section 6; `deck-adapter` and `admin-app` listen on `127.0.0.1` only), so nothing off the box can reach them. Companion's Satellite ports
(16622, 16623) listen on every interface and get no rule either, so the LAN can't reach them. The home-control
containers use the host network and publish no ports, so ufw's rules apply to them as to any host process.

Port 8785 (`music-service`) gets no rule either: no client off the box needs it yet, so ufw blocks it from the LAN.
Tailscale is allowed whole, so it is reached over the tailnet.

Give the host a DHCP reservation on the router: the speakers call back on its LAN address (section 8,
`sonos.advertise-ip`), so it must not move.

## 6. Companion on 127.0.0.1

Companion's HTTP API has no authentication, so it must not be reachable from the LAN. On a headless companion-pi
install the bind address is **not** a web UI setting: `launch.sh` reads it from `/etc/companion/config.yaml` at start-up,
where `adminAddress: null` means every interface. Set it and restart Companion (the owner; the deck goes blank for a
few seconds):

```bash
sudo sed -i 's/^adminAddress: null$/adminAddress: 127.0.0.1/' /etc/companion/config.yaml
```

```bash
grep '^adminAddress' /etc/companion/config.yaml && sudo systemctl restart companion
```

Afterwards the UI is reached through an SSH tunnel (`ssh -L 8000:127.0.0.1:8000 <host>`, then
`http://localhost:8000`) or `tailscale serve`. Check, on the host:

```bash
ss -ltn | grep ':8000'
```

The listening address must read `127.0.0.1:8000`, never `0.0.0.0:8000` or `*:8000`. `deck-adapter` and the alerting
timer reach Companion on `127.0.0.1` (`deck-adapter` refuses any other host in `deck.companion-url`), so nothing else
changes.

## 7. The `gh` token

`scripts/deploy.sh` verifies each image's attestation with `gh attestation verify`, and `gh` insists on a token even
for a public repository. A fine-grained token with **no permissions at all** is enough, and is the least a token can
be. Make it on github.com as the owner:

1. **Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token.**
2. Resource owner: the repository's owner. Repository access: **Public repositories** (read-only). Permissions: leave
   every one unset. Expiration: a year at most, with the date in the owner's calendar.
3. Install `gh` **2.49 or newer** on the host, from GitHub's own apt repository (the owner). Ubuntu 24.04's own
   package is 2.45, which has no `gh attestation`, and `deploy.sh` then stops at its first check ("unknown command
   attestation"). These are the steps from GitHub's install guide (cli.github.com):

   ```bash
   sudo mkdir -p -m 755 /etc/apt/keyrings && wget -qO- https://cli.github.com/packages/githubcli-archive-keyring.gpg | sudo tee /etc/apt/keyrings/githubcli-archive-keyring.gpg > /dev/null && sudo chmod go+r /etc/apt/keyrings/githubcli-archive-keyring.gpg
   ```

   ```bash
   echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/githubcli-archive-keyring.gpg] https://cli.github.com/packages stable main" | sudo tee /etc/apt/sources.list.d/github-cli.list > /dev/null
   ```

   ```bash
   sudo apt update && sudo apt install -y gh && gh --version
   ```

   Keep the token in a file only the deploy user can read, typed at a silent prompt so it never reaches a command line
   or the shell history:

   ```bash
   (umask 077 && read -rs -p "token: " t && printf '%s' "$t" > /opt/home-control/secrets/gh-token)
   ```

   The parentheses run it in a subshell, so the restrictive `umask` and the variable end with it and don't affect
   the files you create next (`config.yaml` must stay readable by the container).

   ```bash
   chmod 0400 /opt/home-control/secrets/gh-token
   ```

`deploy.sh` reads that file into a variable for the one `gh` call and nowhere else. It does not export the token, print
it or pass it as an argument.

## 8. `config.yaml`

Copy `config.example.yaml` to `/opt/home-control/config.yaml` (it is ignored by Git, and mounted read-only into the
container), and make sure the container's user (uid 10001) can read it: `chmod 0644 /opt/home-control/config.yaml`.
It holds no secrets. Then set:

- `hue.bridge-ip`: the bridge's LAN address (give it a DHCP reservation on the router).
- `hue.bridge-id`: the 16-character bridge ID (the certificate's CN; the Hue app shows it under the bridge's settings).
- `hue.app-key-file`: leave as `/run/secrets/hue.app-key`.
- `sonos`: the defaults suit a single household. Set `sonos.default-coordinator` to the key of the room that `group`
  joins by default (an unknown key is only listed as `unresolved` in the catalogue, it does not stop the service).
  `sonos.max-volume` caps every room (60 in the example); `sonos.max-volume-per-room` overrides it per room key.
  `sonos.seed-ips` and `sonos.advertise-ip` take IPv4 addresses (the example's `192.0.2.x` are placeholders, from
  RFC 5737).
- `deck`: see "The `deck` section" below. It must name keys that exist, so fill it in after pinning.
- `home.allowed-hosts`: leave empty. Callers use an IP address (`127.0.0.1`), which always passes the Host check;
  list a name here (a MagicDNS name, say) only if a caller must use it.
- `hue.pins`, `sonos.pins` and the rest as you want them (next part).

Compose mounts the **whole** `config.yaml` into every container, `deck-adapter` included; each service reads only
`home` and its own section. The file holds no secret (the Hue key is the separate secret file).

### Which address the speakers call back on (`sonos.advertise-ip`)

`sonos-service` tells each speaker the host address to send its events to, taken from the route to that speaker. On a
host that is also on Tailscale, make sure the route to a speaker leaves through the LAN interface, not `tailscale0`
(replace `192.0.2.31` with a speaker's address, which the Sonos app shows under **About My System**):

```bash
ip route get 192.0.2.31
```

The `dev` it prints must be the LAN interface, and `src` this host's LAN address. If it is `tailscale0`, or the
`src` is wrong, set `sonos.advertise-ip` to the LAN address. A wrong address shows as `household/home` with
`eventsSilent: true` (below).
### Pinning keys to ids from `GET /v1/catalogue`

Keys for rooms, zones, scenes, lights and favourites are derived from their names. A key stays put only if it is
pinned to the resource's hashed `id`, so a rename in the Hue or Sonos app does not change an API path or a button.
Once the services are running, read each catalogue:

```bash
curl -s http://127.0.0.1:8782/v1/catalogue | jq '{rooms: [.rooms[] | {key, id, name}], zones: [.zones[] | {key, id, name}], scenes: [.scenes[] | {key, id, name, group}], unresolved}'
```

```bash
curl -s http://127.0.0.1:8781/v1/catalogue | jq '{rooms: [.rooms[] | {key, id, name}], favourites: [.favourites[] | {key, id, name, playable}], households, unresolved}'
```

Copy the `id` of each resource you rely on into the pins, under the key you want, as in `config.example.yaml`:
`hue.pins.rooms`, `.zones`, `.scenes` and `.lights`; `sonos.pins.rooms` and `.favourites`. For example
`lounge: "<the id from the catalogue>"`. Pin everything the deck uses (the `deck.variables` keys, and the scene keys,
which are `<group key>_<scene key>`). Then restart the services you changed:

```bash
cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml restart hue-service sonos-service
```

A pin that matches nothing is listed under `unresolved` and retried, and does not stop the service.

### The `deck` section

`deck-adapter` checks its section at start-up and refuses to start on a wrong value, which fails the whole release
(`deploy.sh` rolls back, section 9). The example already has the right shape:

- `deck.companion-url` must be exactly `http://127.0.0.1:8000`; `deck.sonos-url` and `deck.hue-url` the services on
  `127.0.0.1`.
- `deck.resync-period` (10 s to 10 min) and `deck.sync-period` (5 s to 30 s) are durations such as `60s`.
- `deck.client-id` is the buttons' `X-Client-Id` (a key, not `deck_adapter`).
- `deck.variables.sonos-rooms`, `hue-rooms`, `hue-zones` and `hue-scenes` list the keys the deck shows, from the
  catalogues above. Each key becomes Companion variables (section 10).
- `deck.music-url` (`http://127.0.0.1:8785`) and `deck.variables.music-entries` (entry keys of `music.yaml`) are
  optional and go together: the entries without the URL stop the adapter. Without them the deck shows nothing of the
  music list.

**To show entries of the music list on the deck**, in this order:

1. Deploy a release that has this, and have the entries in `music.yaml` (below).
2. See what `config.yaml` already has: `grep -n 'music-url\|music-entries' /opt/home-control/config.yaml`. Then
   **edit the lines in the `deck` section** in an editor; never append a second `deck:` block to the file.

   ```yaml
     music-url: http://127.0.0.1:8785      # under deck
       music-entries: [calm, dinner]       # under deck.variables
   ```

3. `cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml restart deck-adapter`.
4. Make the new variables in Companion straight away (section 10), with "Persist value" ticked on each entry's three,
   or the nightly backup fails.

Each step can be run again without harm.

### The music list

`music-service` serves the owner's list of things to play from `/opt/home-control/music/music.yaml`
(`docs/STEP-12B.md` section 4). Make the folder **before the first release that has the service**: without it
`release.sh` stops with exit 94 before it removes or replaces anything on the box, and `deploy.sh` run by hand stops
before it changes anything. After making it, run `scripts/release.sh --redeploy <tag>`. As the deploy user, who owns
`/opt/home-control`, so no `sudo`:

```bash
mkdir -m 0755 /opt/home-control/music
```

Then make the list, `/opt/home-control/music/music.yaml`. `music.example.yaml` in the repository shows the form. An
empty list is:

```bash
printf 'entries: {}\n' > /opt/home-control/music/music.yaml && chmod 0644 /opt/home-control/music/music.yaml
```

The service reads it as uid 10001, so the folder must be `0755` and the file `0644`: an editor or a copy that leaves it
readable by its owner only shows as `unreadable`. Edit it in place: the folder is mounted read-only into the container,
so an editor that writes a new file and renames it over the old one is seen too, without a restart. A file that is
missing or wrong never stops the service, and never fails a deploy; the service says what it makes of it:

```bash
curl -s http://127.0.0.1:8785/v1/state | jq '.resources["library/home"].reported'
```

`list` is `ok`, `stale` (the file is wrong; the last good list is served) or `incomplete` (no right file has been read
since the service started; the entries that are right are served), and `problems` gives the line and the reason. The `music` section of `config.yaml` is optional. The
nightly backup takes the file (section 13).

A deploy of a release with `music-service` also publishes `ghcr.io/gregochr/home-control-music-service`: make that
GHCR package public once, like the others (section 9), or `release.sh` waits on it. The package is there once a commit
with the service has been merged to `main`.

### The `admin` section and the admin app

`admin-app` shows the devices in a browser, read-only, with **no login**. It binds `127.0.0.1:8784` always (it refuses to
start on any other address), so what reaches it is whatever you put in front of it; the remote address it sees is
always `127.0.0.1`. Needs no ufw rule. The example already has the right shape: `admin.sonos-url`, `admin.hue-url` and
`admin.deck-url` are IP literals or `localhost` (blank `deck-url` hides the deck card), and `admin.refresh` is `5s` to
`60s`, or `0s` for never. `admin.music-url` is `http://127.0.0.1:8785` when not set, so an existing `config.yaml` needs
nothing for the Music page; blank turns the page's contents, the music service's dot and its card off. To search from
that page, set `music.country`.

Artwork ids travel in the query of `/art/...` requests, so the app refuses to start when
`server.tomcat.accesslog.enabled` is true or the system property `jdk.httpclient.HttpClient.log` is set. Do not lower
the levels of `org.apache.coyote`, `org.apache.catalina` or `org.springframework.web` to DEBUG or below: they can log
art ids.

Reach it from other machines through Tailscale, never through a public address:

1. In the Tailscale admin console enable HTTPS certificates (DNS page), and add an ACL so that only your own devices
   can reach this machine's port 8443 (or the port you pick in step 2).
2. On the box, run `tailscale serve status` first: a port already served there is replaced, not shared. Then
   `tailscale serve --bg --https=8443 http://127.0.0.1:8784`, or another free port such as 10000 in place of 8443.
   Never `tailscale funnel`: that publishes the app, which has no login, to the internet.
3. Put the machine's MagicDNS name in `home.allowed-hosts` (section 8), or the app answers 403 for that Host name.
4. Without Tailscale, use a tunnel: `ssh -L 8784:127.0.0.1:8784 <box>` and open `http://127.0.0.1:8784`.

The Image workflow publishes `ghcr.io/gregochr/home-control-admin-app`; make that GHCR package public once, like the
others (section 9), or `release.sh` waits on it. To redeploy a tag from before an app existed (admin-app or
`music-service`), run `scripts/release.sh --redeploy <tag>` as usual: that tag's own `compose.yaml` and `deploy.sh`
know nothing of the app, so the script first stops and removes its container on the host (`docker compose rm -sf`,
against the files already there), takes it out of `release.json`, says so, and then deploys and checks only the apps
the tag has.

### Album art from outside hosts (`sonos.art`)

Radio favourites and rooms playing them carry art on public `https` hosts, which the service fetches itself
(ADR-0032). `outside: any` (the default) allows every public host, `off` brings back the lettered tiles, and `listed`
allows only the names in `outside-hosts`, matched exactly. An art host may answer with one redirect to another host,
often a CDN (ADR-0034); the service follows it only if the new host passes every rule again. So under `listed` the
redirect target's host **must be listed too**: a favourite whose art host redirects to a CDN stays lettered until the
CDN's name is in `outside-hosts`. The DEBUG log line for an art fetch says `redirectFollowed=true` but never names a host.

### What `household/home` can tell you about Sonos

```bash
curl -s http://127.0.0.1:8781/v1/state | jq '.resources["household/home"].reported'
```

- `eventsSilent: true`: the speakers' events are not arriving. Check ufw allows 3400/tcp from the speaker subnet
  (section 5), and `ip route get` above, then set `sonos.advertise-ip`. Commands still work; state comes from polling.
- `apiDisabled: true`: a speaker refuses the service. In the Sonos app, check the **Connection Security** (authorisation)
  setting, which blocks local control when it is on.
- `discovery`: how the speakers were found. `ssdp` and `mdns` are the normal paths: the service searches the LAN by both at once and needs no
  addresses (`ssdp` is shown if SSDP confirmed a speaker, otherwise `mdns`). `seed` means neither found anything (or only a household that is not wanted) and `sonos.seed-ips` was used instead; `seed-ips` is a rarely needed fallback for a LAN
  where multicast does not get through, not the way to run. `none` means neither found a speaker. If you expect `ssdp` or `mdns`
  and see `seed`, check that ufw allows 1905/udp from the LAN (section 5) and read the log: each search that dropped
  replies logs one line of counts per reason (`SSDP round found no speaker read=... reasons={...}`, or `mDNS round found no speaker read=... ignored=...
  parsed=... dropped=... reasons={...}`, at INFO when it found nothing and at DEBUG otherwise), and a search whose replies were not confirmed over TCP logs
  `Discovery claims were not confirmed ...`. None of these three lines holds an address, an id or a household. The reasons are `STATUS`, `LOCATION_MISSING`, `LOCATION_SCHEME`, `LOCATION_HOST`, `LOCATION_PORT_FORM`, `LOCATION_PATH`, `SOURCE`, `PORT`, `ENDPOINT`, `USN`, `HOUSEHOLD` and `UNREADABLE`; the mDNS round adds `MALFORMED`, `TRUNCATED`, `MULTIPLE`, `INCOMPLETE`, `OFF_LINK` and `ID`; the `LOCATION_*` ones say which part of the reply's `LOCATION` failed (scheme, host, port form or path), checked in that order.
  `mDNS search unavailable: <ExceptionClass>` (WARN, once per outage; `mDNS search available again` at INFO) is the only
  sign that mDNS is broken once no seeds are set: the service has no accepted local address yet, or no interface has
  it, or the group could not be joined.

### If the bridge's certificate is rejected

`hue-service` verifies the bridge's certificate against Signify's legacy root and the bridge ID, and there is no switch
to turn that off. If the bridge is on the newer certificate chain, `bridge/home` shows `tlsFailed` and the service logs
one warning with the issuer and the SHA-256 of the certificate's public key (SPKI). To look at the certificate from the
host (replace the address with the bridge's):

```bash
openssl s_client -connect 192.0.2.10:443 -showcerts </dev/null 2>/dev/null | openssl x509 -noout -issuer -dates -fingerprint -sha256
```

To compute the SPKI hash yourself, which is what `hue.tls.pin-sha256` takes:

```bash
openssl s_client -connect 192.0.2.10:443 </dev/null 2>/dev/null | openssl x509 -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256
```

Read the hash the service saw from its log, on the line that contains `Public key SHA-256`:

```bash
cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml logs --no-color hue-service | grep 'Public key SHA-256'
```

**Compare the two before pinning.** They must be identical. If they differ, something other than the bridge is
answering at that address, and the fix is not a pin. Then set `hue.tls.pin-sha256` to the hash (64 hex digits, colons
allowed), restart, and check that `bridge/home` leaves `tlsFailed`.

## 9. The first deploy

The Friday runbook with every command and expected result is [FIRST-DEPLOY.md](FIRST-DEPLOY.md); this section is the
background. Do it with the owner present, after ufw (section 5) is on. The owner does everything that needs `sudo`;
Claude does the read-only checks at the end.

**The short way.** Once the box prerequisites are done (sections 1 to 8, ufw on, `config.yaml`, the Hue key and the
`gh` token in place), `scripts/release.sh` on the owner's Mac does the tag, the GitHub Release, the public-package wait
and the whole of this section's deploy over ssh (see "Releasing" in DEVELOPMENT.md). A `v0.x` tag (choose minor or
patch) keeps the OpenAPI check advisory; only `v1.0.0` starts enforcement (AGENTS.md rule 4). The manual steps below are
the fallback, and they also cover a staged first deploy.

The checkout may be behind: the script brings it to origin/main and, if that changed the script itself, starts the new
one with the same arguments, and says so. `--redeploy` leaves the checkout alone, so it refuses to run when origin/main
has a different `release.sh`; run `git switch main && git pull --ff-only origin main` first, then the redeploy again. A checkout
whose `release.sh` predates this does neither: pull once by hand before using it.

**Choose the tag, then make the packages public (owner, on github.com).** A GHCR package exists only after its
first publish, and it starts private. The **Image** workflow's *Publish* job runs on every push to `main` and pushes
each service's image as `sha-<7 hex digits>` of the commit. Deploy the `sha-<short>` tag of a `main` commit whose Image
workflow passed. A `v*` tag also publishes; a `v0.x` tag keeps `openapi-diff` advisory and only `v1.0.0` starts enforcement (AGENTS.md
rule 4), so tagging a v0.x release is fine for a first deploy. Find the commit and its tag:

```bash
gh run list --workflow=image.yml --branch main --limit 5 --json headSha,conclusion,displayTitle --jq '.[] | "\(.headSha[0:7]) \(.conclusion) \(.displayTitle)"'
```

The tag is `sha-` plus those seven characters, from the newest line whose conclusion is `success`.

Then open each package (github.com, the owner's profile, **Packages**: `home-control-sonos-service`,
`home-control-hue-service`, `home-control-deck-adapter`, `home-control-admin-app`, `home-control-music-service`, then **Package settings**, **Change visibility**, **Public**).
The images hold nothing secret (`.dockerignore` keeps `.env`, `config.yaml` and `secrets/` out), and a public package
is why the host needs no registry token. Check each from a machine that is not logged in to GHCR (replace `sha-1234567`
with the tag):

```bash
for m in sonos-service hue-service deck-adapter admin-app music-service; do docker buildx imagetools inspect ghcr.io/gregochr/home-control-$m:sha-1234567 | head -n 3; done
```

**Put the files on the host.** `deploy.sh`, `compose.yaml` and `config.example.yaml` come from the commit you are
deploying (read the script once before running it; it runs no `sudo`). Replace `<full commit sha>`:

```bash
cd /opt/home-control && for f in compose.yaml scripts/deploy.sh config.example.yaml; do curl -fsSL -o "$(basename "$f")" "https://raw.githubusercontent.com/gregochr/home-control/<full commit sha>/$f"; done && chmod 0755 deploy.sh
```

The folder then holds `compose.yaml`, `deploy.sh`, `config.example.yaml`, `config.yaml` (section 8),
`secrets/hue.app-key`, `secrets/gh-token` and the folder `music/` (section 8). `deploy.sh` creates `compose.images.yaml` (the override with the verified
image digests) and `release.json` (the current and previous release, with each module's digest and tag; a deploy of only some modules
carries the others over unchanged, so a later rollback never removes a container it did not deploy). Neither is edited by hand.

`compose.yaml` stays valid before the override exists: each service's image is a fallback tag that does not exist
(`set-by-deploy-sh`), so `docker compose -f compose.yaml config` works anywhere, and a start without the override
fails to pull instead of running something unverified. The override replaces it with
`ghcr.io/gregochr/home-control-<service>@sha256:<digest>`.

**Deploy in stages.** The keys the deck shows come from the services' catalogues, and a key that matches nothing is
given a 60 s grace and then reported as unresolved, so the deck would show nothing until the keys are pinned. (A
malformed `deck` section, such as a wrong property name or a Companion URL that is not `127.0.0.1`, does stop
`deck-adapter` at start-up.) So the first deploy is staged: services first, then pins, then the deck:

1. Deploy the two device services only (`HC_MODULES` names the modules to deploy):

   ```bash
   HC_MODULES="hue-service sonos-service" /opt/home-control/deploy.sh sha-1234567
   ```

2. Pin the keys from the two catalogues (section 8).
3. Fill in the `deck` section (section 8).
4. Deploy every app (the default; the music folder must exist first, section 8). The release is one unit: if `deck-adapter` fails its start-up checks, the release
   fails and rolls back, and the rollback removes the adapter's container and restores hue and sonos from
   `release.json`.

   ```bash
   /opt/home-control/deploy.sh sha-1234567
   ```

5. Create the Companion variables (section 10).

`deploy.sh` looks up the tag's digest for every module, verifies each attestation (`--repo gregochr/home-control` and
the publish workflow as signer), writes the override, starts the modules, waits up to 180 s for them to be healthy
and, if one is not, rolls back to the previous release in `release.json` (or stops, on a first deploy). If it needs
root (Docker access, `jq`), it says which command the owner runs; it never runs `sudo` itself.

**Read-only checks (Claude, over Tailscale SSH):**

```bash
for port in 8781 8782 8783; do curl -s http://127.0.0.1:$port/actuator/health; echo; done
```

```bash
curl -s http://127.0.0.1:8782/v1/state | jq '.'
```

```bash
curl -s http://127.0.0.1:8781/v1/state | jq '.'
```

**Scan the logs for the app key (owner).** Only uid 10001 can read the key file, so the owner runs this and reports the
count; the key itself is never printed. `0` is clean:

```bash
cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml logs --no-color hue-service | sudo grep -c -F -f /opt/home-control/secrets/hue.app-key
```

The service's own TLS handshake with the bridge is the check that the Java certificate path works against the real
bridge: `bridge/home` in `/v1/state` must report the bridge reachable, with no `tlsFailed`. When that holds, finish
section 4 (destroy the spike's copies of the key).

## 10. Companion variables

`deck-adapter` sets Companion custom variables with `POST /api/custom-variable/<name>/value`. Companion answers 404
until the variable exists, so the adapter reports it as `missing` and keeps pushing the others. Create them by hand
(in the web UI, **Variables → Custom variables**, one per name, with an empty default value) or by importing a file
made from the real list:

1. On the owner's Mac, write a Companion import file from the adapter's list (custom variables only):

   ```bash
   ssh <host> 'curl -s http://127.0.0.1:8783/v1/variables' | jq '{version: 12, type: "full", custom_variables: ([.variables[].name] | to_entries | map({key: .value, value: {description: "Written by deck-adapter", defaultValue: "", persistCurrentValue: (.value | test("^music_[a-z0-9_]+_(name|item|play)$")), sortOrder: .key}}) | from_entries)}' > home-control-deck.companionconfig
   ```

2. **Export a backup first** (Import / Export → Export): importing custom variables **replaces** every existing custom
   variable.
3. Import / Export → Import the file, choose **Import, preserving unselected components** (never "Full reset"), and
   tick **Custom variables** only.

The list on the box is the source of truth, because it follows the `deck` section of the real `config.yaml`:

```bash
curl -s http://127.0.0.1:8783/v1/variables | jq -r '.variables[].name'
```

For the example configuration (`sonos-rooms: [lounge]`, `hue-zones: [lounge]`, `hue-scenes: [lounge_relax]`, no Hue rooms,
`music-entries: [calm, dinner]`) the names are:

```
deck_last_error
deck_sync_ts
hue_link
hue_online
hue_scene_lounge_relax_active
hue_sync_ts
hue_zone_lounge_brightness
hue_zone_lounge_on
music_calm_item
music_calm_name
music_calm_play
music_dinner_item
music_dinner_name
music_dinner_play
music_link
music_online
music_sync_ts
sonos_link
sonos_online
sonos_room_lounge_favourite
sonos_room_lounge_grouped
sonos_room_lounge_item
sonos_room_lounge_muted
sonos_room_lounge_online
sonos_room_lounge_playing
sonos_room_lounge_track
sonos_room_lounge_volume
sonos_sync_ts
```

Other keys give the same shapes: `hue_room_<key>_on` and `_brightness`, `hue_zone_<key>_on` and `_brightness`,
`hue_scene_<key>_active`, and `sonos_room_<key>_online`, `_playing`, `_grouped`, `_muted`, `_volume`, `_track`, `_favourite` (the key of the favourite the room is loaded with, or empty) and `_item`
(`<provider>:<type>:<id>` of the music item it is loaded with, or empty).

A music entry has `music_<key>_name`, `_item` and `_play`, and **these three have "Persist value" ticked**; the
music service also has `music_online`, `music_link` and `music_sync_ts`. They stay `unpushed` while the adapter has no
right list to take them from, and keep what Companion holds (`companion/README.md`); only `_play` is emptied for a moment around a change. A station's key needs the release with stations by number. Importing the file replaces every
custom variable with an empty one, the persisted ones too: the adapter fills them again within a minute, if the music
service answers with a right list.

On/off values are `1` and `0`, never `true` and `false`: a feedback compares with `1` (`_on`, `_playing`,
`_grouped`, `_muted`, `_online`, `hue_scene_<key>_active`). The `_link` variables hold `ok`, `syncing`, `stale` or `offline`.

**The grid.** Companion's editor starts with an 8×4 grid and puts UP, PAGE and DOWN keys in the first column; a Mini
shows only the top-left 3×2 of it. In **Settings → Buttons → Button Grid → Grid Size**, set rows 0 to 1 and columns 0 to
2, then delete the UP and PAGE keys, so the editor shows exactly the Mini's six keys.

A variable created late is picked up at the next resync (`deck.resync-period`, 60 s by default). Check that none is
left over: every entry should be `ok`. `missing` is a variable not yet created in Companion; `pending`, `parked` and
`unpushed` mean the push has not succeeded yet, and a minute later they should have become `ok`:

```bash
curl -s http://127.0.0.1:8783/v1/variables | jq -r '.variables[] | select(.status != "ok") | "\(.name) \(.status)"'
```

An empty answer means all are `ok`. And the sync variable advances every `deck.sync-period` (15 s by default):

```bash
curl -s http://127.0.0.1:8000/api/custom-variable/deck_sync_ts/value
```

## 11. Fan control (a Mac mini only)

`dockermacmini` is a Mac mini. Left alone, Ubuntu did not raise its fan: on 2026-12-11 the CPU sat at 85 to 96 °C
with the fan at about 2000 rpm (range 1800 to 5500). Installing `mbpfan` fixed it: 67 to 69 °C afterwards, with the
fan at 2500 to 3000 rpm, including after nearly two days of uptime.

```bash
sudo apt install mbpfan
sudo systemctl enable --now mbpfan
```

Check it any time. The package should report `active`, the CPU temperature is in thousandths of a degree (69000 is
69 °C) and the fan speed is in rpm:

```bash
systemctl is-active mbpfan
cat /sys/class/thermal/thermal_zone*/temp /sys/devices/platform/applesmc.768/fan1_input
```

Anything in the 50s to low 70s at idle is healthy. To undo it, run `sudo apt remove mbpfan` and reboot. Skip this
section on any host that is not a Mac.

## 12. The watch (alerts)

`watch.sh` runs every 5 minutes and pings [healthchecks.io](https://healthchecks.io) only when everything is well
(`docs/STEP-7.md` section 2): each app in `release.json` answers, no container has restarted 3 or more times in the last
hour, and `deck_sync_ts`, `sonos_sync_ts` and `hue_sync_ts` in Companion are fresh. When the pings stop, healthchecks.io
alerts, so a box that is off or a broken network alerts too. `release.sh` puts `watch.sh` and the two units (in
`/opt/home-control/systemd/`) on the box, so deploy a release that has them first. The user is the deploy user, which is
in the `docker` group (section 9); commands that say `$USER` are run while logged in as that user.

### The check

On healthchecks.io (the owner): create a check with **period 5 minutes** and **grace time 13 minutes**. A new check
there starts at a period of 1 day and a grace time of 1 hour, so change **both**, save, and look at the two numbers again
on the Checks page: with the defaults left in, the alert comes a day late. Alerts go to the account's e-mail address; add
the phone app or another channel there if you want one. The check's ping address is a secret: anybody who has it can keep
the check green. **Never open it in a browser to look**: that counts as a good ping and restarts the clock. Look at the
Checks page instead. A new check never alerts before its first ping.

### The address file

Type or paste it at a silent prompt, so that it reaches neither a command line nor the shell history (the parentheses
keep the `umask` and the variable to a subshell):

```bash
(umask 077 && read -rs -p "ping address: " u && printf '%s\n' "$u" > /opt/home-control/secrets/hc-ping-url)
```

```bash
chmod 0400 /opt/home-control/secrets/hc-ping-url
```

To change it, remove the file first (`rm -f /opt/home-control/secrets/hc-ping-url`), since it is read-only. The file
must be readable by its owner only, and hold one `https` address; otherwise the watch fails and says so. While it does
not exist the watch sends nothing and says it is not set up.

### The units

The units are templates, so the user's name is in the instance's name and the files are never edited. The owner installs
them, once, with `sudo`:

```bash
sudo cp /opt/home-control/systemd/home-control-watch@.service /opt/home-control/systemd/home-control-watch@.timer /etc/systemd/system/
```

```bash
sudo systemctl daemon-reload && sudo systemctl enable --now home-control-watch@$USER.timer
```

When `release.sh` says that an installed unit differs from the release's, run both commands again, then
`sudo systemctl restart home-control-watch@$USER.timer`. A new `watch.sh` needs nothing: the next run uses it.

### See that it turns green

Run it once, without waiting for the timer:

```bash
sudo systemctl start home-control-watch@$USER.service; sudo journalctl -u home-control-watch@$USER.service -n 20 --no-pager
```

The journal reads `watch: services: every check passed`, and the check on healthchecks.io turns green. If it does not,
the line says why. The same codes are in the check's log on healthchecks.io:

| In the journal | Meaning |
|---|---|
| `liveness:<app>` | the app does not answer 200 on its loopback port |
| `restarts:<app>` | 3 or more restarts in an hour (stays until 30 minutes after they have left that hour: up to about 90 minutes) |
| `no-container:<app>`, `docker-unreadable` | the watch cannot see a container; is the user in the `docker` group? |
| `stale:`, `future:`, `unreadable:<variable>` | a `*_sync_ts` variable is over 300 s old, over 60 s ahead, or not a number |
| `release-unreadable`, `unknown-app` | `release.json` is missing or odd |
| `state-unwritable` | `/var/lib/home-control-watch` cannot be written |
| `not set up` | there is no address file |
| `ping-refused` | healthchecks.io does not take the address: is it the right one? |
| `ping-failed` | it could not be reached, or it answered that the ping did not count (rate limited, say) |

Check that the timer is waiting:

```bash
systemctl list-timers 'home-control-watch@*'
```

### Test the alert

Stop the least important app and leave it for 25 minutes:

```bash
cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml stop admin-app
```

The next run logs `liveness:admin-app` and sends no ping. About 18 minutes after the last good ping (period and grace)
healthchecks.io sends the alert. Then start it again, and see the check go green and the "up" message arrive:

```bash
cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml start admin-app
```

## 13. Backups

`backup.sh` runs nightly at 02:30 (`docs/STEP-7.md` section 3). It saves Companion's own full export, `config.yaml`,
`release.json`, `compose.images.yaml`, `music/music.yaml` when there is one and a note of Companion's version in one
`home-control-YYYY-MM-DD.tar.gz`. It never takes anything from `secrets/`. A `music.yaml` that is a link or cannot be
read fails the backup, like the other files. A second timer copies the archives off the box every 4 hours. `release.sh` puts
`backup.sh` and its four units (in `/opt/home-control/systemd/`) on the box, so deploy a release that has them first.
Commands that say `$USER` are run while logged in as the deploy user.

Where things are, all in `/var/lib/home-control-backup` (mode 0700, the deploy user's; the backup's unit makes it):

| Path | What |
|---|---|
| `backups/` | the archives, 0600. The newest 14 and the newest 8 Sunday ones are kept |
| `last-backup` | when the last good backup was made (epoch seconds); the watch reads it |
| `last-copy` | when the last complete copy off the box finished; the watch reads it |
| `last-copy.of` | which backup that copy was made of |

**The export holds connection passwords**, so the archives are secrets: never put one in this repository, and keep the
folder on the other machine private.

### The check

The backup has a check of its own, so that an overdue backup cannot hide a dead service. On healthchecks.io (the owner):
a second check with **period 5 minutes** and **grace time 13 minutes**. As in section 12, a new check starts at a period
of 1 day and a grace time of 1 hour: change **both**, save, and look at them again on the Checks page, or the alert comes
a day late. And never open the ping address in a browser: that counts as a good ping and restarts the clock. The watch
(section 12) pings this check while the last good backup is under 36 hours old and, with a place set off the box, the
last copy there under 8 days 12 hours. Put its address in its own file, as in section 12:

```bash
(umask 077 && read -rs -p "ping address: " u && printf '%s\n' "$u" > /opt/home-control/secrets/hc-ping-url-backup)
```

```bash
chmod 0400 /opt/home-control/secrets/hc-ping-url-backup
```

A new check never alerts before its first ping, so see that it turns green (below).

### The units

The owner installs them, once, with `sudo`:

```bash
sudo cp /opt/home-control/systemd/home-control-backup@.service /opt/home-control/systemd/home-control-backup@.timer /opt/home-control/systemd/home-control-backup-copy@.service /opt/home-control/systemd/home-control-backup-copy@.timer /etc/systemd/system/
```

```bash
sudo systemctl daemon-reload && sudo systemctl enable --now home-control-backup@$USER.timer home-control-backup-copy@$USER.timer
```

When `release.sh` says an installed unit differs, run both commands again, then `sudo systemctl restart` for the two
timers. A new `backup.sh` needs nothing.

### A first run

```bash
sudo systemctl start home-control-backup@$USER.service; sudo journalctl -u home-control-backup@$USER.service -n 20 --no-pager
```

The journal ends `backup: tonight's backup is in place`, and `ls -l /var/lib/home-control-backup/backups` shows the
archive. Within 5 minutes the watch pings the backup's check, unless a place is already set off the box and nothing has
been copied to it yet.

A backup waits up to 60 s for a running deploy and then fails. It also fails, and says to deploy again, when
`release.json` and `compose.images.yaml` do not name the same images, as after a deploy that was killed half way.

A failed run changes nothing that was there, and is retried twice, 15 minutes apart. After three failures within 3 hours
`systemctl start` is refused until `sudo systemctl reset-failed home-control-backup@$USER.service`. The journal says which
step failed, never what was in a file. An export that fails its check (after a Companion upgrade, say) leaves no new
marker, so the check alerts when the last good backup is 36 hours old.

### Off the box

The copy goes by `rsync` over SSH, from the deploy user, to the machine that will keep it (a Mac that is often asleep is
fine). A unit cannot answer a prompt, so the key and the known host are set up first. Replace `<user>`, `<host>` and the
folder with your own; none of them goes into this repository.

Each step says which machine it is run on, "the box" or "the other machine"; the shell prompt shows which one you are on.
An alias from the deploy user's `~/.ssh/config` on the box works wherever `<user>@<host>` is written, in `COPY_TO` too.
If that file already names a key for the alias, and that key needs no passphrase and already logs in there, steps 2 and 3
are not needed: the check in step 4 (the one that prints `ready`) shows it.

1. On the other machine: turn on SSH (on a Mac, **System Settings, General, Sharing, Remote Login**) and make the folder,
   private: `mkdir -m 700 ~/home-control-backups`.
2. On the box, as the deploy user, if there is no key yet (no passphrase, since nobody is there to type it):
   ```bash
   ssh-keygen -t ed25519 -N '' -f ~/.ssh/id_ed25519
   ```
3. Print the public key on the box (`cat ~/.ssh/id_ed25519.pub`), and on the other machine add that line to
   `~/.ssh/authorized_keys`.
4. On the box, connect once by hand, **compare the fingerprint** with the one the other machine shows
   (run `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` on the other machine), and answer `yes`, so that the host is
   known. On the box:
   ```bash
   ssh <user>@<host> true
   ```
   Then, still on the box, check that it needs no password:
   ```bash
   ssh -o BatchMode=yes -o StrictHostKeyChecking=yes <user>@<host> true && echo ready
   ```
5. On the box, name the place in `/opt/home-control/backup.env`: one line, no quotes, no spaces, and nothing else but blank lines and
   `#` comments. It is read as data, never run. A path that does not start with `/` is below the user's home there.
   ```text
   COPY_TO=<user>@<host>:home-control-backups
   ```
6. On the box, copy once and look:
   ```bash
   sudo systemctl start home-control-backup-copy@$USER.service; sudo journalctl -u home-control-backup-copy@$USER.service -n 20 --no-pager
   ```
   The journal ends `backup copy: N backup(s) are off the box`.

With no `backup.env`, or one with only comments, nothing is copied and the watch does not check the copy; both journals
say so. Nothing is ever deleted on the other machine, so the archives add up there: they are small, and you may delete
old ones by hand.

### Restore

Rehearse this once. In this order:

1. Install Companion at the version in the archive's `companion-version.txt` (section 1).
2. **Before anything is imported**, bind Companion to the loopback address in `/etc/companion/config.yaml` (section 6).
   Without it Companion's API is open to the whole LAN.
3. Unpack the archive (`mkdir restore && tar -xzf home-control-YYYY-MM-DD.tar.gz -C restore`), and import
   `home-control.companionconfig` in Companion's web UI (**Import / Export**). The import **replaces** what is there.
4. **Before the deploy, on a new host**, what it cannot start without. A backup never holds the two secrets, so make them
   again:
   - the firewall rules (section 5);
   - the folders and the Hue key (section 4): a new key with the bridge's link button, in `secrets/hue.app-key`, mode
     0400 and owned by uid 10001;
   - `gh` and its token, in `secrets/gh-token` (section 7).
5. Put `config.yaml` in `/opt/home-control/`, mode 0644 (section 8). If the new host has another address, change
   `sonos.advertise-ip` where it is set. Leave `release.json` and `compose.images.yaml` in the `restore` folder: they say
   which images were running, and the deploy writes its own.
   Make the music folder and, if the archive has a `music.yaml`, put the list back before the deploy, which stops
   before replacing anything without the folder (section 8, "The music list"):
   ```bash
   mkdir -p -m 0755 /opt/home-control/music && install -m 0644 restore/music.yaml /opt/home-control/music/music.yaml
   ```
   An archive with no `music.yaml` needs only the folder.
6. Deploy the version `release.json` names (`scripts/release.sh --redeploy` on the owner's Mac, from an up-to-date
   checkout, or section 9).
7. Then the watch and the backup, which the deploy does not need: the two ping addresses (section 12 and above),
   `backup.env` and the SSH key (above), and the units (sections 12 and 13).

Delete the unpacked `restore` folder afterwards: the export in it holds passwords.
