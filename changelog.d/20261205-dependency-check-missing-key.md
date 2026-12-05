### Changed — Dependency-Check skips PRs without an NVD key

The security scan now checks for the `NVD_API_KEY` secret first. Pull requests without it (not set yet, fork PRs, or Dependabot PRs lacking the Dependabot secret) skip the scan with a notice instead of failing on the NVD download. Scheduled and manual runs fail with a clear message, so the weekly run still opens an issue.
