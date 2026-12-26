### Added — a nightly backup, checked, kept on the box and copied off it

`scripts/backup.sh` saves Companion's full export, `config.yaml` and the release files (never `secrets/`) every night, checks the export before counting it, keeps 14 nights and 8 Sundays, and with `--copy` sends them to another machine over SSH. The watch pings a second healthchecks.io check only while the last backup is under 36 hours old and the last off-box copy under 8 days 12 hours. `release.sh` copies the script and its units when the tag has them. Setting it up, and restoring, is in `docs/SETUP.md` section 13.
