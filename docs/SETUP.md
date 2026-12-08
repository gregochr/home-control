# Setup

How to set up the host that runs everything: `dockermacmini`, Ubuntu 24.04 on x86_64, reached over Tailscale SSH.
It must be on the same LAN as the Sonos speakers and the Hue bridge.

| Part | Runs as | Port |
|---|---|---|
| Bitfocus Companion (owns the USB Stream Deck) | systemd service `companion` | 8000 (web UI and HTTP API) |
| `sonos-service` | Docker, host network | 8781, plus 3400 for speaker events |
| `hue-service` | Docker, host network | 8782 |
| `deck-adapter` | Docker, host network | 8783 |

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
curl -s -o /dev/null -w "%{http_code}\n" http://localhost:8000/api/custom-variable/does_not_exist/value
```

`404` is the right answer for a variable that does not exist: the API is reachable and needs no token. Every
variable `deck-adapter` pushes must be created in Companion first (**Variables → Custom variables**), or importing
the config in `companion/` does it.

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

ufw is not on yet, and enabling it in the wrong order locks the owner out of SSH. Do it in this order, all as the
owner, in a session that has a second SSH connection open:

1. Allow what must keep working **before** anything is denied: SSH, and the box's existing services (see
   `sudo ss -ltnp` for what listens, and allow each port that other machines use). Replace `192.0.2.0/24` with the
   real LAN subnet.

   ```bash
   sudo ufw allow in on tailscale0 to any port 22 proto tcp
   ```

   ```bash
   sudo ufw allow from 192.0.2.0/24 to any port 22 proto tcp
   ```

2. Then the defaults.

   ```bash
   sudo ufw default deny incoming
   ```

   ```bash
   sudo ufw default allow outgoing
   ```

3. Then `hue-service`'s port, from the LAN and from Tailscale only:

   ```bash
   sudo ufw allow from 192.0.2.0/24 to any port 8782 proto tcp
   ```

   ```bash
   sudo ufw allow in on tailscale0 to any port 8782 proto tcp
   ```

4. Turn it on, and check from a second terminal that SSH still connects before closing the first:

   ```bash
   sudo ufw enable
   ```

   ```bash
   sudo ufw status verbose
   ```

Port 8000 (Companion) is **not** opened: it is bound to the loopback address, below. The Sonos ports (8781, 3400 and
the SSDP source port) are added when `sonos-service` arrives. These containers use the host network and publish no
ports, so ufw's rules apply to them as to any host process.

## 6. Companion on 127.0.0.1

Companion's HTTP API has no authentication, so it must not be reachable from the LAN. In the web UI
(`http://dockermacmini:8000` until this is done) open **Settings → Network** and set the bind address to `127.0.0.1`,
then apply. Afterwards the UI is reached through an SSH tunnel (`ssh -L 8000:127.0.0.1:8000 <host>`) or
`tailscale serve`. Check, on the host:

```bash
ss -ltn | grep ':8000'
```

The listening address must read `127.0.0.1:8000`, never `0.0.0.0:8000` or `*:8000`. `deck-adapter` and the alerting
timer reach Companion on `localhost`, so nothing else changes.

## 7. The `gh` token

`scripts/deploy.sh` verifies each image's attestation with `gh attestation verify`, and `gh` insists on a token even
for a public repository. A fine-grained token with **no permissions at all** is enough, and is the least a token can
be. Make it on github.com as the owner:

1. **Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token.**
2. Resource owner: the repository's owner. Repository access: **Public repositories** (read-only). Permissions: leave
   every one unset. Expiration: a year at most, with the date in the owner's calendar.
3. Install `gh` on the host (the owner's `sudo apt install`, if it is missing). Keep the token in a file only the
   deploy user can read, typed at a silent prompt so it never reaches a command line or the shell history:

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
- `home.rooms`, `hue.pins` and the rest as you want them (next part).

### Pinning keys to ids from `GET /v1/catalogue`

Keys for rooms, zones, scenes and lights are derived from their names. A key stays put only if it is pinned to the
resource's hashed `id`, so a rename in the Hue app does not change an API path. Once the service is running:

```bash
curl -s http://127.0.0.1:8782/v1/catalogue | jq '.'
```

Copy the `id` of each resource you rely on into `hue.pins` under the key you want (`rooms`, `zones`, `scenes` or
`lights`; see the comments in `config.example.yaml`), then restart the service:

```bash
cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml restart hue-service
```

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

Do this with the owner present, after ufw (section 5) is on. The owner does everything that needs `sudo`; Claude does
the read-only checks at the end.

**Publish the image, then make it public (owner, on github.com).** A GHCR package exists only after its first
publish, and it starts private. Tag a release from `main` and wait for the **Image** workflow's *Publish* job:

```bash
git tag v0.1.0 && git push origin v0.1.0
```

Then open the package (github.com, the owner's profile, **Packages**, `home-control-hue-service`, **Package
settings**, **Change visibility**, **Public**). The images hold nothing secret (`.dockerignore` keeps `.env`,
`config.yaml` and `secrets/` out), and a public package is why the host needs no registry token. Check it from a
machine that is not logged in to GHCR:

```bash
docker buildx imagetools inspect ghcr.io/gregochr/home-control-hue-service:v0.1.0
```

**Put the files on the host.** `deploy.sh` and `compose.yaml` come from the tag you are deploying (read the script
once before running it; it runs no `sudo`):

```bash
cd /opt/home-control && for f in compose.yaml scripts/deploy.sh; do curl -fsSL -o "$(basename "$f")" "https://raw.githubusercontent.com/gregochr/home-control/v0.1.0/$f"; done && chmod 0755 deploy.sh
```

The folder then holds `compose.yaml`, `deploy.sh`, `config.yaml`, `secrets/hue.app-key` and `secrets/gh-token`.
`deploy.sh` creates `compose.images.yaml` (the override with the verified image digests) and `release.json` (the
current and previous release). Neither is edited by hand.

`compose.yaml` stays valid before the override exists: its `hue-service` image is a fallback tag that does not exist
(`set-by-deploy-sh`), so `docker compose -f compose.yaml config` works anywhere, and a start without the override
fails to pull instead of running something unverified. The override replaces it with
`ghcr.io/gregochr/home-control-hue-service@sha256:<digest>`.

**Deploy:**

```bash
/opt/home-control/deploy.sh v0.1.0
```

It looks up the tag's digest, verifies the attestation (`--repo gregochr/home-control` and the publish workflow as
signer), writes the override, starts the service, waits up to 180 s for it to be healthy and, if it is not, rolls back
to the previous release in `release.json` (or stops, on a first deploy). If it needs root (Docker access, `jq`), it
says which command the owner runs; it never runs `sudo` itself.

**Read-only checks (Claude, over Tailscale SSH):**

```bash
curl -s http://127.0.0.1:8782/actuator/health
```

```bash
curl -s http://127.0.0.1:8782/v1/state | jq '.'
```

```bash
curl -s http://127.0.0.1:8782/v1/catalogue | jq '.'
```

**Scan the logs for the app key (owner).** Only uid 10001 can read the key file, so the owner runs this and reports the
count; the key itself is never printed. `0` is clean:

```bash
cd /opt/home-control && docker compose -f compose.yaml -f compose.images.yaml logs --no-color hue-service | sudo grep -c -F -f /opt/home-control/secrets/hue.app-key
```

The service's own TLS handshake with the bridge is the check that the Java certificate path works against the real
bridge: `bridge/home` in `/v1/state` must report the bridge reachable, with no `tlsFailed`. When that holds, finish
section 4 (destroy the spike's copies of the key).
