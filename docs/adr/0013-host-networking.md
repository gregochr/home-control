# ADR-0013: `network_mode: host` for every container

## Status

Accepted, 2026-12-05, by planning (`CLAUDE.md`, "Architecture"; `docs/PLAN.md` §3.5 and §9; `AGENTS.md`,
"Deliberate decisions"). Spike 1c tested SSDP, SUBSCRIBE and NOTIFY from a host-network container through ufw
(2026-12-05).

Notes: `compose.yaml` sets `network_mode: host` in the shared `x-service` anchor; only hue-service is in it so far.
ufw was installed but **inactive** at the spike; enabling it is an owner change on the box (`docs/SETUP.md`), not
something the repo can check.

## Context

sonos-service finds speakers with SSDP: a multicast M-SEARCH whose replies come back as unicast to the sending
port. Speakers then call the service back with NOTIFY on an address and port the service advertises in each
SUBSCRIBE, so the advertised address must be one the speakers can reach, on the LAN. Docker's default bridge
network puts containers behind NAT on a private range, which breaks both: multicast doesn't cross it, and the
container's own address is not reachable from the speakers. The services also share a box with other production
services, so the exposure of each port matters.

## Decision

- **Every service container uses `network_mode: host`**, for uniformity, not only sonos-service.
- Docker publishes no ports, so **ufw rules apply directly**, default deny incoming: 8781 and 8782 from the LAN and
  `tailscale0`; 3400/tcp (NOTIFY) from the speaker subnet only; SSDP replies only to the fixed source port
  (`sonos.ssdp-port`, default 1905); deck-adapter's 8783 bound to `127.0.0.1` with `server.address`.
- The service chooses its advertise address from the route to a known speaker and refuses loopback, Docker bridge and
  Tailscale ranges unless `advertise-ip` names one.
- Containers are otherwise hardened: read-only root, `cap_drop: [ALL]`, `no-new-privileges`, memory, CPU and PID
  limits.

## Options considered

- **Host networking for every container (chosen).** Multicast and callbacks just work; addresses in logs are real;
  ufw sees real ports. Cost: no network isolation between the containers and the host, and port clashes are the
  host's problem.
- **Bridge networking with published ports.** Isolation, but SSDP multicast doesn't cross the bridge, and the NOTIFY
  callback would need the host's address configured by hand plus a published port. Docker's published ports also
  bypass ufw's INPUT rules, which would undo the firewall.
- **macvlan or ipvlan.** Each container gets a LAN address, so multicast works, but the host cannot talk to its own
  macvlan containers without extra setup (the adapter and Companion are on the host), and DHCP or static addresses
  must be managed per container.
- **Host networking for sonos-service only.** Less exposure for hue-service and the adapter, but two networking
  models to reason about, and deck-adapter reaches Companion on loopback anyway.

## Consequences

- Good: no NAT surprises; the same firewall rules hold whatever compose does.
- Good: deck-adapter reaches Companion and the services on `127.0.0.1`.
- Bad: a container can bind any host port and reach any host service; hardening and ufw carry the isolation.
- Bad: the firewall is part of the security design (ADR-0014) but lives outside the repo; a box rebuilt without it
  exposes the service ports and the NOTIFY listener to the whole LAN.
- Risk accepted: a port clash with another service on the box fails startup rather than being remapped.

## Related

- `docs/PLAN.md` §3.5 ("Network boundary"), §5.2 (local address, SSDP), §5.8, §9 ("Compose hardening");
  `docs/SPIKE-1C.md` A and C results; `docs/SETUP.md`.
- ADR-0010, ADR-0012, ADR-0014.
