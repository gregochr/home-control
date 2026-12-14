# ADR-0031: Find Sonos speakers over mDNS as well as SSDP

## Status

Accepted, 2026-12-13, by the owner, who also decided to build it now, to remove every seed from the box once mDNS is
proven, and to add the mDNS group address to the public-file scan's allowlist (`docs/STEP-4M.md`, "Open questions").

## Context

On the house network SSDP finds no speaker: the speakers do not answer the search at all, whatever the firewall says. The service has
worked only because `seed-ips` names the speakers, which fails the day every seeded address has moved. The speakers
do answer mDNS (DNS-SD) for `_sonos._tcp.local`, and the spike on the box got six answers from one query, all from
port 5353 and on the local link, with avahi still healthy.

## Decision

- **Search both ways at once.** `HouseholdFinder` runs an SSDP round and an mDNS round on their own virtual threads
  and joins both, never cancelling or interrupting either. Claims are kept by source; the distinct addresses are
  confirmed over TCP once, within one budget, exactly as an SSDP claim always was. An mDNS claim must also be
  confirmed as the player it names (the speaker's device description must carry that player id). The first confirmed
  claim of a household that bootstraps the topology read is, in order of preference, one at a last known or seed
  address, then an SSDP one, then an mDNS one. Confirmation bounds what a forged claim can do; it does not make the
  choice safe against an on-link impostor that answers `GetHouseholdID` and the player check correctly, which can
  still be chosen. That risk predates mDNS and is residual. Once seeds are removed, mDNS and SSDP are the only
  paths, so an impostor is the only thing between the service and a wrong topology source on that network. `household/home.discovery` gains `mdns`.
- **A hand-written parser, not a library.** A library runs its own threads and responder and keeps a cache across
  packets. The parser is strict and stricter than the RFC: header 12 to 9,000 bytes, a response with opcode and
  response code 0, at most 64 records, names with pointers only backwards, at most 16 pointers and 255 wire bytes,
  one instance per packet, the TXT records of that instance merged, no duplicate TXT keys. At most 64 entries
  in all, questions included, and a question's name is checked, never built. A truncated response is refused, not merged.
- **A channel per round,** an IPv4 channel with `SO_REUSEADDR` only (never `SO_REUSEPORT`, which on Linux needs the
  same user as avahi and would split its traffic), bound to the mDNS group on 5353 so it receives only group traffic, joined on the interface that has the
  address the link accepted for its own use (`advertise-ip` or the route to a speaker), found again each round, and
  sending from the same socket. Opening it afresh each round means a stale socket never fills with LAN traffic and an
  interrupt cannot close it for good. avahi shares the port without harm.
- **On-link by prefix, not by hop limit.** A packet from a source outside the interface's own prefix is dropped
  before it is parsed. Packets are sorted before parsing (at most 1,024 read, at most 64 parsed), so a flood of junk can end a
  round early but cannot take the claims already read; the caps stay. One claim per packet.
- **The same checks as SSDP.** The `LOCATION`, source, port, endpoint and household checks are shared
  (`LocationRules`), and a dropped packet is counted under its check's name, never logged. Nothing a packet said,
  nor its source, is ever logged or printed.
- **Configuration.** `sonos.mdns` (default true) turns it off, which is the rollback. `sonos.mdns-group` holds the
  group address (default in `application.yaml`, validated as link-local multicast when mDNS is on), so that no
  address literal sits in the Java code; the port stays a constant. `seed-ips` stays, empty.

## Options considered

- **A library (JmDNS).** Threads, a responder and a cache; refused.
- **Tune SSDP.** The replies do not arrive on this network whatever is allowed.
- **Keep seeds as the answer.** Fails when addresses move.
- **A long-lived socket.** Fills with stale traffic and cannot survive an interrupt; refused.

## Consequences

- Good: no hand-kept list of addresses; a restart finds the speakers.
- Good: the confirmation rule is unchanged, so mDNS adds no trust.
- Bad: with no seeds, a restart while multicast is broken finds nothing (accepted by the owner).
- Bad: another parser to keep strict; it is fuzzed and tested at every size and name rule.
