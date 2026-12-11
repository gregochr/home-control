### Fixed — docs: SETUP corrections from the first deploy

The first deploy on the real host showed four mistakes in `docs/SETUP.md`. The firewall step allowed only SSH over
Tailscale, which would have cut off other services published there; it now allows everything on `tailscale0` and says
that Docker-published ports bypass ufw. Companion's bind address on a headless install is set in
`/etc/companion/config.yaml`, not in the web UI. `gh` must be 2.49 or newer from GitHub's apt repository (Ubuntu's 2.45
has no `gh attestation`). And the Companion section now says on/off variables are `1`/`0` and how to size the grid for
a Mini.
