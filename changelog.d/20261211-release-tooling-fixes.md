### Fixed — release tooling found on the first release

`scripts/release.sh --redeploy vX.Y.Z --no-deploy` is now valid: it resumes a release (Publish check, GitHub Release
if missing, packages check) and stops before the deploy. The Image workflow's attestation step is retried twice more
(30 seconds apart) after a failure, so a transient Sigstore transparency log error no longer needs a re-run of the
job. The last attempt is not allowed to fail silently: if all three fail, the job fails.
