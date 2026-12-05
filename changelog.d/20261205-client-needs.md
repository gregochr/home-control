### Docs — What liminal and CineLight need

- **CineLight** only recalls a start or stop scene with a 10 s transition, and reads scenes, rooms, zones and the bridge's status. The plan already covers the recall; `GET /v1/catalogue` covers the reads.
- **liminal:** a Sonos play can now name its member rooms and a volume to set before audio starts, as one command. Setting every room of a group to one volume moves into v1. Hue transitions have no cap of ours below the bridge's maximum.
- **Curved ramps** (cubic Hue fades, logarithmic volume) belong in the services. They are planned as step 9, after v1, along with the liminal bugs found on the way.
- **Admin screens** are mocked up and planned as step 8, after v1. `GET /v1/commands` lists recent outcomes with the calling client.
- **API review** (six lenses and a refuter) of these additions, folded into the plan:
  - Keys follow names, and keys clients rely on are pinned by device id. State carries a hashed `id`.
  - Setting volume on several Sonos rooms sets each room, each capped at its own maximum. There is no proportional group volume. A new `household/home` resource carries Sonos discovery status.
  - A request's `Host` must now be an IP literal, `localhost` or a configured name (this reverses an earlier decision). Companion is bound to loopback. Request bodies are limited, and there is a per-address cap on event streams.
  - New problem types, an `abandoned` outcome, `Prefer: wait` on command lookups, and a real status in each 202. A new step 2b.1 PR makes the platform changes this needs, before 2c.
  - Both Signify root CAs ship. Hue scene keys are `<group>_<scene>`. Brightness is a decimal percentage. All-off moves to `POST /v1/bridge/home/all-off` and supersedes queued lighting commands.
  - Step 9 now specifies the ramp curves exactly, with resume after a restart, cancellation rules and golden tests against liminal's calculators. Hardware checks are listed under steps 3, 4, 5 and 9.
