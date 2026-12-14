### Added — Sonos speakers are found over mDNS as well as SSDP

On the house network SSDP finds no speaker, so the service ran only on `seed-ips`. It now also asks for `_sonos._tcp.local` over mDNS, in the same round as SSDP, and confirms each claimed address over TCP as before. `household/home.discovery` can now be `mdns`. A new `sonos.mdns` key (default true) turns it off, and `seed-ips` is rarely needed. The SSDP log line `SSDP claims ...` is now `Discovery claims ...`. No packet's contents, source or ids are logged. See ADR-0031 and `docs/STEP-4M.md`.

`sonos.mdns-group` (default in `application.yaml`) sets the mDNS group address; it must be a link-local IPv4 multicast literal, and is checked at startup only when `sonos.mdns` is on.
