# ADR-0016: Process-only health and an in-process watchdog

## Status

Accepted, 2026-12-05, by planning, from the first and second reviews (`docs/PLAN.md` §3.6 and §9; `AGENTS.md`,
"Deliberate decisions": health is about the process only; no container gets the Docker socket).

Notes: matches the code: `LivenessRegistry` with computed checks, `Watchdog` (evaluates every 5 s, halts after 60 s
of continuous failure through `Runtime.getRuntime()::halt`), an always-UP `devices` health contributor, only
`health` exposed by actuator, and the compose healthcheck on liveness. The alerting timer (PLAN §9) is step 7 and
not built.

## Context

The services run under compose with `restart: unless-stopped`, and `deploy.sh` gates a release on every container
becoming healthy (ADR-0023). Devices go offline often and for reasons a restart can't fix: a speaker unplugged,
the bridge rebooting. If device reachability made a container unhealthy, a deploy would fail and roll back because
a speaker was unplugged. On the other hand a process can wedge (a stuck queue worker, a dead event loop) while the
JVM stays up and answers HTTP. Common fixes, like an autoheal container, need the Docker socket, which is root on a
box shared with production services.

## Decision

- **Liveness and readiness cover the process only**: queue workers alive and not overdue, event loops alive, the
  NOTIFY listener and the Hue stream loop running. An unplugged speaker or offline bridge never makes a container
  unhealthy.
- **Device reachability is state**, not health: `online`, `apiDisabled` and `tlsFailed` on `bridge/home`,
  `household/home` and each resource; plus an informational `devices` health component that **always reports UP**.
- **An in-process watchdog** evaluates the liveness checks every 5 s; one failing continuously for 60 s is logged at
  ERROR and the process calls `Runtime.halt(1)`. `restart: unless-stopped` restarts it with Docker's back-off.
- **No container gets the Docker socket**, and there is no autoheal container.
- Actuator exposes `health` only, with details hidden, so health never shows device addresses on a LAN port.

## Options considered

- **Process-only health with a halting watchdog (chosen).** Deploys don't depend on the house's devices, and a
  wedged process heals itself without extra privileges. Cost: a check that is wrong can halt a healthy process
  every 60 s; the checks must be computed, not pinged, and tested at their boundaries.
- **Device reachability in health.** One place to look, but restarts can't fix a device, and an offline speaker
  would block deploys and cause restart loops.
- **An autoheal container watching health.** A common pattern, but it needs the Docker socket (root on the box).
- **No watchdog; rely on the JVM exiting.** Simple, but a wedged worker never exits.
- **Kubernetes-style probes only.** There is no orchestrator here; compose's healthcheck only marks a container
  unhealthy and doesn't restart it.

## Amendment, 2026-12-17: a bash probe, not a JVM

The container healthcheck (image `HEALTHCHECK` and compose) is `docker/healthcheck.sh`, installed at
`/opt/healthcheck/probe.sh` (root-owned, mode 0555): bash's `/dev/tcp` sends `GET /actuator/health/liveness` to
`127.0.0.1:${HEALTH_PORT}` and passes only on an `HTTP/1.1 200` status line, failing after 3 s without an answer. It
replaces a Java probe that started a JVM every 10 s (idle CPU spikes). The semantics are unchanged: liveness only.

## Consequences

- Good: the deploy gate tests the release, not the devices.
- Good: a wedged queue or event loop is restarted within about a minute, with no privileged helper.
- Bad: a `halt` loses in-memory state (Hue snapshots, settling, the event ring), and clients see a new epoch.
- Bad: device problems don't show in `docker ps`; they need `GET /v1/state` or the alerting timer.
- Risk accepted: liveness thresholds (`max-run` + 30 s, then 60 s) set how long a wedge lasts before the halt.

## Related

- `docs/PLAN.md` §3.6 (health, watchdog), §9 ("Self-healing", "Alerting"); `docs/STEP-2.md` 2a ("Time, liveness and
  the watchdog"), 2b (queue liveness) and 2c ("Health").
- ADR-0013, ADR-0023.
