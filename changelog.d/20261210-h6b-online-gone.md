### Changed — `online` and `gone` are reserved members of `reported` (H6b, D1 and D2)

Every resource's `online` now means "commands to its own device can work", and each service folds its own vetoes into
it. A Sonos room whose speaker refuses the API now reports `online: false` (it reported true before; `apiDisabled`
stays as a diagnostic). The Sonos household's `online` is true while any player is usable (online and not refusing),
which differs from the deck's old rule that any refusing player meant `sonos_online` 0: with one of five speakers
refusing, the household stays online while four rooms work.

On Hue, `bridge/home` is now offline until a catalogue exists, and `tlsFailed` or `keyRejected` take `bridge/home`
and every room and zone offline, with commands getting 503 at enqueue from the same flags. A refused key clears on
the next successful call (up to one probe period).

`GoneState` and the `ReportsOnline` interface moved to `platform-core`, `ReportedOnlineAvailability` is the Sonos
check, and `PlayerStatus.usable()` is the one Sonos rule. The schema, PLAN section 3.4 and ADR-0004 (amended)
document both members and the `<statusKind>/home` rule (`home` is not a reserved key). The deck reads only `online`
and `gone`: its Sonos `apiDisabled` special case is gone, and a household that omits `online` now reads UNKNOWN
instead of false.
