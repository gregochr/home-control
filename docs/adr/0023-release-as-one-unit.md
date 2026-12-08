# ADR-0023: A release is one unit, deployed by script and rolled back whole

## Status

Accepted, 2026-12-05, by the owner (deploy by script over Tailscale SSH, no self-hosted runner: PLAN §9 and §12,
"v2 → v3"). "The release stays one unit for health and rollback" was confirmed by the coordinator in the STEP-5
review (2026-12-07) and recorded in `AGENTS.md`.

Notes: `scripts/deploy.sh` today waits on every module in `HC_MODULES` (only `hue-service` by default) and rolls
all of them back from `release.json`. **The fix for rolling back across an added module** (remove the containers of
modules the previous release didn't have, restore and wait only on the rest) is planned for step 4e or 5d and is
not in the script yet, although `AGENTS.md` already describes it. The release images are published and attested
for hue-service only; sonos-service and deck-adapter join in 4e and 5d.

## Context

All three apps live in one repository (ADR-0002) and run on one box shared with other production services. The
repository is public, so a self-hosted runner on that box would let a fork PR run its own workflow there, as root
through Docker. The owner deploys rarely, by hand, over Tailscale SSH. A deploy must be verifiable (which image
runs), reversible (back to the last good set) and safe to repeat.

## Decision

- **A release is a `vX.Y.Z` tag of the whole repository.** CI publishes each module's image with provenance and an
  SBOM, and attests it; images are referenced by digest, never by tag.
- **`scripts/deploy.sh vX.Y.Z`**, run by the owner, looks up the tag's digests, verifies each attestation, writes
  the digests into a compose override, brings everything up, and polls for up to 180 s, failing on `unhealthy`,
  `exited`, `restarting` or a rising restart count. It holds a lock file and keeps release state in
  `release.json`.
- **The release is one unit**: the health gate covers every module, and on failure the whole previous set is
  restored. A deck-adapter that fails its startup checks rolls hue-service and sonos-service back too.
- **No self-hosted runner** is registered to the repository. Automating deploys later means a GitHub-hosted job
  joining the tailnet with an ephemeral key and a forced-command SSH key.
- A release may only add optional config keys, so the previous image still starts on the new `config.yaml`.

## Options considered

- **One unit, by script (chosen).** A release is one known-good set that `release.json` can describe, and rollback
  restores it exactly. Cost: a client's failure (the adapter) takes the device services back a version.
- **Per-module health and rollback.** Isolates failures, but creates partly deployed releases that no single record
  describes, and versions of the services and adapter that were never tested together.
- **Per-module releases with separate tags.** True independence, but three version lines in one repository and a
  compatibility matrix to track.
- **A self-hosted runner on the box.** Push-button deploys, but a public repository makes it a path to root on a
  production box.
- **Pull-based updates (Watchtower and similar).** Automatic, but needs the Docker socket and deploys whatever is
  pushed, without attestation checks or a health-gated rollback.

## Consequences

- Good: every running image is attested and pinned by digest; rollback never depends on a mutable tag.
- Good: Dependabot merges never reach the box by themselves; only a tagged release does.
- Bad: a bad deck configuration rolls back working device services; a device-service hotfix ships the adapter too.
- Bad: until the added-module fix lands, a release that adds a module and fails cannot roll back cleanly (the new
  module has no previous image).
- Risk accepted: deploys are manual and depend on the owner being available.

## Related

- `docs/PLAN.md` §9 ("Deploy", "Images", "Pinning"), §4 (optional config keys); `docs/STEP-3.md` 3d;
  `docs/STEP-5.md` 5d and "Interpretation choices" 16; `scripts/deploy.sh`.
- `AGENTS.md` deliberate decisions on the self-hosted runner and on the release as one unit.
- ADR-0002, ADR-0016.
