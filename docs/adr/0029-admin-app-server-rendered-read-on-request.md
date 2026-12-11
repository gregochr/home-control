# ADR-0029: The admin app's pages: server-rendered, no JavaScript, read on request

## Status

Accepted, 2026-12-11, by the owner, who confirmed every open question of the step 8 plan (`docs/STEP-8.md`, "Owner
decisions": no JavaScript in v1, pages that refresh themselves, YAML copied by select-all). Taken by planning in
STEP-8 plan v2 after three independent reviews (design, security, codebase fit).

Notes: nothing is built yet. The module lands in PR 8a and its screens in 8b to 8d. The Mustache auto-configuration
on Spring Boot 4.1 is unproven here: 8a's first test (`MustacheSetupTest`) is the stop rule, with Thymeleaf under the
same template rules as the fallback, which goes to the owner first.

## Context

The admin app (ADR-0022) is a read-only client with four screens: devices, discovery and keys, commands and health,
favourites and scenes. Every gate in the repository (JaCoCo per class, PIT, Checkstyle, SpotBugs, Sonar with zero
issues, OWASP, Dependabot) is built for Java. A browser page is also the first place in the project where
attacker-shaped text (room names, track titles, favourite names from the devices) reaches HTML, so escaping and
script execution matter. The live picture is already in both services' event streams, but the only stream follower
is deck-adapter's: a loop, session, resume and applier that are merged, concurrency-heavy code (STEP-5).

## Decision

- **Pages are rendered on the server with Mustache** (Boot's support, JMustache), with an explicit compiler: HTML
  escaping on, strict sections, no default or null value (a missing variable fails rendering), and no access to the
  Spring environment. Mustache is logic-less, so every rule (labels, tones, counts, the YAML to copy) lives in Java
  view models that the gates already measure.
- **No JavaScript.** The pages carry a `Content-Security-Policy` with no `script-src`, no inline styles and no
  external resources, and every handler is `GET`. A template-rules test fails on unescaped output, `<script`, an
  event attribute, a `style=` attribute, a form, an external URL or a URL built in a template.
- **Reads on request, not from the event streams.** Each page makes two to six loopback GETs in parallel, each with a
  2 s deadline, all served from the services' caches, so a page never causes device traffic. The app holds no
  mirror, no threads and no subscriber slot.
- **Live updates by meta refresh**: the Devices and Commands pages refresh every 15 s by default (`admin.refresh`,
  5 s to 60 s, or off); the Discovery and Favourites pages don't, so a selection being copied is never lost.
- **Revisited when a second stream consumer arrives** (D31 in PLAN §10): deck-adapter's follower is then extracted
  into a `platform-client` module rather than copied.

## Options considered

- **Server-rendered Mustache, no script, read on request (chosen).** One toolchain, every rule gated, nothing to run
  in the browser. Cost: no live push; a page is as fresh as its last refresh.
- **A single-page app.** Live and interactive, but it needs npm, a bundler, a JavaScript test runner, coverage and
  mutation gates of its own, an npm audit beside OWASP and Dependabot for a second ecosystem: a second toolchain for
  four read-only screens.
- **Thymeleaf.** Escapes too, but allows expressions in templates, which no gate measures. Kept as the fallback.
- **An event-stream mirror in the app.** Live state, but it would duplicate deck-adapter's follower (Sonar's
  duplication gate fails copies) or force an extraction of concurrency code outside its own reviewed PR. With no
  script there is nothing to relay live to the browser, and it costs a subscriber slot of the 8 per address.
- **A small hand-written script** (refresh, copy button). Reopens `script-src` and the escaping questions for a
  convenience; meta refresh and select-all cover it.

## Consequences

- Good: the admin app is held to the same gates as the services; no second ecosystem to keep current.
- Good: no script can run even if markup were injected, and device text is escaped on output.
- Good: no resident cost; the read load is bounded (one open Devices tab makes about 16 loopback GETs a minute) and
  the starter logs successful GETs at DEBUG, so an open tab does not flood the INFO log.
- Bad: no live updates, no copy button, no buttons that act; actions are shown as the request or YAML to copy.
- Bad: two reads on one page are not one snapshot, so the pages follow consistency rules (state says what exists, the
  catalogue only names it; a pending command already in the outcomes is dropped).
- Risk accepted: Mustache on Boot 4.1 is unproven until 8a's first test passes.

## Related

- `docs/STEP-8.md` (decisions 1 to 3, "Module layout", "Testing rules for every PR"); `docs/PLAN.md` §10 step 8 and
  the hardening tail (D31).
- ADR-0014, ADR-0017, ADR-0022, ADR-0026, ADR-0030.
