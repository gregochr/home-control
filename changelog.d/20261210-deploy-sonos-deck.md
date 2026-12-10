### Ops — sonos-service and deck-adapter deploy like hue-service

- The **Image** workflow publishes and attests all three services, and `compose.yaml` runs them (no secret for the new two; `deck-adapter` has no `depends_on`).
- `scripts/deploy.sh` deploys all three by default, validates `HC_MODULES` up front, brings up only the named modules (so a first deploy can be staged), and accepts a `sha-<7 hex>` tag as well as `vX.Y.Z` (the attestation check is unchanged). A rollback now removes the modules that are new in the release and restores and waits for only the ones the previous release had.
- A new `scripts/test/compose.test.sh` checks every service's hardening, healthcheck, image fallback and secrets; `deploy.test.sh` covers the new cases.
- `config.example.yaml`: the `deck` section now uses the real property names (it stopped `deck-adapter` at start-up before), and the addresses are RFC 5737 examples. A test binds the example through the real `deck` validation.
- Docs: `docs/SETUP.md` covers ufw for Sonos, the `deck` section, pinning from both catalogues, the Companion variables and the staged first deploy; the new `docs/FIRST-DEPLOY.md` is the Friday runbook.
