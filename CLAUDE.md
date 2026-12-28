# Project: home control (smart home device services)

## Goal
The foundation of a long-lived smart home platform: one local service per kind of device, each with the same shape
of REST and event API, so every home app talks to devices through these services instead of carrying its own
client. Sonos and Philips Hue come first. Heating, a doorbell and other devices follow as new services built the
same way, and Apple Home is a likely future client.

The Stream Deck (through `deck-adapter`), CineLight (`~/IdeaProjects/plex-webhooks`) and liminal
(`~/IdeaProjects/liminal`) are just the first clients. Design every API for any client, never for one of them.

The deck is driven by Bitfocus Companion on a headless Ubuntu 24.04 box (likely `dockermacmini`, reachable over
Tailscale SSH). Everything runs on that box, on the same LAN as the speakers and the bridge.

The detailed plan (endpoints, config, events, layout) is in `docs/PLAN.md`. Keep it in step with this file.

## Architecture (decided 2026-12-05)
- **Five Spring Boot apps in one Maven multi-module repo:** `sonos-service`, `hue-service`, `deck-adapter`,
  `admin-app` (from step 8) and `music-service` (step 12.3, ADR-0041: the owner's list of things to play, a source
  with no device; built in 12.3b.1 and added to `compose.yaml` in 12.3b.2), plus the shared `platform-core` and
  `platform-spring-boot-starter` library modules. The event history's module, `history` (step 13, ADR-0044: SQLite),
  holds only its store so far; it becomes an app in 13b.1b.
  Java 25, Spring Boot 4.1. One `compose.yaml` runs the apps with `network_mode: host` (Sonos discovery uses SSDP
  multicast, and speakers must reach the event callback).
- **The services own the devices.** Each holds the only connection to its devices: discovery, event subscriptions,
  reconnects, TLS checks. Callers never talk to a speaker or the bridge directly.
- **Commands respond fast:** validate, enqueue, return 202. Device calls happen asynchronously, in order per
  resource, with a Sonos household topology read/write lock, a per-coordinator lock around each whole transport
  sequence, and one FIFO rate limiter per Hue bridge. Unknown names return 404. A device already known to be
  offline returns 503, so callers such as CineLight can give up at once.
- **State out:** each service keeps an in-memory state store fed by device events, serves `GET /v1/state`, and
  streams changes as server-sent events on `GET /v1/events` (a full snapshot first, then changes, resumable).
- **Companion** runs on the host as a systemd service, installed with the official companion-pi `install.sh`. It
  owns the USB Stream Deck and is configured through its web UI on :8000. Companion is NOT containerised.
- **Button presses:** Companion's Generic HTTP module calls the two services directly.
- **deck-adapter** follows both event streams and pushes changes into Companion custom variables with
  `POST /api/custom-variable/<name>/value` (`Content-Type: application/json`, the value as a JSON string: Companion 5.1.3 answers 400 to an empty `text/plain` body and trims `text/plain` values, so only JSON can set "" or keep spaces; changed 2026-12-11). Variables must exist in Companion first (it returns
  404 otherwise), so the exported Companion config defines them all. Button feedbacks key off those variables. No
  polling from Companion.
- **admin-app** (step 8, decided 2026-12-11) is the second client: read-only web pages over both services, rendered
  on the server with no JavaScript, bound to `127.0.0.1:8784` only and reached through `tailscale serve` or an SSH
  tunnel. It reads the services on request, sends no command, and relays Sonos art from sonos-service, so the
  browser never reaches a service or a speaker (ADR-0029, ADR-0030; detail in `docs/STEP-8.md`).
- **Hue:** the bridge's local CLIP v2 HTTPS API. Bridge IP and bridge ID come from config and the app key from a
  secrets file; no discovery. Verify the bridge certificate against Signify's root CA and the bridge ID. The client
  is written here and lives inside `hue-service`; `~/IdeaProjects/hue-java-client` is a reference only.
- **Sonos:** the speakers' local UPnP/SOAP API, not the Sonos cloud API. Discover speakers by SSDP and mDNS together (ADR-0031),
  with static IPs in config as a rarely needed fallback. Subscribe to UPnP events, received on a small JDK HTTP listener (Spring MVC does not
  route the `NOTIFY` method). The client is written here, Spring-free, inside `sonos-service`.
- **Every device service has the same shape**, provided by `platform-core` (Spring-free) and
  `platform-spring-boot-starter`: resources at `/v1/{kind}/{key}`, commands that return 202 with a command id and
  an outcome, desired and reported state, one event envelope on `GET /v1/events`, RFC 9457 problem JSON, a committed
  OpenAPI document, JSON logging and bounded per-resource command queues. A new device type is a new module that
  adds resource kinds, not new conventions. Detail in `docs/PLAN.md` §3.
- **Services never call each other.** Anything that combines devices (a "movie mode", the deck, Apple Home) is a
  client of the services, not part of them.
- **Leave the old libraries alone:** `hue-java-client` (used by CineLight) and `sonos-java-client` (cloud API, used
  by liminal) are not changed by this project.

## Scope for v1
- Sonos: play/pause, next/previous, volume up/down and set, mute, unmute and mute toggle (per room), set every
  room of a group to one volume (each capped at its own maximum), group/ungroup, play a named favourite, play a stream URL (for liminal later); a play can name
  the member rooms and a volume to set before audio starts. A `household/home` state resource mirrors Hue's
  `bridge/home`.
- A `GET /v1/catalogue` on both services listing rooms, zones, scenes, lights and favourites, each entry saying
  whether its key is pinned (`pinned`, step 8), and a `GET /v1/commands` listing recent outcomes (admin and
  debugging).
- Hue: on/off/toggle a room, set brightness and colour temperature with a transition (for CineLight later), step
  brightness up or down relatively (for dials, `docs/STEP-10.md`), recall a named scene, all-off (`POST /v1/bridge/home/all-off`), and snapshot a room's lights then fade back to that
  snapshot over a long transition (for CineLight's closing credits later; the snapshot lives in memory).
- `GET /v1/state`, `GET /v1/events`, `GET /v1/commands/{id}` and `/actuator/health` on both services;
  `/actuator/health` and a loopback-only `GET /v1/variables` (variable names and push status, never values) on the
  adapter.
- Config via a mounted YAML file (key overrides pinned by device id, allowed Host names, Companion URL, Hue bridge
  IP and ID), plus a compose secrets file for the Hue app key. Rooms, zones, scenes and favourites are discovered.
- Structured (JSON) logging, and graceful handling when a speaker or the bridge is offline.
- Tests: unit tests with the device clients mocked, Sonos XML parsing against saved responses, Pact consumer tests
  in deck-adapter and admin-app verified by both services (REST and event messages), MockMvc tests for the command
  endpoints, and a `MockRestServiceServer` contract test for the Companion variable push (Companion isn't ours, so no
  pact there).
- `docs/API.md` describing both services' REST and event API for other callers.
- A `companion/` folder for exported Companion config, with a README explaining import/export.
- A `docs/SETUP.md` covering the Companion install, the udev check, `docker compose up`, and creating the Hue app
  key.
- **Rolled into v1 (owner, 2026-12-07):** the admin screens with the artwork proxy (`docs/PLAN.md` step 8;
  read-only, loopback only, inside the LAN/Tailscale boundary; the art endpoints `GET /v1/favourites/{alias}/art`
  and `GET /v1/rooms/{room}/art` are permanent `/v1` API for any client, owner 2026-12-11), and curved ramps in the
  services followed by moving liminal and CineLight onto them (step 9). Build order: 4, the hardening phase H (after
  4d), 5, 6, 8, 9, then 7 and the nit sweep 7a last. Step 5b is built alongside H (owner, 2026-12-09), to keep
  delivery moving.
- **Brought forward (owner, 2026-12-26):** music sources, Apple Music first (`docs/STEP-12.md`), before liminal goes live and
  before CineLight (9h).

## Engineering standards (the goldenhour bar, from day one)
Build it properly: the codebase starts clean, so every gate is a hard failure from the first commit, with no
budgets or allowlists to pay down. `./mvnw verify` runs the same gates locally as CI. The detail is in
`docs/PLAN.md` §8 (testing) and §9 (operations).
- Checkstyle (goldenhour's style rules plus its metrics limits), SpotBugs with FindSecBugs, ArchUnit layering rules,
  package-cycle checks and Maven dependency analysis (from hardening step H4).
- JaCoCo per class: 95% lines, 90% branches. Changed lines in a PR: 90%.
- PIT mutation testing on every PR, with a threshold.
- SonarCloud with its quality gate on new code. The GitHub repo is public (owner, 2026-12-05), as goldenhour is.
- Pact for service APIs, OWASP Dependency-Check, CodeQL, Dependabot, and linting for workflows, Dockerfiles and
  shell scripts.
- Never lower a threshold or add a suppression to make a build pass without asking.
- **Get it right, not fast** (owner, 2026-12-08): this code becomes the core of the smart home, so correctness
  comes before delivery speed.
  - Every review finding about behaviour is fixed in its PR, including a speculative race, a torn read or an
    ordering edge. Only pure style or naming may be a nit.
  - Tests prove their claims deterministically: a test that can pass by luck of the schedule is a should-fix.
  - A PIT score at the threshold is not enough: kill the survivors that point at untested behaviour.
  - Foundational PRs (a new module, a concurrency core, shared infrastructure) get at least two independent
    review lenses before the PR opens, as well as Codex.
  - A PR merges only with **zero open SonarCloud issues**, code smells included, even when the quality gate
    passes. Sonar issues are fixed, never suppressed and never nits.

## ⚠️ Opus plans, Sonnet implements (owner rule, 2026-12-05)
An Opus (or Fable) session plans and reviews; it never edits source, tests, build files or workflows itself, not
even a one-line fix. Docs-only edits such as plans and this file may be written by the planning session.
1. **Plan**, then **review the plan adversarially** with subagents sized to the risk (one or two lenses for a
   small fix; several lenses plus refuters for a cross-cutting change). Fold the findings into the plan.
2. **Delegate the build to Sonnet:** the Agent tool with `model: "sonnet"` and `isolation: "worktree"` (never
   `subagent_type: "fork"`, which ignores the model). The brief carries the plan, the files, the tests to write,
   the gates to run (`./mvnw clean verify` and the linters) and the `changelog.d/` entry. Sonnet runs the gates
   until green.
   For stability loops on threaded or HTTP tests (owner, 2026-12-06): repeat in one JVM with a throwaway
   `@RepeatedTest` or suite wrapper (never committed), use `-Dtest=` for only the changed classes, add
   `-o -q -Djacoco.skip -Dcheckstyle.skip -Dspotbugs.skip`, run the load check as 4 loops in parallel with
   separate build dirs, stop at the first failure, keep the default test patience, then one full gated `verify`.
3. **Review the diff** read-only and send any fixes back to Sonnet, then follow the PR workflow below.

## How every change is made
Follow `docs/DEVELOPMENT.md` ("How a change is made"): a feature branch, `./mvnw clean verify` green, a
`changelog.d/` entry, a ready PR, then fix what CI and Codex find. Squash-merge only when CI is green, SonarCloud
shows zero open issues on the PR, and Codex has given 👍 on the exact head commit. Review rules for Codex and
everyone else are in `AGENTS.md`; keep its "deliberate decisions" list current when a decision is taken.

**Never wait for GitHub's Mac runner** (owner, 2026-12-24): the check "Shell tests — release.sh under macOS bash 3.2"
often sits queued or is cancelled because GitHub has no Mac free. It is not a required check. As soon as everything else
is ready to merge and it has not run, run `/bin/bash scripts/test/release.test.sh` on the owner's Mac, on the PR's head
commit. If it passes, merge and say so on the PR; if the PR changes nothing under `scripts/` or `.github/`, merge
without running it. A run that started and failed is a real failure and is fixed.

**Architecture decisions** are recorded in `docs/adr/` (index and template in its README): a new one gets an ADR
in the same PR, and `AGENTS.md`'s deliberate-decisions entry links to the ADR where one exists.

**Nits don't block** (owner, 2026-12-07): a review finding rated "nit" goes into `docs/NITS.md` under its step,
in the same PR, and is fixed in the nit sweep before v1 is tagged (PLAN §10, 7a). Must-fix and should-fix findings
are fixed before the PR merges. Anything that can lose state, leak an identifier or flake a build is never a nit,
and since 2026-12-08 nothing about behaviour is a nit (see "Get it right, not fast").

## Out of scope for v1
An Apple Home bridge, heating and doorbell services, auth beyond the LAN/Tailscale boundary (and so any config
write API in the admin app), multi-deck support, a second bridge or household per instance, and correlating rooms
across services (a combining client does that). Keep the design open to all of them.
