### Changed — one set of shared architecture and test rules (H6e.1, D5)

The architecture rules every module repeated now live once in `platform-core`'s test fixtures: `ServiceRules` (no
sibling services, Spring and the starter's `web` package only in `api` and `config`, the four coding rules, and
`DeviceReports`, `CommandQueues`, `StateStore` and `HouseholdLocks` kept to the packages and the one assembler that
may use them, by exact class name), `TestRules` (no `Thread.sleep` or `TimeUnit.sleep`, no `LockSupport.park*` outside
the fixtures, no `any*` matcher including `Mockito.any()`, and every form of lenient mock, as calls and as method
references) and a narrowed `ClientRules` (it also bans platform-core's `state`, `codec` and `command`). No rule got
weaker: the sibling rule now covers every other part of `org.gregochr.home`, hue's `any()` rule now catches
`Mockito.any()`, and platform-core, the starter, hue and sonos gain the lenient and parking rules. Each rule has a bite
test; the per-service publication bite tests and the deck's `DeckTestRulesTest` are folded into them. The deck gains the parking rule, `TimeUnit.sleep` and
method-reference coverage. `Stubborn` and
`Pause` replace the `LockSupport.parkNanos` calls in tests. Test code only; no behaviour or API change. ADR-0026 is
amended.
