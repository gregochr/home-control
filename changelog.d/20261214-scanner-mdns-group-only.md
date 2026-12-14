### Changed — the test fixture scan allows only the mDNS and SSDP multicast groups

The fixture scan had been widened to allow any IPv4 multicast address in test files. It now allows only `224.0.0.251` (the IANA mDNS group, RFC 6762) and `239.255.255.250` (the IANA SSDP group, UPnP), on top of the RFC 5737 documentation ranges and, outside fixtures, `127.0.0.1`. `SonosSettingsMdnsGroupTest` holds no other multicast literals, so accepting a custom link-local group other than the mDNS one has no unit test.
