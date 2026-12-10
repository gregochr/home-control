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
| OpenAPI contract | `openapi-diff` of each `*/openapi.json` against the newest `v*` release: a breaking change or a deleted spec fails. Before the first `v*` tag it is advisory (the change log against the base branch is printed), but a deleted spec still fails | `scripts/ci-openapi-diff.sh`, run by the `ci.yml` "Lint" job |

**Never lower a threshold, or add an exclusion or suppression, to make a build pass without the owner's say-so.**

### PIT shards

One job cannot hold the whole PIT run, so CI runs it as parallel shards (`PIT — <shard>`), each with the same
`pit` profile (mutators, 85% threshold, exclusions, threads) and its own threshold check. A final job named exactly
`Mutation testing (PIT)` (the required check) fails unless every shard succeeded, or the change was docs-only.
Today there is one shard per module, except `hue-service` and `sonos-service`, which are split (hue in two, sonos in three):
`platform-core`, `platform-spring-boot-starter`, `deck-adapter` (one shard, since step 5a), `hue-service-bridge`, `hue-service-rest`, `sonos-service-upnp`,
`sonos-service-link` and `sonos-service-rest`. Each runs
`./mvnw -B -ntp install -DskipTests -pl <module> -am` (upstream modules built, no PIT), then
`./mvnw -B -ntp -Ppit test-compile pitest:mutationCoverage -pl <module>`.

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

`pit.targetClasses` and `pit.excludedClasses.extra` (comma-separated globs) are root-pom properties; their defaults
mutate everything and exclude nothing extra, so a plain `./mvnw -Ppit ...` is unchanged. A new module needs a new
matrix entry in `ci.yml`.

**The hue-service split is live** (since step 3b, when packages other than `bridge` appeared; `bridge` alone is about
21 minutes, the rest about 34). The two matrix entries share `module: hue-service`:

| Shard | `extra` (appended to the PIT command above) |
|---|---|
| hue-service-bridge | `-Dpit.targetClasses=org.gregochr.home.hue.bridge.*` |
| hue-service-rest | `-Dpit.excludedClasses.extra=org.gregochr.home.hue.bridge.*` |
| sonos-service-upnp | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.* -Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.link.*` |
| sonos-service-link | `-Dpit.targetClasses=org.gregochr.home.sonos.upnp.link.*` |
| sonos-service-rest | `-Dpit.excludedClasses.extra=org.gregochr.home.sonos.upnp.*` |

Excluding `bridge` (rather than listing the other packages) means a later package lands in "rest" by itself.

**The sonos-service split** starts with step 4a, when the `upnp` client (SOAP, secure XML, parsers) and the `device`
seam first exist. `upnp.link` (SSDP and GENA, step 4b) is the slow, network-heavy part and has its own shard from
then on, so `sonos-service-upnp` excludes it and `sonos-service-link` targets only it (added in 4b). `sonos-service-rest`
excludes `upnp.*`, which includes `upnp.link`, so every class lands in exactly one shard. The `sonos-service` `pit` profile sets `home.test.patience=3` for the mutation runs.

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

## Releasing

A release is made from the owner's Mac with `scripts/release.sh` (needs `gh` logged in, `git`, `ssh` and `jq`; `docker`
is optional). It works the version out from the git tags and asks one question:

```text
(1) major v1.0.0  (2) minor v0.4.0  (3) patch v0.3.8  [q to quit]:
```

Before asking it brings the checkout to origin/main: from another branch it runs `git switch main`, and a main that is
only behind is fast-forwarded (each is reported). It refuses a tree with changes to tracked files (it never stashes,
resets or discards), and a main that is ahead of or has diverged from origin (unpushed commits must not be released).
Untracked files are ignored with a warning. The version is the highest final tag `vMAJOR.MINOR.PATCH` (prereleases
are ignored; no tag means 0.0.0). Then it:

1. checks the Image workflow succeeded for origin/main's commit (waits if it is running, refuses if it failed);
2. pushes an annotated tag `vX.Y.Z` (only that tag; a tag is never deleted or moved);
3. watches the tag's Image run: all three Publish jobs must succeed;
4. creates the GitHub Release with `gh release create --verify-tag`, its notes built from the `changelog.d/` entries
   added since the previous tag, grouped by category (there is no `CHANGELOG.md`);
5. checks that each `ghcr.io/gregochr/home-control-<module>:vX.Y.Z` resolves without a login, and waits while you make
   a private one public (the first release);
6. over `ssh` to `HC_DEPLOY_HOST` (default `dockermacmini`): fetches `compose.yaml`, `deploy.sh` and
   `config.example.yaml` of the tag into `/opt/home-control` (never `config.yaml`) and runs `./deploy.sh vX.Y.Z`; its
   exit status is the script's. It then prints `release.json` and probes ports 8781 to 8783, and sends a macOS
   notification.

Options: `VERSION` (skip the question), `--no-deploy` (stop after step 5), `--redeploy vX.Y.Z` (only step 6, for an
existing tag, after a deploy failed), `--yes` (never wait for a private package) and `--help`. `HC_MODULES` is passed to
`deploy.sh` only if set. If anything fails after the tag is pushed the tag stays, and the script says so and how to
re-run only the deploy. Tests: `scripts/test/release.test.sh`.

## One-off repository setup

These are done once, by the owner, on GitHub and SonarCloud:

- **Branch protection on `main`:** require a PR, require the `Build — verify, coverage & Sonar`,
  `Mutation testing (PIT)`, `Lint — workflows, Dockerfile, YAML & shell` and `CodeQL` checks, and allow squash merging only.
- **Allow auto-merge** in the repository settings (for `dependabot-auto-merge.yml`).
- **SonarCloud:** import the repository in the `gregochr` organisation, turn off *automatic analysis* (CI does the
  scan), and add the `SONAR_TOKEN` secret.
- **NVD:** add `NVD_API_KEY` as an Actions secret only (not as a Dependabot secret) for Dependency-Check. Until it exists, PRs skip the scan with a notice (the weekly run fails instead). Fork and Dependabot PRs get no Actions secrets, so they skip it too; the weekly run covers them.
- **Codex:** turn on code review for this repository in Codex's settings, as for goldenhour.
