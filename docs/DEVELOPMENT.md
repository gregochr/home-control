# Development

## Build ladder

| Command | What it runs | Time |
|---|---|---|
| `./mvnw -q compile` | Compile only | seconds |
| `./mvnw validate` | Checkstyle (style and size/complexity) | seconds |
| `./mvnw test` | Unit and ArchUnit tests | fast |
| `./mvnw clean verify` | Everything CI's Maven step runs: Checkstyle, tests, ArchUnit, JaCoCo per class, SpotBugs + FindSecBugs. It does not run PIT | about a minute today |
| `./mvnw -Ppit test-compile pitest:mutationCoverage` | PIT mutation testing, the whole reactor in one run; CI runs it as parallel shards (below), and `-Ppit verify` runs it after every other gate too | slower; grows with the code |
| `./mvnw -pl <module> -am verify` | The same for one module and what it depends on | |
| `./mvnw org.owasp:dependency-check-maven:aggregate` | OWASP Dependency-Check (set `NVD_API_KEY` first) | slow the first time |
| `bash scripts/test/run-all.sh` | Shell script tests | seconds |

Gate on Maven's exit code, never on grepping its output. Reports land in each module's `target/`:
`site/jacoco/index.html`, `pit-reports/index.html` (after a PIT run), `spotbugsXml.xml`, `checkstyle-result.xml`.

## Quality gates

| Gate | Threshold | Where it is set |
|---|---|---|
| Checkstyle style | CineFilm's rules (Javadoc on public API, 120 columns, naming, braces), tests included | `build-config/checkstyle.xml` |
| Checkstyle size and complexity | file 500 lines, method 60, cyclomatic 12, NPath 200, fan-out 25, 7 parameters | `build-config/checkstyle.xml` |
| ArchUnit | per module: an explicit layered architecture, every class in a listed package, no package cycles, no service-to-service dependency, the client rule in deck-adapter, no standard streams, no field injection | each module's `*ArchitectureTest` and `*LayersArchitectureTest` |
| Dependency analysis | `maven-dependency-plugin:analyze-only`, `failOnWarning`: no used-but-undeclared, declared-but-unused or non-test-scoped test-only dependency; ignore entries are exact artifacts with a reason | root `pom.xml`, with module additions in the poms (ADR-0026); it also runs in each PIT shard, whose `install -DskipTests` reaches `verify` |
| JaCoCo | every class 95% lines, 90% branches | root `pom.xml` properties |
| Changed-lines coverage | 90% of changed `src/main` lines (PRs only) | `.github/workflows/ci.yml` |
| PIT (`-Ppit`) | `STRONGER` mutators, 85% mutation score, 4 threads, no separate coverage threshold (JaCoCo owns that); excludes `*Application`, `config`, `api` and `org.gregochr.home.platform.web` classes, tests tagged `spring`, `pact` and `real-device`, and ArchUnit tests | `pit` profile in the root `pom.xml`; parallel CI shards, gathered by the required `Mutation testing (PIT)` job |
| SpotBugs | effort Max, threshold High, FindSecBugs; every exclusion needs a written reason | `build-config/spotbugs-exclude.xml` |
| SonarCloud | "Sonar way" quality gate on new code; the job waits for the result. A PR also merges only with **zero open Sonar issues**, code smells included, even when the gate passes | `.github/workflows/ci.yml` |
| Dependency-Check | fails at CVSS 7 | root `pom.xml`, `security-scan.yml` |
| CodeQL | Java and Actions, default queries | `codeql.yml` |
| Lint | actionlint, hadolint, yamllint (strict), ShellCheck | `ci.yml` "Lint" job |
| Every image starts | each built image becomes healthy under the limits `compose.yaml` sets, with a config made from `config.example.yaml` and no device; on a PR, and again before a publish pushes it. Locally: `docker build --build-arg MODULE=<m> --build-arg PORT=<p> -t <tag> .`, then `bash scripts/image-healthy.sh <tag> <m>` | `image.yml`, `scripts/image-healthy.sh` |
| OpenAPI contract | `openapi-diff` of each `*/openapi.json` against the newest release: from `v1.0.0` a breaking change or a deleted spec fails. While no `v1.0.0` or later release exists it is advisory (the change log is printed), but a deleted spec still fails; it enforces from `v1.0.0` | `scripts/ci-openapi-diff.sh`, run by the `ci.yml` "Lint" job |

**Pacts.** `pacts/*.json` is written by two consumers' tests and committed: deck-adapter's, and admin-app's
(`admin-app-sonos-service.json` and `admin-app-hue-service.json`, step 8a); hue-service and sonos-service verify both.
To regenerate after a change run `./mvnw -pl deck-adapter,admin-app -am test -Dgroups=pact` and commit the files. A
Pact version bump changes the files' metadata, so it needs a regenerate and a commit. CI's build job deletes
`pacts/*.json` before `verify` and fails the "Pacts are current" step if `git status` then shows a change under
`pacts/`; that check runs only in the build job. It relies on deck-adapter and admin-app being built before hue-service and
sonos-service in the declared `<modules>` order, so that one build writes the pacts and then verifies them; keep that
order. Maven sets `pact.rootDir` for the tests, so an IDE run of a Pact test needs `-Dpact.rootDir=<repo>/pacts`.

External clients' pacts (CineLight and liminal) live in `pacts/external/`, are written by those repositories and
copied here by hand, and are verified by `HueExternalPactTest` and `SonosExternalPactTest`. The "delete
`pacts/*.json`" step and the "Pacts are current" check look only at the top level of `pacts/`, so they never touch the
folder (docs/API.md, "External consumers' pacts").

**Never lower a threshold, or add an exclusion or suppression, to make a build pass without the owner's say-so.**

### PIT shards

One job cannot hold the whole PIT run, so CI runs it as parallel shards (`PIT — <shard>`), each with the same
`pit` profile (mutators, 85% threshold, exclusions, threads) and its own threshold check. A final job named exactly
`Mutation testing (PIT)` (the required check) fails unless every shard succeeded, or the change was docs-only.
Today there is one shard per module, except `hue-service` and `sonos-service`, which are split (hue in two, sonos in six):
`platform-core`, `platform-spring-boot-starter`, `platform-client` (since STEP-13 13a.2), `deck-adapter` (one shard, since step 5a), `admin-app` (one shard, since 8a),
`music-service` (one shard, since 12.3b.1), `history` (one shard, since 13b.1a), `hue-service-bridge`, `hue-service-rest`, `sonos-service-upnp`,
`sonos-service-link`, `sonos-service-link-s`, `sonos-service-rest`, `sonos-service-relay` and `sonos-service-command`. Each runs
`./mvnw -B -ntp install -DskipTests -pl <module> -am` (upstream modules built, no PIT), then
`./mvnw -B -ntp -Ppit test-compile pitest:mutationCoverage -pl <module>`.

PIT's `timeoutConstant` is 12000 ms (the default is 4000), set once in the parent POM (owner, 2026-12-15): a loaded
machine made many mutants "die" only by timing out, and the longer constant leaves those to the tests to kill honestly.

### Maven downloads in CI

Maven Central rate-limits bursts (HTTP 429), so no job downloads on its own. The `deps` job (`Maven dependencies (warm
cache)`, in `ci.yml` and in `image.yml`; `.github/actions/maven-deps`) is the only job that saves the Maven cache
(`~/.m2/repository` without the reactor's own `org/gregochr` artifacts, and the wrapper distribution), keyed on every
pom plus `.mvn/wrapper/maven-wrapper.properties`; a cache hit makes it a no-op. The build, the PIT shards and the image
builds `needs:` it and only restore (`actions/cache/restore`), so they never race to save. The image builds receive it as
`--build-context m2=<dir>` (`.github/actions/maven-m2-context`; the Dockerfile's `m2` stage is empty without the flag, so
a plain local `docker build` still works). `.mvn/maven.config` adds Maven's own HTTP retry settings (`aether.transport.http.retryHandler.*`, which also retry a
429). The cache key (`.github/actions/maven-cache-key`) hashes the poms, `.mvn/` and the warm-up recipe, so changing
any of them refreshes it on its first run. `deps` fails open: if it fails, the jobs that need it still run and just
download. If a job still downloads something the deps job did not resolve, extend the warm-up commands in
`.github/actions/maven-deps/action.yml`. One image build (`deck-adapter`) deliberately gets no `m2` context, so every
PR proves that a plain `docker build` works.

`pit.targetClasses` (comma-separated globs), `pit.excludedClasses.extra` and `pit.excludedClasses.extra2` (one glob
each: a list item is not split at commas) are root-pom properties; their defaults mutate everything and exclude nothing
extra, so a plain `./mvnw -Ppit ...` is unchanged. A new module needs a new
matrix entry in `ci.yml`.

**The hue-service split is live** (since step 3b, when packages other than `bridge` appeared; `bridge` alone is about
21 minutes, the rest about 34). The two matrix entries share `module: hue-service`:

| Shard | `extra` (appended to the PIT command above) |
|---|---|
| hue-service-bridge | `-Dpit.targetClasses=org.gregochr.home.hue.bridge.*` |
| hue-service-rest | `-Dpit.excludedClasses.extra=org.gregochr.home.hue.bridge.*` |
| sonos-service-upnp | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.* -Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.link.*` |
| sonos-service-link | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.link.* -Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.link.S* -Dpit.excludedClasses.extra2=org.gregochr.home.sonos.upnp.link.Mdns*` |
| sonos-service-link-s | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.link.S*,org.gregochr.home.sonos.upnp.link.Mdns*` |
| sonos-service-rest | `-Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.* -Dpit.excludedClasses.extra2=org.gregochr.home.sonos.command.* -Dpit.excludedClasses.extra3=org.gregochr.home.sonos.relay.* -Dpit.excludedClasses.extra4=org.gregochr.home.sonos.device.*` |
| sonos-service-relay | `-Dpit.targetClasses=org.gregochr.home.sonos.relay.*,org.gregochr.home.sonos.device.*` |
| sonos-service-command | `-Dpit.targetClasses=org.gregochr.home.sonos.command.*` |

Excluding `bridge` (rather than listing the other packages) means a later package lands in "rest" by itself.

**The sonos-service split** starts with step 4a, when the `upnp` client (SOAP, secure XML, parsers) and the `device`
seam first exist. `upnp.link` (SSDP and GENA, step 4b) is the slow, network-heavy part and has its own shard from
then on, so `sonos-service-upnp` excludes it (added in 4b). It is two shards, divided by time when one reached the
45 minutes: `sonos-service-link-s` names the classes of `upnp.link` that begin with `S` or `Mdns` (subscriptions,
sources, speaker checks, mDNS and SSDP search, about half the work), and `sonos-service-link` takes every other class
there by excluding those two patterns, so a new class lands in `link` unless its name begins with one of them.
`sonos-service-rest`
excludes `upnp.*`, which includes `upnp.link`, and `command.*`, which has its own shard (`sonos-service-command`: with
it, "rest" took 37 minutes and once hit the job's 45). It also excludes `relay.*` and `device.*`, which have their own
shard (`sonos-service-relay`: with them, "rest" was 3205 mutations in 40 minutes and then hit the 45), so every class
lands in exactly one shard, and a new package lands in "rest". The `sonos-service` `pit` profile sets `home.test.patience=3` for the mutation runs.

## How a change is made

Who does what: an Opus session plans the change and has the plan reviewed adversarially, then a Sonnet session
writes the code and runs the gates (`CLAUDE.md`, "Opus plans, Sonnet implements").

1. Branch from `main` (`feat/…`, `fix/…`, `chore/…`, `docs/…`). Conventional commit messages.
2. Run `./mvnw clean verify` until it is green, and add a `changelog.d/` entry.
3. Push and open a ready PR (not a draft) against `main`.
4. **CI and Codex review every PR.** Codex reacts 👀 while it is reviewing and 👍 when it finds nothing; anything
   else arrives as review comments. Fix findings and push again. On a later round, judge only comments on the
   current head commit; ask for another round with an `@codex review` comment.
5. **Squash-merge only when CI is green, SonarCloud shows zero open issues on the PR, and Codex has given 👍 on
   the exact head commit.** The quality gate passes some code smells; they still block. Fix every Sonar issue,
   never suppress it (owner, 2026-12-08). Re-check all three just before merging.
   The macOS check of `release.sh` is the exception: it is not required, and GitHub often has no Mac to run it. Don't
   wait for it. If it has not run, run it on the owner's Mac instead (`/bin/bash scripts/test/release.test.sh`), or
   skip it when the PR changes nothing under `scripts/` or `.github/` (owner, 2026-12-24).

## Releasing

A release is made from the owner's Mac with `scripts/release.sh` (needs `gh` logged in, `git`, `ssh`, `jq` and `curl`;
no docker). It works the version out from the git tags and asks one question:

```text
(1) major v1.0.0  (2) minor v0.4.0  (3) patch v0.3.8  [q to quit]:
```

Before asking it brings the checkout to origin/main: from another branch it runs `git switch main`, and a main that is
only behind is fast-forwarded (each is reported). It refuses a tree with changes to tracked files (it never stashes,
resets or discards), and a main that is ahead of or has diverged from origin (unpushed commits must not be released).
If the checkout's `scripts/release.sh` is then not the text that is running (the fast-forward replaced it, or it was
started from another copy), it starts the checkout's one in its place, once, with the same arguments and environment,
and says so; this happens before the question, any tag or anything sent. (Bash keeps running the old file's text after
git replaces it: that is how v0.5.0 was deployed without the watch and backup files.) A `release.sh` from before this
rule cannot do it, so pull once by hand in such a checkout. Untracked files are ignored with a warning. The version is the highest final tag `vMAJOR.MINOR.PATCH` (prereleases
are ignored; no tag means 0.0.0). Then it:

1. checks the Image workflow succeeded for origin/main's commit (waits if it is running, refuses if it failed);
2. pushes an annotated tag `vX.Y.Z` (only that tag; a tag is never deleted or moved);
3. watches the tag's Image run (its URL is printed first): every Publish job (one for each app) must succeed;
4. creates the GitHub Release with `gh release create --verify-tag` unless one exists, its notes built from the
   `changelog.d/` entries added since the previous tag, grouped by category (the usual five first, then any other
   category such as CI, Ops or Tests under its own heading; there is no `CHANGELOG.md`);
5. checks that each `ghcr.io/gregochr/home-control-<module>:vX.Y.Z` is public, with an anonymous query to GHCR (a pull
   token from `ghcr.io/token`, then a HEAD of the manifest: 200 is public, 401 or 403 is private and the script waits
   while you make it public, 404 is a hard failure naming the module, and any network or tool error is a hard failure,
   never "private"). A package starts private on its first publish, and the `sha-*` packages that every push to main
   creates are already there, so on the first release you may well still have to make them public;
6. over `ssh` to `HC_DEPLOY_HOST` (default `dockermacmini`): checks `/opt/home-control` exists and is writable, then
   takes the deploy lock (`deploy.lock`, the one `deploy.sh` uses) **before** it touches any file and holds it to the
   end, so a deploy that is already running never sees a mixed set of files. It fetches `compose.yaml`, `deploy.sh`
   and `config.example.yaml` of the tag, and `watch.sh`, `backup.sh` and their units (into `systemd/`) when the tag has
   them, decided on the Mac from the tag, file by file (`docs/STEP-7.md` section 4). All are fetched, or none are
   replaced; these files are moved first. It keeps the files it replaces as `*.previous`, and runs `./deploy.sh vX.Y.Z`
   (never touching `config.yaml`).
   `deploy.sh` is told the lock is inherited (`HC_DEPLOY_LOCK_FD=9`) and verifies that it is: fd 9 is the lock file,
   somebody holds the lock, and that descriptor is the holder; otherwise it refuses. Run directly, it takes the lock
   itself as before. The script's exit status is `deploy.sh`'s own, or 90 (the host's setup is missing), 91 (a fetch
   failed, nothing replaced), 93 (another deploy holds the lock, nothing touched), 94 (a preparation step such as the
   backup, `chmod` or a move failed: the message says which files changed, and `deploy.sh` was not run; or the tag's
   music-service is being deployed and `/opt/home-control/music` is missing, found before anything is removed or
   replaced) or 255 (ssh
   itself). It then prints `release.json`, says when a unit is not installed or differs from the fetched one or a
   ping address is missing (`docs/SETUP.md` sections 12 and 13; it never runs `sudo`), probes ports 8781 to 8785 and
   sends a macOS notification.

If `deploy.sh` rolls back, the rollback ran with the new `compose.yaml`; the old files are the `*.previous` ones, and
the script prints the two `mv` commands that put them back.

Options: `VERSION` (skip the question), `--no-deploy` (stop after step 5), `--yes` (never wait for a private package)
and `--help`. **`--redeploy vX.Y.Z`** finishes a release that stopped part way, from whatever point it stopped. It
does not move the checkout, so after fetching it refuses, having done nothing else, when origin/main's `release.sh`
differs from the one running; `git switch main && git pull --ff-only origin main`, then run it again. It
needs the tag to exist: on origin, or only locally on a commit of origin/main, in which case it pushes it. Then it
repeats steps 3 to 6, each skipped or satisfied if already done (a Release that exists is left alone). Add
`--no-deploy` to resume only steps 3 to 5 and stop before the deploy. Every failure message names this one command. `HC_MODULES` is passed to `deploy.sh` only if set, and then only those packages are
checked. The apps a tag lacks are those with no service in its `compose.yaml` (a tag from before admin-app or
music-service, say): `--redeploy` stops and removes their containers, takes them out of `release.json`, and deploys,
checks and probes only the others.

OpenAPI enforcement: while the newest release tag is `v0.x`, `openapi-diff` stays advisory, and it enforces from
`v1.0.0`. Until then choose minor or patch.

Tests: `scripts/test/release.test.sh` (it runs the host-side script for real against a throwaway directory). The script
must work under macOS's `/bin/bash` 3.2, so run `/bin/bash scripts/test/release.test.sh` before changing it; CI does the
same on macOS (the test needs `flock`: `brew install flock`).

## One-off repository setup

These are done once, by the owner, on GitHub and SonarCloud:

- **Branch protection on `main`:** require a PR, require the `Build — verify, coverage & Sonar`,
  `Mutation testing (PIT)`, `Lint — workflows, Dockerfile, YAML & shell` and `CodeQL` checks, and allow squash merging only.
- **Allow auto-merge** in the repository settings (for `dependabot-auto-merge.yml`).
- **SonarCloud:** import the repository in the `gregochr` organisation, turn off *automatic analysis* (CI does the
  scan), and add the `SONAR_TOKEN` secret.
- **NVD:** add `NVD_API_KEY` as an Actions secret only (not as a Dependabot secret) for Dependency-Check. Until it exists, PRs skip the scan with a notice (the weekly run fails instead). Fork and Dependabot PRs get no Actions secrets, so they skip it too; the weekly run covers them.
- **Codex:** turn on code review for this repository in Codex's settings, as for goldenhour.
