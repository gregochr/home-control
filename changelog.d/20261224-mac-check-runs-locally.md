### Docs — no more waiting for GitHub's Mac runner

`CLAUDE.md` and `docs/DEVELOPMENT.md`: when GitHub has not run the macOS check of `release.sh`, it is run on the owner's
Mac instead, or skipped when a PR changes no scripts or workflows. The check was never a required one.
