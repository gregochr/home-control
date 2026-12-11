# Step 6: `docs/API.md` and the `companion/` folder

PLAN §10 step 6: "`companion/` layout and variables for the Mini, `docs/API.md` (including the statements of 3.7).
The public repo gets only a placeholder Companion export template; the real export stays in the private backup."
STEP-5 ("What step 6 needs from step 5") lists what step 5 hands over: the variable names and values, `GET
/v1/variables`, `deck.VariableList` and the button request shape.

Plan v2 (2026-12-11), after two review lenses (code and Companion source; privacy, security and scope). Three PRs:
**6.0** first, **6a** in parallel with it (different files), **6b** after 6.0 merges.

## 6.0. Placeholders everywhere public, and a scan that keeps them there

The reviews found that `config.example.yaml` (public, on `main`) uses the owner's real Sonos room and Hue zone names
for `default-coordinator`, `deck.variables` and the comments (and a comment value that looks like a real favourite),
none of them on PLAN §8's placeholder list. 6b would generate two more public files from it.

- **Replace them** in `config.example.yaml` with placeholders (`lounge`, `bed1`, `guest_room`, scene
  `lounge_relax`, a favourite such as `radio_one`), and add one placeholder scene to `deck.variables.hue-scenes`
  so the generated variable list has a `hue_scene_*` entry. Update every test, pact, doc and `docs/SETUP.md`
  passage that pins the old example names (`ExampleConfigTest` in all three modules, SETUP's variable list).
  Reword PLAN §11 Q3 so it describes the deck's resources without naming real rooms.
- **A public-file scan** (`PublicFilesScanTest`, deck-adapter test tree, plain JUnit; reuse the existing fixture
  scanners' rules where they fit, without changing what `SonosFixtureScanner` bans in sonos-service's own
  resources). It walks every tracked text file outside `src/` (`*.md`, `*.yaml`, `*.yml`, `*.json`, `*.txt`,
  `*.sh`, `companion/**`, `pacts/**`) found from the repo root, and rejects: an IPv4 address other than
  `127.0.0.1`, `0.0.0.0` in documented bind statements, or RFC 5737 ranges; any 100.64.0.0/10 address; MAC and
  EUI-64 shapes; `RINCON_`, `Sonos_` household ids and `uuid:` values with real-looking hex; a Companion
  `surfaces`, `userconfig` or serial key in `companion/**`. Allowed fakes are listed once, in the test. It must
  have fails-before evidence for each rule (a planted sample per rule, in a test-only temp dir, not the repo).
  Real resource names can't be detected by pattern; the placeholder rule for names stays a review rule.
- **`scripts/ci-docs-only.sh`**: `docs/API.md` and `companion/**` are not docs-only (their tests must run), with
  cases in its test.
- Not in 6.0: rewriting git history. The names are already in history; whether that matters is the owner's call
  (queued for Friday).

## 6a. `docs/API.md`

One document for any client of the services (CineLight, liminal, the admin app, a future Apple Home bridge), not
for the deck.

**Contents**
1. **Overview.** Ports (8781 sonos, 8782 hue); the LAN/Tailscale trust boundary; no authentication, and
   `X-Client-Id` is a label, not authentication. What a caller sends: `X-Client-Id` (a valid key; **required** on
   `GET /v1/events`, 400 without it; elsewhere anything invalid is labelled `invalid`); `Content-Type:
   application/json` when there is a body; an empty body or `{}` for bodyless commands; no `Origin` (403
   `forbidden-origin`); a `Host` on the allowed list (403 otherwise).
2. **The shared shape** (PLAN §3): `/v1/{kind}/{key}`, the key rules, `GET /v1/state`, `GET /v1/catalogue`, desired
   and reported state with the reserved `online` and `gone` members (H6b), and **every problem type**, built from
   the `ProblemType` enum (status, type URI, when it is returned, `Retry-After` where sent), including command
   outcome problems (`device-error`, `device-timeout`).
3. **Commands**: 202 with a command id and `Location`, `GET /v1/commands/{id}`, the outcome states, `GET
   /v1/commands`, queue bounds and the full-queue answer.
4. **Events**: `GET` and `HEAD /v1/events`, the envelope, snapshot first then changes, the `id` format,
   `Last-Event-ID`, heartbeats, and what a client does on each event type.
5. **sonos-service**: every endpoint in its `openapi.json`, with a curl example each (placeholder keys), and **the
   request body fields written out** (most bodies are untyped in `openapi.json`, so the document is the reference
   for them: checked against the controllers). The reported fields of each resource, including `household/home`
   (`apiDisabled`, `eventsSilent`, `discovery`, `playersFound`, `unresolved`) and rooms. Plays with `members` and
   `volume` (5.4a), streams, favourites, `group-volume` and its caps.
6. **hue-service**: the same for its endpoints (`/v1/{kind}/{key}/…` with `kind` `rooms` or `zones`), body fields
   for `light` and the commands that take one, `bridge/home` (`keyRejected`, `tlsFailed`, `unresolved`) and
   `all-off`, group fields (`snapshotAt`, `gone`), snapshot and restore and its in-memory lifetime.
7. **What clients must know**: every statement of PLAN 3.7.
8. **Versioning**: `/v1`, the OpenAPI breaking-change check from v1.0.0, the changelog.

**Rules**
- Placeholder names only (PLAN §8); addresses `127.0.0.1` or RFC 5737. **Never** curl a running service or the box
  for examples, never read the private backup or `/opt/home-control`; hand-write ids (hashed ids like
  `0123456789abcdef`, command ids, epochs).
- Every statement is checked against the code, not only the plan. Where they differ the code wins; a plan error is
  fixed in this PR, a code bug is reported to the planner. The untyped request bodies are reported to the planner
  as a finding (typing them is a separate API change).
- **`ApiDocumentationTest`** (one per service, plain JUnit). API.md has one section per service, each starting with
  an exact marker heading (`## sonos-service`, `## hue-service`); shared endpoints are listed in each service's
  section. Within a section, endpoint headings are exactly `### METHOD /path` with `openapi.json`'s template
  verbatim (`{room}`, `{kind}/{key}`, …). The test asserts the set of `(method, path)` in the section **equals** the
  set in that service's `openapi.json`, both sets non-empty, and prints the difference both ways. Curl examples
  are not parsed. `/actuator/health` is documented in a separate "Operations" section, not checked. Fails-before
  evidence in both directions (a heading removed; a bogus heading added).
- The test proves the endpoint list, not that the 3.7 statements are true: those are checked in review.
- `README.md` links to it.

## 6b. `companion/` (after 6.0)

The layout is the owner's product decision (PLAN §7: "designed in step 6 with the owner"), and hand-written
buttons from Companion's source are the least verifiable part. So the template holds **what every layout needs**
(the connections and the custom variables); the layout is a proposal in the README, built as buttons only after the
owner confirms it on the hardware.

**Files**
- `companion/variables.txt`: the names `VariableNames.all(layout)` gives for `config.example.yaml`'s
  `deck.variables`, sorted, one per line. The layout is bound the way production binds it (Spring's `Binder` over
  the YAML, then the adapter's own validation; no hand-parsing). `CompanionFilesTest` (deck-adapter, plain JUnit)
  fails with the expected content when the file differs; a documented `-Dcompanion.write=true` run writes it (as
  the pacts are regenerated).
- `companion/home-control.companionconfig`: **plain JSON** in Companion's export format **version 12**
  (`FILE_VERSION`; Companion 5.1.3 upgrades imports from 12 to 17), derived from `bitfocus/companion` at tag
  `v5.1.3` (`shared-lib/lib/Model/ExportFormat.ts`, `companion/lib/ImportExport/`) and the Generic HTTP module's
  config schema. Top-level keys exactly `version`, `type: "full"`, `instances` and `custom_variables` (no `pages`,
  `surfaces`, `triggers`, `userconfig`, settings or build stamp from a real box):
  - two `generic-http` instances, labels `sonos` and `hue`, `prefix` `http://127.0.0.1:8781` and `:8782`,
    `lastUpgradeIndex: -1` so the module fills its own defaults;
  - every name in `variables.txt` as a custom variable with an empty default.
  `CompanionFilesTest` checks: it parses; the top-level keys are exactly those; the custom variables equal
  `variables.txt`; the only URLs are those two prefixes (ports 8781 and 8782 only; never 8000 or 8783); no other
  address anywhere in the file.
- `companion/README.md`:
  - **Import**: Companion web UI, Import/Export, choose **connections** and **custom variables** only. Importing a
    section **replaces** it (custom variables are wiped first, and the buttons if that section were chosen), so do
    it on a fresh Companion or after an export. Never a full reset import. The Generic HTTP module may need
    installing from the module store first. Companion's bind address stays `127.0.0.1` (PLAN O11).
  - **Buttons**: every button action is Generic HTTP `POST` with body empty or `{}` and header
    `{"X-Client-Id":"deck"}` (the module has no connection-level headers), on a path from API.md.
  - **Feedbacks**: on/playing/active from the matching variable; a service's keys grey when
    `$(internal:time_unix) - $(custom:<svc>_sync_ts) > 90` (PLAN §7, STEP-5 check 7; never on `_link`, which reads
    `offline` at once); the status key shows `deck_last_error`, the `*_online` and `*_link` values, and goes red
    when `deck_sync_ts` is older than 90 s.
  - **The proposed layout** for the Mini (2×3), for the owner to confirm in 5d. Home page: Sonos play/pause; Hue
    toggle; a scene recall; Sonos page; Hue page; all-off (PLAN §7 has it on the home page; whether it needs a
    two-press confirm is the owner's call). Sonos page: play/pause, next, previous, volume up, volume down, back.
    Hue page: toggle, on, off, two scene recalls, back. (No brightness keys: there is no bodyless brightness step
    endpoint; adding one would be an API change for the owner to ask for.)
  - **Export**: after any change, export from the UI to the private backup (PLAN §9), never to this repo: the real
    export holds real names and the Stream Deck's serial.
  - **Variables on the box**: create them from `GET /v1/variables` (real names) or import the template and add the
    real ones.
  - The template was built from Companion's source, not exported from a running Companion; the first import is a
    5d hardware check.
- STEP-5's 5d list gains: the template imports on 5.1.3; the owner confirms or changes the layout (then the real
  buttons are made in the UI and exported privately).
- PLAN §7 and §10 step 6 updated to match (this PR, since it merges after 6a).

## Decisions to record

`AGENTS.md` deliberate decisions: only a placeholder template is public and the real export is private (O17,
already decided, so no ADR); the template holds connections and variables only, buttons wait for the owner; the
template is built from source and import-tested in 5d. No ADR: nothing here changes the architecture.

## Delivery

Each PR: Sonnet in a worktree, `./mvnw clean verify` and the linters (shellcheck, yamllint, actionlint where
touched), a `changelog.d/` entry, a ready PR, Codex, CI green and zero Sonar issues before merge. Nits go to
`docs/NITS.md` under step 6.
