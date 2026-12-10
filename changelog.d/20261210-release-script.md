### Added — scripts/release.sh: tag, publish, release and deploy in one command

`scripts/release.sh` runs on the owner's Mac. It brings the checkout to origin/main (switching to main and
fast-forwarding; it refuses tracked changes and unpushed commits), asks for major, minor or patch (the numbers come
from the git tags), checks the Image workflow succeeded for the commit, pushes an annotated tag, waits for the three
Publish jobs, creates the GitHub Release from the `changelog.d/` entries added since the previous tag, checks the
packages are public, then deploys over ssh (`HC_DEPLOY_HOST`, default `dockermacmini`) and reports what the host runs.
`--no-deploy` stops before the deploy; `--redeploy vX.Y.Z` runs only the deploy of an existing tag. Release notes now
come from `changelog.d/` through the GitHub Release; there is no `CHANGELOG.md`. Tested by `scripts/test/release.test.sh`.
