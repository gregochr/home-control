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

## 4. Hue application key

Coming with `hue-service` (build step 3).

## 5. Running the services

Coming with the first service (build step 3): `config.yaml` and `.env` from their examples, then
`docker compose up -d`.
