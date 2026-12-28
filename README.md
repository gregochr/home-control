# home-control

Local services for the devices in a smart home, each with the same REST and event API, so every home app talks
to devices through one place instead of carrying its own client.

| Module | What it is | Status |
|---|---|---|
| `platform-core` | The shape every device service shares: command queues, event streams, errors, health | started |
| `platform-client` | What a client of the services shares: following an event stream | started |
| `hue-service` | Philips Hue over the bridge's local CLIP v2 API | planned |
| `sonos-service` | Sonos over the speakers' local UPnP API | planned |
| `deck-adapter` | Pushes device state into Bitfocus Companion variables for a Stream Deck | planned |

First clients: a Stream Deck (through Companion), CineLight and liminal. Heating, a doorbell and an Apple Home
bridge are on the roadmap.

- API for clients (Sonos, Hue, events, errors): [docs/API.md](docs/API.md)
- Plan and API design: [docs/PLAN.md](docs/PLAN.md)
- Building, quality gates and the PR workflow: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)
- Review rules: [AGENTS.md](AGENTS.md)

```bash
./mvnw clean verify
```
