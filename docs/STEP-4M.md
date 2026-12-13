# Step 4m: finding Sonos speakers over mDNS

Plan v2, 2026-12-13. The owner asked for it after v0.2.1 showed that SSDP finds no speaker on the house network. v1
was reviewed through a security lens and a correctness lens; every must-fix and should-fix is folded in below and
listed in the review log at the end. Three questions for the owner are at the end.

## Why

PLAN 5.2 finds speakers by SSDP, with `seed-ips` as a fallback. On the house network SSDP finds none:

- **What v0.2.1 logged:** every round reads 9 replies and drops all 9 with `LOCATION_PATH` (#113).
- **Who sends those replies:** probes from the box and from the owner's Mac show they all come from the Hue
  bridge, which answers every M-SEARCH, whatever its `ST`, with its own `/description.xml` on port 80. Dropping them
  is correct.
- **What the speakers do:** none answers a `ZonePlayer:1` or `ssdp:all` search, and none sent a NOTIFY in a 90 s
  listen. Either multicast to port 1900 doesn't reach them or the firmware has stopped using SSDP; this plan
  doesn't depend on which.

The service works today only because `seed-ips` names the speakers. That fails once every seeded address has moved,
and a new install needs the owner to look the addresses up.

The speakers do advertise over mDNS (DNS-SD, RFC 6762/6763), which is how the Sonos app finds them. A probe from the
box on 2026-12-13 printed every check as true or false only, never a value:

- **The query:** one QM query for the PTR `_sonos._tcp.local`, from a socket bound to `0.0.0.0:5353` with
  `SO_REUSEADDR` and `SO_REUSEPORT`, beside the host's avahi-daemon, joined to the mDNS group (RFC 6762's IPv4 group address). (This was Python as the
  owner's user; the Java socket as uid 10001 is checked before the build, see Delivery.)
- **The answers:** one multicast response from each of the 7 players, the Sub and the surrounds included, 700–730
  bytes each, with PTR in the answer section and TXT, SRV, A, AAAA and NSEC in the additional section. Everything
  needed arrives in one packet.
- **TXT `location`:** always `http://<ipv4>:1400/xml/device_description.xml`, exactly the SSDP form. Its host
  equals the response's source address, and so does the A record.
- **TXT `hhid`:** matches the existing household pattern. **TXT `uuid`:** a `RINCON_…` id, equal to the id that
  starts the instance name (`RINCON_…@<room name>`).
- **From an ephemeral port** the query got nothing back: a query from a port other than 5353 is a legacy unicast
  query (RFC 6762 §6.7), answered by unicast, and the host firewall drops that. Inbound multicast on 5353 already
  reaches the box, because Ubuntu's stock ufw `before.rules` accept mDNS to the group on 5353.

So mDNS gives the same three facts SSDP gives (player id, household, address), in a form the existing checks
already accept.

## What changes

### 1. One search round, `MdnsSearch`

In `sonos-service`'s `upnp.link` package, shaped like `SsdpSearch`:

- **Sends:** the fixed query 3 times, 1 s apart (a responder doesn't repeat a record within 1 s, RFC 6762 §6), and
  collects responses until 3.5 s after the first send, the same window as SSDP. The two windows overlap (section 5),
  so start-up takes no longer.
- **Time:** read from the monotonic ticker, and waiting goes through an `MdnsChannel` seam, so a test drives both.
- **Bounds:** the socket hears every mDNS packet on the LAN, so packets are sorted cheaply before anything is parsed,
  and counted in separate buckets:
  - **Ignored:** not from source port 5353, not a response (QR 0), or with no `_sonos` label. The label test looks
    for the label in wire form, its length byte then its bytes (`06 5F 73 6F 6E 6F 73`, `_sonos`), with ASCII case
    folding, anywhere after the 12-byte header; never for the dotted text `_sonos._tcp`, which a valid packet doesn't
    contain. Compression can only point backwards, so a packet that names the service at all holds that label
    uncompressed at its first mention. A false match only costs a parse. Counted as ignored, not dropped, and never
    parsed. A round stops reading after **1,024** packets in all.
  - **Parsed:** at most **64** candidate packets per round are parsed. Each ends in one claim or one rejection.
  - **Claims:** at most **64** distinct claims kept, as SSDP. A packet yields **at most one** claim: a response with
    more than one `_sonos._tcp` instance is rejected (`MULTIPLE`). The probe shows a speaker sends one.
- **Return:** the distinct claims in arrival order, the read, ignored and parsed counts, and the rejection counts.

### 2. The channel, `MulticastMdnsChannel`, opened per round

A long-lived socket on 5353 would queue the whole LAN's mDNS between rounds (about 90 packets in the kernel buffer),
so the next round would read stale traffic first; and interrupting a thread blocked in `receive` closes the socket
for good. So the channel is **opened, joined and closed inside each round**, never held as a bean:

- **Socket:** IPv4 only (a `DatagramChannel` opened with `StandardProtocolFamily.INET`), `SO_REUSEADDR` set before
  the bind, **never `SO_REUSEPORT`** (on Linux it needs the same uid as avahi, and it would split avahi's traffic).
- **Bind:** to the mDNS group address and port 5353, not the wildcard. On Linux that receives only datagrams sent to
  the group, so the socket never takes unicast meant for avahi or another service. If the spike (Delivery) shows the
  query can't be sent from a socket bound to the group address, the plan falls back to a second, send-only socket
  bound to the interface address and port 5353, opened only to send and closed at once, never read, and the PR says
  so.
- **Group and interface:** `join(group, networkInterface)` on the interface of the accepted `LocalAddress` choice
  (PLAN 5.2). When that choice fell back to the wildcard address, there is no interface to join on, and mDNS is
  unavailable for that round (section 6).
- **Where traffic comes from:** on Linux, group traffic arrives from every interface any socket on the host joined
  (avahi joins docker0 and veth interfaces too), so the join alone does not limit it. Every packet's source must be
  inside the interface's IPv4 prefix (`InterfaceSubnet` already computes it); anything else is rejected
  (`OFF_LINK`). Java can't read a received TTL, so this subnet check stands in for RFC 6762 §11's hop-limit check.
- **Sending:** the channel has one send method, `sendQuery()`, which sends a fixed byte array built once: ID 0, one
  question (PTR `_sonos._tcp.local`, class IN, QU bit clear), no answers. It takes no payload, so the service can
  never send a response. TTL 255 (RFC 6762 §11).
- **Receive buffer:** 9,216 bytes, so a datagram over 9,000 is seen (Java truncates silently). The channel hands
  bytes to the parser, never a `String`.
- **Interrupts:** the round's thread is never interrupted (section 5), and since the socket lives for one round, a
  socket closed by an interrupt costs only that round.

### 3. The parser, `MdnsMessages`

Hand-written, Spring-free, for exactly what's needed; it never builds or sends a response. Checkstyle's size limits
will split it into a few classes (header, names, records, TXT).

- **Packet:** 12 to 9,000 bytes. QR must be 1, the opcode 0, the RCODE 0; TC set is rejected, not reassembled.
  Dropping on TC and on duplicate TXT keys is stricter than the RFC, and the ADR says so.
- **Counts:** read as unsigned 16-bit; at most 64 records across all sections; no count drives an allocation. The
  question section is skipped name by name.
- **Names:**
  - label length bytes with the top bits `01` or `10` are rejected; `11` is a pointer;
  - labels at most 63 bytes, and a name at most 255 bytes counted on its decompressed wire form;
  - a pointer must point strictly before the offset of the pointer itself and at or after offset 12 (never into the
    header), and a name may follow at most 16 pointers;
  - every read is bounds-checked; a name inside RDATA must end inside that RDATA;
  - names are compared label by label as raw bytes, ASCII case-folded only, never as dotted strings: an instance
    label can contain dots;
  - any bad name rejects the whole packet (`MALFORMED`).
- **Records read:** PTR (12), TXT (16), SRV (33, RDLENGTH at least 7) and A (1, RDLENGTH exactly 4). Every other type
  is skipped by its RDLENGTH. The cache-flush bit is masked off the class; the class must be IN. A record with TTL 0
  (a goodbye) is ignored.
- **TXT:** each string is length-prefixed and must end inside the RDATA. A key is the bytes before the first `=`,
  compared as ASCII with ASCII case folding (never `equalsIgnoreCase`, which folds `ı` to `i` and the Kelvin sign to
  `k`). Only `location`, `hhid` and `uuid` are read; a duplicate of one of them rejects the packet (`MALFORMED`).
- **One packet at a time:** a claim is built only from records in the same packet: the PTR whose target is
  `<instance>._sonos._tcp.local`, plus that instance's TXT. A PTR with no matching TXT is `INCOMPLETE`. There is no
  cache across packets.
- **Errors:** no rejection's `toString` and no exception message holds any part of the packet. The TXT host is
  checked by the shared pattern, never parsed with `InetAddress.ofLiteral` (whose message contains the literal).

### 4. The checks are the SSDP checks

The LOCATION, source, port and endpoint checks move out of `SsdpReplies` into a package-private `LocationRules`,
which returns a neutral result that each search maps to its own rejection names. `SsdpReplies` keeps its behaviour
and its rejection names, and `SsdpRepliesTest` passes unchanged.

An mDNS claim is accepted only if:

- the source port is 5353 and the source is on-link (`OFF_LINK`, section 2);
- the TXT `location` passes the `LOCATION_*` checks, its host equals the source address (`SOURCE`), and the port and
  `SpeakerEndpointPolicy` pass (`PORT`, `ENDPOINT`);
- `hhid` matches the household pattern (`HOUSEHOLD`);
- `uuid` is a `RINCON_` id equal to the id that starts the instance label (`ID`; a consistency check, not a security
  one).

The rejections are an `MdnsRejection` enum: `MALFORMED`, `TRUNCATED`, `MULTIPLE`, `INCOMPLETE`, `OFF_LINK`, the five
`LOCATION_*`, `SOURCE`, `PORT`, `ENDPOINT`, `HOUSEHOLD`, `ID` and `UNREADABLE` (an unexpected exception, logged by
class only).

**The trust model is the same as SSDP's.** A claim is only a claim: `HouseholdFinder` confirms each one with a TCP
`GetHouseholdID` before it counts. A forged mDNS claim can do nothing a forged SSDP claim can't: at worst it makes
the service send a `GetHouseholdID` to port 1400 on an on-link IPv4 address. The risk that predates this plan stays
as STEP-4 recorded it: a LAN impostor that answers `GetHouseholdID` with the right household can be chosen as the
topology source. mDNS claims are also checked against the player id the speaker reports, and a claim at a last
known or seed address is preferred, but an impostor that answers both questions correctly can still be chosen. This is
a residual risk; with seeds removed, mDNS and SSDP are the only paths.

### 5. `HouseholdFinder` runs both searches at once

- **Threads:** the SSDP round and the mDNS round each run on their own virtual thread, started together and
  joined; neither is ever cancelled or interrupted. Each ends at its own window, so the join takes at most about
  3.5 s plus a read timeout.
- **Confirming:** the claims of both are confirmed within the one existing confirm budget, all at once, with
  results kept **by source**. Claims naming the same address are confirmed once. SSDP claims are ordered before mDNS
  claims, so the first confirmed claim per household, which bootstraps the topology read, is an SSDP one whenever
  SSDP confirmed one. At most 128 confirm calls run at once (64 claims from each); the budget bounds their time.
- **What is reported:** `Discovery` gains `MDNS`. If any SSDP claim confirmed a wanted household, `SSDP`; else if
  any mDNS claim did, `MDNS`; then `SEED` and `NONE` as now. `onePerSpeaker`, `seedsToo` and the "SSDP claims were
  not confirmed" log line handle both sources.
- **Then** the seeds and the last known addresses, exactly as now.
- **Satellites:** the Sub and surrounds answer too and are real players, so "any one reachable speaker is enough"
  still holds, but a satellite may now bootstrap the topology read. A test pins that `GetZoneGroupState` from a
  satellite resolves every room, and the hardware check confirms it.
- **Shutdown:** `Bootstrap.stop()` doesn't interrupt, so a running round finishes its window inside the 20 s grace
  period and closes its own socket. There is no long-lived channel to close mid-round.

### 6. Config, wiring and failure

- **Config:** `sonos.mdns: true`, on by default, so it can be switched off. `SonosProperties` binds it with
  `@DefaultValue("true")`, so a missing key means on. There is no port setting: mDNS is always 5353. `ssdp-port` is
  unchanged. `seed-ips` stays as a fallback; `config.example.yaml` says it is rarely needed now.
- **Timings:** `LinkTimings` gains the mDNS sends (3), interval (1 s) and window (3.5 s).
- **Wiring:** `NetworkBeans` builds an `MdnsChannel` factory (not a channel) from the accepted local address;
  `LinkBeans` and `SonosLink.create` pass it to `HouseholdFinder`. The test configurations (`TestNetwork`,
  `StartupTest`, `WholeApplicationTest`) get a fake factory.
- **When mDNS can't open:** if the bind or join fails, or there is no interface (section 2), the round is empty and
  logs one WARN, `mDNS search unavailable: <exception class>`. It is logged when the state changes, not every round,
  with INFO `mDNS search available again` when a later round opens. Because the socket is opened per round, a boot
  before the network is up recovers on its own.

### 7. Logging

In the same form as SSDP: one INFO line only when a round found no speaker, `mDNS round found no speaker read=<n>
ignored=<n> parsed=<n> dropped=<n> reasons={...}`, and a DEBUG line with the counts otherwise. Never logged, at any
level, in a message, an exception or a `toString`:

- anything from a packet that isn't a Sonos answer: the socket hears every device name in the house;
- instance names (room name and player id), `uuid` and RINCON ids (both derived from the MAC);
- SRV target host names (which hold the MAC), AAAA, NSEC and other services' names;
- TXT values, household ids, and any address, the source included.

Every new record overrides `toString` to print no contents. A per-packet exception is caught and logged by class
only, as SSDP does.

### 8. API and clients

The `discovery` field of `household/home` gains the value `mdns`. It is a free-form part of `reported`, absent from
`openapi.json`, and no pact pins it, so no contract file changes; `docs/API.md` lists the new value. deck-adapter
doesn't read the field. The admin app shows it on the health cards (`HealthCards`, step 8c) as given, after
`Fields.text`; a test pins that `mdns` shows.

### 9. ADR-0031

"Find Sonos speakers over mDNS as well as SSDP" records: the evidence; the hand-written parser rather than a library;
the per-round socket bound to the group address beside avahi; the stricter-than-RFC drops; the on-link check in
place of the hop limit; and the unchanged confirmation rule.

## Why not the alternatives

- **JmDNS or another library:** it runs its own threads and responder and keeps a cache across packets, it would
  answer queries on the LAN unless configured off, and it brings in a dependency to parse untrusted packets that a
  few small classes handle. The project already writes its own Sonos client (PLAN 2).
- **Asking avahi over D-Bus:** the container would need the host's D-Bus socket and would depend on a host daemon.
- **Unicast replies (the QU bit, or a fixed source port like `ssdp-port`):** the owner would have to open a port in
  the firewall. Multicast on 5353 already arrives.
- **Dropping SSDP:** it costs nothing and may work on another network. Both stay.

## Tests

None touches the real network or binds port 5353. Packets are built in test code by an `MdnsPacketBuilder` with
the fake ids `PublicFilesScanner` already allows (`RINCON_00000000000101400`, `Sonos_FAKEHOUSEHOLD1`), RFC 5737
addresses, and the mDNS group address (question 3). No captured
packet is committed; `SonosFixtureScanTest` and `PublicFilesScanTest` pass with no change.

- **`MdnsMessagesTest`:**
  - **Accepted:** a valid response, with TXT before or after SRV and A, with and without compression; the at-limit
    cases that must still pass (a 63-byte label, a 255-byte name, 16 pointers, 64 records, 12 and 9,000 bytes).
  - **Header:** QR 0, a nonzero opcode, a nonzero RCODE, TC; under 12 bytes; over 9,000.
  - **Names:** a 64-byte label; a 256-byte name; label type bits `01` and `10`; a forward pointer, a self pointer, a
    pointer into the header, a loop, 17 pointers; a name past the end of the packet; a name in RDATA running past its
    RDATA; an instance label containing a dot.
  - **Records:** RDLENGTH past the end; SRV under 7 bytes; A not 4 bytes; a non-IN class; a TTL-0 record ignored; a
    TXT string past its RDATA; a duplicate key; keys matched by ASCII case, and `ı`/Kelvin-sign keys not matched;
    an unknown type skipped; a PTR with no TXT (`INCOMPLETE`); two instances in one packet (`MULTIPLE`).
  - **What stays out:** no rejection, exception message or `toString` holds any byte of the packet.
- **A seeded fuzz test, against the parser directly** (not through the search's catch-all): 10,000 packets from a
  fixed seed plus mutations of a valid packet; each ends in a claim or a rejection, never another exception.
- **`MdnsSearchTest`** (fake channel, manual ticker): the 3 sends 1 s apart and the 3.5 s window; ignored traffic
  (wrong port, queries, other services) counted but not parsed; a valid Sonos response passes the label test with
  its service name uncompressed, compressed after its first mention, and in mixed case, and the dotted text alone
  does not; the 1,024, 64 and 64 caps with the at-limit cases;
  one claim per packet; two forged packets unable to fill the claim cap; `OFF_LINK`; one test per rejection name;
  INFO only when nothing was found, captured with `LogCapture` and checked for leaks with `LogLeaks`.
- **`LocationRulesTest`** for the shared checks; `SsdpRepliesTest` unchanged.
- **`HouseholdFinderTest`, `HouseholdFinderClaimsTest`, `HouseholdFinderDedupTest`, `BootstrapTest`:** SSDP only,
  mDNS only, both, neither (seeds used); the shared confirm budget; SSDP and mDNS naming the same address confirmed
  once; SSDP preferred as the bootstrap source and as the method reported; a satellite as the only claim; mDNS off;
  an mDNS channel that failed to open, the WARN once, and the INFO when it recovers.
- **An interrupted round:** a round whose thread is interrupted ends empty, and the next round opens and works.
- **`MulticastMdnsChannelTest`:** port, group and interface are parameters. It uses unicast on loopback on port 0
  (as `MulticastSsdpChannelTest` does), checks the bytes sent are exactly the fixed query, checks the join through
  the returned `MembershipKey` or a seam, checks the buffer sees a 9,001-byte datagram, and checks close. Real
  multicast is left to the hardware check, so there is no skip and the class keeps its JaCoCo coverage.
- **Config:** `SonosProperties` binding with the key absent (true), `true` and `false`.
- **Admin app:** the health card shows `mdns`.
- **Gates,** in order: the full root `./mvnw clean verify`; the stability loops (4 × 5) on the channel, search and
  finder tests; PIT last on `sonos-service`, killing every survivor that points at untested behaviour.

## Docs the build PR updates

`CLAUDE.md` (the "discover by SSDP" line), `docs/PLAN.md` §3.5, §4, §5.2 and §10, `docs/API.md` (`mdns`),
`docs/SETUP.md` §5 (inbound mDNS relies on ufw's stock `before.rules`; if ufw is ever made stricter, allow
`5353/udp` from the LAN only) and its troubleshooting section, `docs/FIRST-DEPLOY.md`'s firewall row, the
`compose.yaml` port comment, the `SonosStatus` Javadoc, `config.example.yaml`, ADR-0031 with its index entry, and
`AGENTS.md`'s deliberate decisions.

## Delivery

1. **Spike on the box, before the build** (done by the planning session; nothing committed, nothing private kept):
   a throwaway single-file Java program in the `eclipse-temurin:25` image with host networking, as uid 10001, opens
   the channel exactly as section 2 says (IPv4 `DatagramChannel`, `SO_REUSEADDR` only, bound to the mDNS group on 5353,
   joined on the LAN interface), sends the fixed query and prints only counts. It settles whether the query can be
   sent from the group-bound socket, and that avahi still works (`avahi-browse` before and after). The answers go
   into the build brief.
2. **One PR, `feat/mdns-discovery`,** built by a Sonnet builder from this plan, with a security lens and a
   correctness lens on the diff before it opens. Codex, CI and Sonar as usual.
3. **With the owner, after the release:**
   1. Pin `sonos.household` in the box's `config.yaml` (its hashed id from `GET /v1/catalogue`). mDNS hears any other
      household on the LAN, and with two and no pin every room is unresolved.
   2. Release with `seed-ips` still set. Check the log has no `mDNS round found no speaker` line and that the DEBUG
      counts show 7 claims. The health card shows `ssdp` only if SSDP confirmed a speaker too; expect `mdns`.
   3. Remove `seed-ips` (empty list) (question 2), restart sonos-service, and check every room resolves with
      `discovery: mdns`.
4. **Rollback** is a config edit and a restart, with no image rollback: `sonos.mdns: false` and `seed-ips` restored.

## Open questions for the owner

All three are answered (owner, 2026-12-13).

1. **Build order:** build this now, before Monday's step 9 work, or after v1? **Answered: build now.**
2. **Remove `seed-ips` from the box once mDNS is proven?** **Answered: yes, remove every seed.** The `seed-ips` key
   stays in the config format, with an empty list. A restart while mDNS is broken then leaves the service with
   nothing to find speakers by, which the owner accepts; the rollback below restores the seeds.
3. **May `PublicFilesScanner.ALLOWED_ADDRESSES` gain the mDNS group address?** **Answered: yes.** It is RFC 6762's
   fixed IPv4 group, and it is the only allowlist change. (This plan names it in words for that reason.)

## Spike result (Delivery step 1, done 2026-12-13)

A single group-bound IPv4 `DatagramChannel` with `SO_REUSEADDR` only, `IP_MULTICAST_IF`, a hop limit of 255 and a
join on the LAN interface can send the query from the same socket, so the send-only fallback socket the plan allowed
for is **not needed**. A round got 6 Sonos responses, all from port 5353 and on-link, and avahi stayed healthy.
Receiving with a non-blocking channel and a selector worked; a blocking receive with a timeout through the channel
seam is also fine, and is what the build uses.

## Review log

v1 → v2, from a security lens and a correctness lens (2026-12-13):

- **Must-fix, both lenses:** a long-lived socket fills with stale LAN traffic and hits the read cap first → opened
  per round (2). The read cap was miscounted as SSDP's ("64"; it is 256) and is too small for a socket that hears
  the whole LAN → sorted before parsing, with 1,024 / 64 / 64 caps (1).
- **Must-fix, security:** no on-link check, and a wildcard bind receives unicast and every interface's group
  traffic → bound to the group address, sources outside the interface prefix rejected (2).
- **Must-fix, correctness:** an interrupt closes a socket for good → per-round sockets, threads never interrupted,
  a test (2, 5). The channel test relied on multicast on loopback and a skip that doesn't exist → unicast on
  loopback with parameters, real multicast in the hardware check (Tests).
- **Should-fix, folded in:** one claim per packet (1); `SO_REUSEPORT` forbidden and avahi's unicast untouched (2); a
  send method that can only send the fixed query (2); the parser bounds in 3; source port 5353 (4); the never-log
  list and `toString` overrides (7); the interface taken from the accepted local address (2, 6); merge order and
  results kept by source, and the predating impostor risk named (4, 5); the firewall rule written down and the seed
  trade-off put to the owner (Docs, question 2); the method reported made computable (5); pinning the household
  before removing seeds (Delivery); corrected claims about `openapi.json`, pacts, deck-adapter and the admin page
  (8); the wiring and `@DefaultValue` (6); 3 sends 1 s apart and the window stated (1); IPv4-only, and the hop-limit
  claim dropped (2); the WARN's frequency and recovery (6); ignored versus dropped (1, 7); `INCOMPLETE` (3); a
  9,216-byte buffer and bytes, not strings (2); the at-limit and missing tests (Tests); the docs to update (Docs); a
  satellite as the bootstrap source (5); shutdown (5).
- **Nits, folded in rather than ledgered:** INFO only when nothing found; `ID` named a consistency check; the
  ADR-0028 remark replaced by "no contract file changes"; label comparison stated; the parser split across classes.
