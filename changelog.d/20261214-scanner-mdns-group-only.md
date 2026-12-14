### Changed — the test fixture scan allows only the mDNS multicast group

The fixture scan had been widened to allow any IPv4 multicast address in test files. It now allows only `224.0.0.251`, the IANA mDNS group (RFC 6762), on top of the RFC 5737 documentation ranges and, outside fixtures, `127.0.0.1`. `SonosSettingsMdnsGroupTest` no longer holds other multicast literals, so the "multicast but not link-local" check and a custom group have no unit test until the owner decides how to express them.
