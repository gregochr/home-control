# Step 10: relative Hue brightness (dials)

Owner decision, 2026-12-21: the owner is moving to a Stream Deck + (8 keys, 4 push-and-turn dials) and asked for the
API it needs. Sonos already has what a dial calls (`volume/up`, `volume/down`, `mute/toggle`). Hue has only an absolute
`PUT …/light`. The decision is recorded in [ADR-0036](adr/0036-relative-brightness-by-the-bridge.md).
**Reviewed through two lenses (2026-12-21), not built. The probes in FIRST-DEPLOY section 11 come first (section 6).**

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
| without dimmable lights (`reported.brightness` is null while the group is known) | `conflict`, `reason: no-brightness`, no bridge call | the same |

- On a partly lit group only the lit lights change; an unlit one stays off.
- The no-dimmable case reads `reported`, never `desired`, whose brightness is null after a recall or a step.
- `up` at 100 is `succeeded` without `noop` (Sonos reports `noop` at its cap; Hue does not know its lights' limits).

## 3. The command: `BrightnessStepSpec(direction, amount, transitionMs)`

- **Family** `lighting`; **depends on** `lighting`; **reads at run time** (whether the group is on). Like a toggle it
  therefore supersedes nothing.
- **Stale after 5 s**, as every relative command. It is the first Hue command that can go stale, so `HueSpec`'s javadoc
  ("none ever goes stale") changes.
- **Combines** with an adjacent earlier step of the **same direction**: amounts add, at most 100, and the later
  command's transition wins (absent if it gave none). An up and a down never combine: either can clip, so they are not
  inverses.
- **Covered by** `off` (it covers everything), a scene recall, and a `light` that sets `brightness`. All-off sweeps it by
  family and sequence, so `AllOffSpec.covers` does not change.
  `RecallSpec.covers` and `LightSpec.covers` gain it. Not covered by `on`, a `light` without brightness, or a restore.
- **Ramps:** the default `onRamp` applies: a step cancels the group's ramp as `overridden` when accepted, and
  overlapping groups' ramps when it runs, unless it turns out to do nothing. A Hue ramp is not rebased (a Sonos volume nudge is).
- **`desired(before)`**
  - off, up: `{on: true, brightness: amount}`; off, down: `before` unchanged;
  - otherwise `{on: true, brightness: null, mirek: before.mirek}`, as after a recall. **No level is predicted:** the group's
    brightness is a mean, so a clipped light makes a prediction wrong, it would never settle by report, it would compound
    over a turn, and a ramp without `from` would start from it. Clients show the reported level meanwhile. A ramp without
    `from` straight after a step fails `no-brightness` until the next report, exactly as after a recall today.

**A no-op must leave settling alone (a small `platform-core` change).** `DesiredTracker.succeeded` replaces the family's
settling value after every success. A down on an off group would then hold "off" for seconds, and if the group were lit
from outside meanwhile the next `up` would send "on at 5 %" to a room at 80 %. New rule: a `Succeeded` with `noop` and no
`applied`, from a command that has a family, leaves that family's settling value and its timer untouched.

**A restore must not hold the old value.** `RestoreSpec.desired` is the value before it, held for up to 60 s, so an `up`
during a restore from off would read "off" and cut the fade to 5 %. `RestoreSpec.settlesOnApply()` becomes true: it has no
target of its own to wait for. This also corrects a toggle pressed during a restore.

## 4. The bridge call

One `PUT grouped_light/{id}`, taking one group slot at the limiter:
- on, or unknown: `{"dimming_delta":{"action":"up|down","brightness_delta":n},"dynamics"?}`
- off and up: `{"on":{"on":true},"dimming":{"brightness":n},"dynamics"?}`
- off and down: no call. `Succeeded(noop)`, decided **before** `RampOverrides.cancelOverlapping` and the limiter, and no
  overlapping group's settling is cleared. (The group's own ramp was already cancelled when the step was accepted.)

`PutBodies` chooses the form from `before`, not `target`, which says `on: true` in both cases.

**Errors on a partly lit group.** The client treats any `errors[]` as a failure. If the bridge moves the lit lights but
also reports an unlit one as "soft off" (probe 7), a failure would invite a retry that doubles the step. If the probe shows
that, exactly that case counts as success; the rule is written here from the probe before the build.

**Accepted, and recorded in AGENTS.md**
- `BridgeTransport` resends a PUT once after a connection reset with no answer, so a step can very rarely apply twice. The
  usual cause is an idle connection the bridge had closed, where not resending would lose the first click.
- If the group goes off from outside just before a step, the delta may do nothing until the service hears of it. The delta
  never carries `on: true`, because that would light the unlit lights of a partly lit group.
- A step frozen as "off" while an overlapping zone's scene is ahead at the limiter lands after it, at `step` percent.

On or off is `context.before()`, frozen when the head is taken, which is the accepted rule for Hue commands (AGENTS.md).

**What a dial feels like.** The limiter sends at most one group call a second for the whole bridge. A turning dial
sends its first step at once (if the bridge is idle), then one merged step about every second. A `transitionMs` near
1000 joins those into one glide, provided the bridge steps from a fade's target (probe 8); if it steps from the level in
between, the advice changes to a shorter fade. The limit is not raised here.

## 5. What else changes

- `hue-service/openapi.json`, `HueApiSchemas`, `HueApiSummaries`; `HueProperties`; `config.example.yaml`.
- `docs/API.md`: the two endpoints, the command names, the `noop` and `dropped_stale` rows, merging, the "not safe to
  retry" list, and "What clients must know" item 6 (`transitionMs`). It says that a merged step keeps the first one's
  5 s limit, and that the limit covers the wait to start, not the wait at the limiter.
- `docs/PLAN.md` 3.3 (staleness, dependency, cover and no-op rules), 6.1, 6.6 (restore no longer settles) and section 10;
  `AGENTS.md` (section 4's list, and its entry on restore's settle time); the `CLAUDE.md` v1 Hue scope line; ADR-0036 to
  Accepted; a `changelog.d/` entry.
- `companion/README.md`: a dial table for a Stream Deck +, and its "no bodyless brightness step endpoint" line goes. No new variable: `hue_zone_<zone>_brightness` exists.
- `platform-core`: only the no-op rule of section 3. No change to `deck-adapter` or `sonos-service`, and no pact change. If the build
  finds one is needed, it stops and comes back to the plan.

## 6. Order

1. Plan review (two lenses), folded in here.
2. **Probes (owner; FIRST-DEPLOY section 11).** They decide section 4. If the bridge refuses `dimming_delta` on a group
   or does not keep the lights' differences, the fallback is an absolute level computed by the service, and this plan
   changes before any code.
3. Build (Sonnet), one PR. 4. Hardware check after the release: a real dial on a lit scene.

## 7. Tests

- `BrightnessStepSpecTest`: every row of section 3, including null `on` and the merged cap at 100.
- Queue tests on the real planner: ten ups become one command of the summed amount with the last id; up then down stay
  two; scene, step stays two in order; step then scene, `off` or `light{brightness}` is superseded; step then `on` or
  `light{mirek}` is not; a step older than 5 s is `dropped_stale` and one just under runs (manual ticker).
- Executor tests against `FakeBridge`: the exact JSON of each row of section 4; off and down makes no call and takes no
  limiter slot; a step just after a recall sends a delta; a step cancels its own and an overlapping group's ramp.
- Regressions from the review: off, down, lit from outside at 80, up sends a delta; off sent, down before the report keeps
  the settling "off"; restore from off, up mid-fade sends a delta; a no-op down leaves an overlapping zone's ramp running;
  a step then a ramp without `from`; no dimmable lights; a partly lit group's errors, by the rule the probe sets.
- `platform-core`: a no-op keeps the settling value and its timer; a real success still replaces them; a Sonos volume
  no-op behaves as before.
- `RequestSchemaAgreementTest`, `OpenApiDocumentTest` and `HueApiErrorsTest` gain the endpoints.
- MockMvc: both kinds, both directions, no body, each invalid field, 404, 503, 429. `HueButtonBodylessTest` gains both.
- Configuration: default, override, 0 and 101 refused at start-up.

## 8. Out of scope

Relative colour temperature, relative group volume (O8 stands), hold-to-dim (the bridge's `stop` action), and any change to the limiter's rate.

## Review log

2026-12-21, two lenses.
- **Queue and state:** 3 must-fix (a no-op's settling value; restore's held value; the predicted brightness feeding ramps),
  4 should-fix (no-op before the ramp cancel; the dark-room delta; a resent delta; `PutBodies` needs `before`), 3 nits. All
  folded in; the resend and the dark-room window are accepted and documented.
- **API, bridge and probes:** 4 must-fix (the fade probe could not tell its two answers apart; partly lit errors; one-light
  zones; ids in the output), 5 should-fix (off probes, the service's view, no dimmable lights, forgotten files, call
  spacing), 3 nits. All folded in. CLIP v2 documents `dimming_delta` with `dynamics` on `grouped_light`, clipping at the
  minimum or maximum; that each light moves separately is an inference, which probe 5 settles.
