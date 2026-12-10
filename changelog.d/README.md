# changelog.d — one changelog entry per change

Create `changelog.d/YYYYMMDD-<slug>.md`. The first non-blank line is a `### Category — title` heading
(usually `Added`, `Fixed`, `Changed`, `Docs` or `Removed`; `CI`, `Ops`, `Tests` and others are also used), followed by
a short paragraph. One entry per file; never edit another change's entry. Entries are collected into the GitHub
Release notes by `scripts/release.sh`: the entries added since the previous release tag, grouped by category. The
usual five come first and any other category gets its own heading; a heading with no ` — ` is grouped under "Other".
There is no `CHANGELOG.md`. Never edit or delete an entry afterwards.
