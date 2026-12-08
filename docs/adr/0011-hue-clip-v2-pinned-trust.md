# ADR-0011: Hue CLIP v2: pinned root, bridge-ID check, key file, no discovery

## Status

Accepted, 2026-12-05, by planning and the owner (`CLAUDE.md`, "Hue"; `docs/PLAN.md` §6.5 and §4). Revised
2026-12-06 in `docs/STEP-3.md`: only the legacy `root-bridge` CA ships (PLAN had said both roots), with an SPKI pin
as the recovery path, and the app key is read from a file rather than through Spring's `configtree`.

Notes: matches the code (`BridgeTrust`, `RootCertificate` with one bundled `root-bridge.pem`, `SpkiPin`,
`AppKeyFile`, `AppKey` with a redacted `toString`). `docs/PLAN.md` §10 step 3 still lists "both Signify roots"
among step 3's musts, which §6.5 and the code contradict.

## Context

The Hue bridge's local CLIP v2 API is HTTPS, authenticated by an application key in a header. Anyone on the LAN
who can intercept traffic and who is trusted by the client gets the key and full control of the lights. The
existing `hue-java-client` trusts every certificate. The step 1c spike found the bridge sends **only its leaf**,
issued by the legacy `CN=root-bridge` CA, with **no SAN**: its CN is the bridge ID. Newer bridges chain through an
intermediate that Signify doesn't publish and the bridge doesn't send. The bridge's address is stable on the
owner's LAN, and there is one bridge.

## Decision

- **CLIP v2 over HTTPS**, with a custom trust manager: the leaf must verify (PKIX, no revocation, time from the
  injected clock) against the **bundled legacy root only**, and its CN must equal the configured bridge ID. No
  hostname check (there is no SAN), and the JDK-wide hostname switch is never set.
- **Recovery is an SPKI pin** (`hue.tls.pin-sha256`): if set, the leaf's public-key hash must match, and nothing
  else is checked. There is **no way to turn verification off** and no CA-bundle override.
- A failure reports `tlsFailed` on `bridge/home`, logs the leaf's issuer and SPKI hash once (never the subject, which
  holds the bridge ID), and backs off. After each full read the service also checks the bridge's reported id.
- **The app key is a compose secret file** given only to hue-service and read once from `hue.app-key-file`. It is
  never a Spring property or an environment variable, and a log-capture test asserts it never appears.
- **No discovery**: the bridge IP (an IP literal) and the bridge ID come from config.
- A build test checks the bundled PEM's fingerprint, so a swapped file fails.

## Options considered

- **Pinned legacy root plus bridge-ID check, SPKI pin as fallback (chosen).** Verifies what the real bridge
  presents, binds the connection to one bridge, and gives a documented recovery without an off switch. Cost: a
  firmware move to the newer chain is an outage until the owner sets a pin.
- **Ship both Signify roots** (PLAN's first answer). The newer root alone verifies nothing real without the
  unpublished intermediate, so it adds no coverage and a false sense of it.
- **Trust on first use, or trust everything** (what `hue-java-client` does). No setup, but the key goes to whoever
  answers first or intercepts.
- **A CA-bundle override or a "verify off" switch.** Convenient in an emergency; rejected because the setting
  would be the weakest point and would outlive the emergency.
- **The key through `configtree` or an environment variable.** Standard Spring, but visible in `docker inspect`
  and `/proc/<pid>/environ`, and overridable by any property source.
- **Discovery (mDNS or the Signify discovery endpoint).** Survives an address change, but adds a network surface and
  a cloud call for one fixed bridge.

## Consequences

- Good: an attacker on the LAN cannot impersonate the bridge to collect the key.
- Good: the key's value never leaves its file.
- Bad: if the bridge's address changes (a DHCP lease without a reservation), hue-service is offline until the
  config is edited; nothing in the repo enforces a reservation.
- Bad: a second bridge needs a second instance (ADR-0001).
- Risk accepted: a firmware update that moves the bridge to the newer chain takes Hue offline until the pin is set.

## Related

- `docs/PLAN.md` §1 (TLS), §4 (the app key), §6.5, §11 Q2; `docs/STEP-3.md` ("TLS roots", 3a.1 "TLS",
  3b "Configuration and the app key"); `docs/SPIKE-1C.md` B results; `docs/SETUP.md`.
- `AGENTS.md` review focus 6, and the deliberate decisions on the legacy CA and the key file.
- ADR-0007, ADR-0014, ADR-0024.
