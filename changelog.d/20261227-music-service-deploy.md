### Added — music-service is built, released and run on the box (step 12.3b.2)

`music-service` has its image and is in `compose.yaml`, `deploy.sh`, `release.sh`, the watch and the backup. It reads
the owner's list from the folder `/opt/home-control/music`, mounted read-only. **Make that folder before this release**
(`docs/SETUP.md` section 8): `release.sh` stops before replacing anything on the box without it, and `deploy.sh` before
changing anything. A missing or wrong `music.yaml`
never fails a deploy. The nightly backup takes the file when there is one. `release.sh --redeploy` of a tag from
before the service (or before admin-app) removes its container and deploys the apps the tag has. After the first
publish, make the `home-control-music-service` package public once.
