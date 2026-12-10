### Added — scripts/release.sh: tag, publish, release and deploy in one command

`scripts/release.sh` runs on the owner's Mac. It brings the checkout to origin/main (switching to main and
fast-forwarding; it refuses tracked changes and unpushed commits), asks for major, minor or patch (the numbers come
from the git tags), checks the Image workflow succeeded for the commit, pushes an annotated tag, waits for the three
Publish jobs, creates the GitHub Release from the `changelog.d/` entries added since the previous tag, checks with an
anonymous GHCR query that the packages are public, then deploys over ssh (`HC_DEPLOY_HOST`, default `dockermacmini`) and
reports what the host runs. The host keeps the files it replaces as `*.previous`. `--no-deploy` stops before the deploy;
`--redeploy vX.Y.Z` finishes a half-done release from wherever it stopped. Release notes now come from `changelog.d/`
through the GitHub Release; there is no `CHANGELOG.md`. Tested by `scripts/test/release.test.sh` (also run under
macOS's bash 3.2 in CI).

The host-side step takes `deploy.sh`'s own deploy lock before it replaces any file and holds it across the deploy
(`deploy.sh` verifies an inherited lock through `HC_DEPLOY_LOCK_FD=9`, and still takes its own when run directly), and
every preparation step is checked on its own so a failed `mv`, `cp` or `chmod` stops before `deploy.sh` runs.
