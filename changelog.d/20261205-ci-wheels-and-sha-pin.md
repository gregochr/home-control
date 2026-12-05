### Changed — CI pip installs use wheels only and the Dependabot action is SHA-pinned

The `diff-cover` and `yamllint` installs in CI now pass `--only-binary :all:`, and `dependabot/fetch-metadata` is
pinned to a full commit SHA (v2.5.0), fixing SonarCloud findings S8541 and S7637.
