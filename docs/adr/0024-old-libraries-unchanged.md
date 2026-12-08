# ADR-0024: The old client libraries stay unchanged

## Status

Accepted, 2026-12-05, by the owner (`CLAUDE.md`, "Architecture": "Leave the old libraries alone"; `docs/PLAN.md`
§1; `AGENTS.md`, "Deliberate decisions").

Notes: true of this repository: nothing here depends on either library, and the Hue and Sonos clients were written
from scratch (`hue.bridge`, `sonos.upnp`). Whether the libraries' own repositories are untouched is outside this
repository.

## Context

Two earlier libraries exist in other repositories:
- **`hue-java-client`**, used by CineLight: it talks to the Hue bridge's CLIP v2 API, but trusts every certificate,
  turns every error into `false` or `null`, has no timeouts, uses legacy units and Jackson 2, and would not pass this
  repository's gates. It has uncommitted local work (rooms, on/off, brightness) that CineLight needs.
- **`sonos-java-client`**, used by liminal: a client for the Sonos **cloud** API, not the local one this project uses
  (ADR-0010).

Both apps keep working on those libraries until they move onto the services (PLAN step 9). Changing a library to
suit this project would risk breaking an app that is not part of this work.

## Decision

- **Neither library is changed by this project.** CineLight and liminal keep their current clients until they
  move onto the services.
- **`hue-java-client` is a reference only**, for URL shapes, the room-to-`grouped_light` lookup and DTO shapes. No
  code is copied from it. Its uncommitted work should be committed in its own repository, for CineLight, outside
  this project.
- **The Hue and Sonos clients are written here**, inside their services, to this repository's standards.
- When CineLight and liminal move onto the services, they stop using the libraries; retiring the libraries is a
  decision for then.

## Options considered

- **Leave them alone, write new clients here (chosen).** No risk to the apps that use them; the new clients meet
  the gates from the start. Cost: a second Hue client exists for a while, and lessons in the old one have to be
  re-learned rather than inherited.
- **Fix `hue-java-client` and use it in hue-service.** Reuse, but its design (booleans for errors, no timeouts,
  trust-all TLS) would need rewriting anyway, and every change would ripple into CineLight.
- **Extend `sonos-java-client` with the local API.** Same library for both APIs, but the cloud and local APIs share
  almost nothing, and liminal would carry code it doesn't use.
- **Move CineLight and liminal onto the services first.** Would retire the libraries sooner, but the services must
  exist and be proven first; the move is step 9.

## Consequences

- Good: CineLight and liminal can't be broken by this project before they choose to move.
- Good: hue-service's client verifies TLS, bounds every call and types every result, with no inherited shortcuts.
- Bad: CineLight keeps its insecure, timeout-free Hue client (a hung bridge blocks its Plex webhook) until step 9.
- Bad: two codebases describe the same bridge until then.
- Risk accepted: the reference library's shapes may lag the bridge's API; the services are tested against fixtures
  captured from the real bridge, not against the library.

## Related

- `CLAUDE.md`, "Architecture"; `docs/PLAN.md` §1 ("hue-java-client"), §11 question 9 (what CineLight and liminal
  need) and §10 step 9.
- `AGENTS.md` deliberate decision on `hue-java-client` as a reference.
- ADR-0010, ADR-0011.
