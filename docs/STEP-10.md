# Step 10: relative Hue brightness (dials)

Owner decision, 2026-12-21: the owner is moving to a Stream Deck + (8 keys, 4 push-and-turn dials) and asked for the
API it needs. Sonos already has what a dial calls (`volume/up`, `volume/down`, `mute/toggle`). Hue has only an absolute
`PUT …/light`. The decision is recorded in [ADR-0036](adr/0036-relative-brightness-by-the-bridge.md).
**Draft: not built. The probes in FIRST-DEPLOY section 11 come first (section 6).**

## 1. Why the client can't do it

- A client's brightness (`hue_zone_<zone>_brightness`) lags the bridge, so a quick turn computes several steps from one
  stale level and loses all but one.
- After a scene recall `desired.lighting` is `{on, activeScene}` with no brightness, so "the current level plus 5" has
  no known answer until the bridge reports. The service would have the same problem if it computed the level itself.

## 2. The API

| Method and path | Body (optional) |
|---|---|
| `POST /v1/rooms/{room}/brightness/up`, `/brightness/down`; the same under `/v1/zones/{zone}/…` | `{"step": n, "transitionMs": n}` |

- `step`: an integer from 1 to 100, in percentage points. Absent: `hue.brightness-step` (new optional key, default 5,
  1 to 100, checked at start-up).
- `transitionMs`: as everywhere else, 0 to 6,000,000. Absent: the bridge's own default.
- Checks run in the usual Hue order (503, 404, 400, 429). Answers 202; `Prefer: wait` works as for any command.
- Command names: `brightness-up` and `brightness-down`.
- Not idempotent, so not safe to retry blindly.

**Behaviour**

| Group is | up | down |
|---|---|---|
| on (or unknown) | every lit light rises by the step, clipped at its maximum | every lit light falls by the step, clipped at its minimum; **never turns off** |
| off | turns on at `step` percent | nothing: `succeeded` with `noop: true`, and no bridge call |

## 3. The command: `BrightnessStepSpec(direction, amount, transitionMs)`

- **Family** `lighting`; **depends on** `lighting`; **reads at run time** (whether the group is on). Like a toggle it
  therefore supersedes nothing.
- **Stale after 5 s**, as every relative command. It is the first Hue command that can go stale, so `HueSpec`'s javadoc
  ("none ever goes stale") changes.
- **Combines** with an adjacent earlier step of the **same direction**: amounts add, at most 100, and the later
  command's transition wins (absent if it gave none). An up and a down never combine: either can clip, so they are not
  inverses.
- **Covered by** `off` and all-off (they cover everything), a scene recall, and a `light` that sets `brightness`.
  `RecallSpec.covers` and `LightSpec.covers` gain it. Not covered by `on`, a `light` without brightness, or a restore.
- **Ramps:** the default `onRamp` applies: a step cancels the group's ramp as `overridden` when accepted, and
  overlapping groups' ramps when it runs. A Hue ramp is not rebased (a Sonos volume nudge is).
- **`desired(before)`**
  - before off, up: `{on: true, brightness: amount}`; before off, down: `before` unchanged.
  - otherwise `{on: true, brightness: clip(before.brightness ± amount), mirek: before.mirek}`, brightness null if it was
    null, clipped to 1..100, `activeScene` dropped.
  - It is a **prediction for display**. The bridge's group brightness is a mean, so a clipped light makes the real value
    differ; then the settle timeout ends it. Nothing is ever computed from it and sent, except whether the group is on.

## 4. The bridge call

One `PUT grouped_light/{id}`, taking one group slot at the limiter:
- on, or unknown: `{"dimming_delta":{"action":"up|down","brightness_delta":n},"dynamics"?}`
- off and up: `{"on":{"on":true},"dimming":{"brightness":n},"dynamics"?}`
- off and down: no call. `Succeeded(noop)`, decided before the limiter.

On or off is `context.before()`, frozen when the head is taken, which is the accepted rule for Hue commands (AGENTS.md).

**What a dial feels like.** The limiter sends at most one group call a second for the whole bridge. A turning dial
sends its first step at once (if the bridge is idle), then one merged step about every second. A `transitionMs` near
1000 joins those into one glide. The limit is not raised here.

## 5. What else changes

- `hue-service/openapi.json`, `HueApiSchemas`, `HueApiSummaries`; `HueProperties`; `config.example.yaml`.
- `docs/API.md`: the two endpoints, the command names, `dropped_stale`, merging, and the "not safe to retry" list.
- `docs/PLAN.md` 3.3 (staleness, dependency and cover rules), 6.1 and section 10; `AGENTS.md` deliberate decisions.
- `companion/README.md`: a dial table for a Stream Deck +. No new variable: `hue_zone_<zone>_brightness` exists.
- No change to `platform-core`, `deck-adapter` or `sonos-service`. If the build finds one is needed, it stops and
  comes back to the plan.

## 6. Order

1. Plan review (two lenses), folded in here.
2. **Probes (owner; FIRST-DEPLOY section 11).** They decide section 4. If the bridge refuses `dimming_delta` on a group
   or does not keep the lights' differences, the fallback is an absolute level computed by the service, and this plan
   changes before any code.
3. Build (Sonnet), one PR. 4. Hardware check after the release: a real dial on a lit scene.

## 7. Tests

- `BrightnessStepSpecTest`: every row of section 3, including null brightness, null `on`, both clips and the cap at 100.
- Queue tests on the real planner: ten ups become one command of the summed amount with the last id; up then down stay
  two; scene, step stays two in order; step then scene, `off` or `light{brightness}` is superseded; step then `on` or
  `light{mirek}` is not; a step older than 5 s is `dropped_stale` and one just under runs (manual ticker).
- Executor tests against `FakeBridge`: the exact JSON of each row of section 4; off and down makes no call and takes no
  limiter slot; a step just after a recall sends a delta; a step cancels its own and an overlapping group's ramp.
- MockMvc: both kinds, both directions, no body, each invalid field, 404, 503, 429. `HueButtonBodylessTest` gains both.
- Configuration: default, override, 0 and 101 refused at start-up.

## 8. Out of scope

Relative colour temperature, relative group volume (O8 stands), and any change to the limiter's rate.

## Review log

(Filled in by the plan review.)
