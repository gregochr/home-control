# ADR-0036: Relative brightness is done by the bridge

## Status

Accepted, 2026-12-22, after the probes in `docs/FIRST-DEPLOY.md` section 11 confirmed it on the bridge. Plan and results:
`docs/STEP-10.md`.

## Context

A dial needs "a bit brighter". The service could read the group's level, add to it and set the result, as Sonos volume
does. For Hue that has two problems: the level is unknown between a scene recall and the bridge's next report, and one
absolute level for the group may flatten a scene whose lights differ.

## Decision

`brightness/up` and `brightness/down` send the bridge a `dimming_delta`, and the bridge applies it to each lit light.
The service decides only whether the group is on. From off, up sets an absolute level (the step) and down does nothing.
Down never turns the lights off.

## Options considered

- **Compute an absolute level in the service.** Works on any bridge, but needs a level it sometimes does not have.
  It was the fallback had the probes failed; they passed.
- **Leave it to each client.** Every client would repeat the same lost-step bug.
- **`SetRelativeVolume`-style symmetry with Sonos.** Sonos avoids its relative call because a room's cap could be
  overshot. Hue has no cap, so that reason does not apply.

## Consequences

- `desired` carries no brightness after a step on a lit group; clients show the reported level.
- A PUT resent after a connection reset can, very rarely, apply a step twice. Accepted.
- A step on a lit group, or a down that does nothing, never starts or renews a settling value: it only carries the
  state before it (`CommandSpec.carriesOver`, platform-core).
- The one-call-a-second limit still applies, so a dial moves the lights in merged steps, each with a short fade.
- A step's `transitionMs` is at most 800 ms, because the bridge applies a delta to the level in the middle of a fade, so
  overlapping fades lose steps and leave equal lights unequal.
