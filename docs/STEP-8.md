# Step 8: the admin app and the artwork proxy

Status: **plan v2** (2026-12-11): v1 reviewed through three lenses (design, security, codebase fit); every finding
folded in or decided below. The owner confirmed every open question on 2026-12-11 ("Owner decisions"). It turns
`docs/PLAN.md` §10 step 8 (and H5 decision D27) into PRs Sonnet can build, using §3.5 (clients and the LAN), §5.1 and
§5.5 (Sonos endpoints and favourites), §6.1 (Hue), §8 (testing), §9 (operations), ADR-0014 and ADR-0022. Where this
file and PLAN disagree, PLAN is updated in the same PR as this file ("Changes in this PR, outside STEP-8.md"). The
review log is at the end.

The four screens exist as mockups (Devices, Discovery and keys, Commands and health, Favourites and scenes). They are
design input only and are **not committed**: they use real-looking names, brand logos and externally hosted fonts and
images. This file describes each screen with placeholder names (`lounge`, `bed1`, `guest_room`, `radio_one`,
`lounge_relax`), and lists where v1 departs from the mockups ("The screens").

## Scope and split

`admin-app` is the second **client** of the device services, after deck-adapter. It is a read-only web app on the home
server. The owner's browser talks only to it, and it reads both services server-side. It never sends a command, never
writes configuration and never talks to a speaker or the bridge. The artwork it shows comes from two new endpoints on
sonos-service, so no speaker address or media URI ever leaves the service.

Step 8 lands as **seven PRs**:

| PR | Contents | Needs |
|---|---|---|
| **8.1** | **`pinned` in both catalogues**: an additive boolean on every catalogue entry, decided in each service's `KeyResolver`, so a client can tell a pinned key from a derived one | nothing |
| **8.0** | **Artwork proxy** in sonos-service: `GET /v1/favourites/{alias}/art`, `GET /v1/rooms/{room}/art`, the art ids in room state and the catalogue, the `ArtSource` device seam and its `upnp.link` implementation, `platform-core`'s new `media.ImageType`, and in the starter **problems that do not depend on `Accept`** (D27) | 8.1 |
| **8a** | **The module**: `admin-app` on the starter, settings and `BindCheck`, the service client, the state reader and the **catalogue reader (names)**, security headers, the page frame, the **Devices** page (no art yet), the first pacts (state and catalogue), deploy wiring. Also, outside the module: the **starter's filter order shift** and **DEBUG logging of successful GETs**; `platform-core`'s new **`json` package**, extracted from deck-adapter, with deck-adapter moved onto it; the **`ClientRules` overload** | nothing |
| **8b** | **Discovery and keys**: how each key is held, unresolved entries, the YAML to copy; `pinned` and `unresolved` added to the catalogue pact interactions | 8a, 8.1 |
| **8c** | **Commands and health**: each service's recent outcomes in its own section, filters, a detail panel from `GET /v1/commands/{id}`, and the health cards | 8a |
| **8d** | **Favourites and scenes**, and **art** on Devices and favourites through the admin's own art relay | 8a, 8.0 |
| **8e** | **Checks with the owner** after the first release that carries the app: access, browsers, art on real speakers | 8d released |

**What runs in parallel, and in what order:**
- **8.1 first, then 8.0.** Both edit sonos's `CatalogueBody`, `Catalogue`, `CatalogueBuilder` and
  `CatalogueEndpointTest`, `docs/API.md` and `openapi.json`. Building them in sequence avoids a three-way rebase of
  the same records.
- **8a runs in parallel with 8.1** (and with 8.0 once 8.1 has merged). 8a and 8.0 both touch the starter and
  `PlatformLayersArchitectureTest`, in different classes; whichever merges second rebases and re-runs the starter's
  tests.
- **8b and 8c after 8a**, in parallel. Both add interactions to the same consumer pact classes, so the second one
  rebases and regenerates `pacts/`.
- **8d after 8a and 8.0.** It no longer waits for 8b: the catalogue reader it needs is in 8a. If 8b has not merged,
  8d's pact interactions and 8b's rebase on each other as above.

**Why this split.**
- **8.0 is the first endpoint where a service fetches something for a client.** Its safety rules (no SSRF, limits,
  content checks) are reviewed on their own, apart from UI code. It is useful without the admin app: the art
  endpoints are permanent `/v1` API for any client (owner, 2026-12-11).
- **8.1 is an API change in both services.** It is reviewed as one, like an H6 item.
- **8a is the foundational PR** (a new module, deploy wiring, the security headers, the shape every page follows, and
  three changes to shared code). CLAUDE.md asks for two independent review lenses before it opens. The Devices page
  goes with it so the frame is proven on a real page. The catalogue reader is in 8a because the Devices page already
  needs display names, and 8d should not wait for 8b.
- **Each later PR is one screen** with its readers, its pact interactions and its tests.

## What the app is, and is not

- **A client, not a device service.** It has no `ServiceDescriptor`, so the starter's `/v1/state`, `/v1/events` and
  `/v1/commands` are not served. Like deck-adapter, it uses `HomePlatformWebAutoConfiguration` only: the Origin and
  Host filters, the body limit, `X-Client-Id` logging, problem JSON for framework errors, health, liveness and the
  watchdog. It depends on `platform-core` and the starter only, enforced by `ClientRules` (with the Mustache overload,
  below) and the enforcer's `bannedDependencies`, copied from deck-adapter's pom.
- **Read-only** (ADR-0022). Every handler is `GET` (and so `HEAD`). There are no forms, no POST and no config write.
  (Amended 2026-12-27, step 12.3e, `docs/STEP-12B.md` section 5: the Music page, `/music`, has one form, a GET search box, and there is still no
  POST, no config write and no script.)
  Where the mockups had buttons that act (Play, Recall, Rescan, Pin, Rename), v1 shows the request or the YAML to
  copy instead.
- **What it reads**, from both services, with `X-Client-Id: admin`:
  - `GET /v1/state`
  - `GET /v1/catalogue`
  - `GET /v1/commands?limit=200` (with `resource` and `client` passed through), and `GET /v1/commands/{id}` for the
    detail panel
  - `GET /actuator/health`, status only
  - sonos-service's two art endpoints (8.0)
  - deck-adapter's `GET /actuator/health`, status only

  It does not read `GET /v1/events` (decision 2).
- **Where it listens:** `127.0.0.1:8784` only. The owner reaches it through `tailscale serve` or an SSH tunnel
  (Operations).

## Decisions taken by default

Each is stated with its reason. Items marked **ADR** are recorded as ADRs in this PR. Items marked **owner** were
confirmed by the owner on 2026-12-11 ("Owner decisions").

1. **Server-rendered pages, no JavaScript** (ADR-0029, owner). Spring MVC renders the pages with **Mustache** (Boot's
   Mustache support, JMustache), and the browser gets HTML and one stylesheet. Mustache is logic-less: a template can
   only print a value or loop over a list. So every rule (labels, tones, arrows, counts, YAML) lives in Java view
   models, which JaCoCo (95/90 per class), PIT, Checkstyle, SpotBugs and Sonar already gate. A single-page app would
   need npm, a bundler, a JavaScript test runner, coverage and mutation gates of its own, an npm audit beside OWASP,
   and Dependabot for a second ecosystem. That is a second toolchain for four read-only screens.
   - Thymeleaf was weighed. It escapes too, but it allows expressions in templates, which no gate measures.
   - **Mustache is managed by Boot's BOM** (`spring-boot-starter-mustache`, `spring-boot-mustache`, JMustache 1.16),
     so 8a needs no version of its own. 8a's first commit proves the auto-configuration takes the app's own compiler
     (`MustacheSetupTest`, below). **Stop rule:** only if that test cannot pass does Sonnet stop and report; the
     fallback is Thymeleaf with the same template rules, extended to ban `th:utext`, `th:inline` and `__${…}__`
     preprocessing, and it goes to the owner first.
2. **Request-time reads, not event streams** (ADR-0029, owner). Each page reads what it shows when it is rendered:
   about two to seven loopback GETs, made in parallel on virtual threads, each with a 2 s deadline. Every one of those
   reads is served from the services' caches and never causes device traffic (PLAN §5.1, §6.1). The reasons:
   - **Following the streams needs a shared follower.** deck-adapter's stream loop, session, resume and applier are
     the only implementation. A second copy would fail Sonar's duplication gate, and extracting it into a
     `platform-client` module is a refactor of merged, concurrency-heavy code that deserves its own PR and review.
     That extraction is a hardening-tail item (D31, below), taken when a second stream consumer arrives.
   - **Nothing would use the liveness.** With no JavaScript there is nothing to relay live to the browser; a page
     refresh reads fresh state anyway.
   - **No resident cost.** The admin holds no mirror, no threads and no subscriber slot (deck-adapter already uses one
     of the 8 per address on `127.0.0.1`).
   - **The read load is bounded and logged quietly**: refresh is 15 s by default (decision 3), and the starter logs
     successful GETs at DEBUG (8a), so an open tab does not flood the INFO log.
3. **Live updates by refresh** (owner). The Devices and Commands pages carry `<meta http-equiv="refresh">`
   (`admin.refresh`, **15 s** by default, between 5 s and 60 s; 0 turns it off). At 15 s, one open Devices tab makes
   about 20 loopback GETs a minute. Discovery and Favourites don't refresh, so a selection being copied is never
   lost; each has a "Reload" link. There is no clipboard button: the YAML sits in a `<pre>` styled
   `user-select: all`, so one click selects it all.
4. **Port 8784, bound to `127.0.0.1` only** (ADR-0022 narrowed, owner).
   - `server.address: 127.0.0.1` is fixed in `application.yaml`, not configurable. **`BindCheck`** fails startup:
     - unless `server.address` is a non-blank IP literal (parsed with `InetAddress.ofLiteral`, so no name is ever
       resolved) that is a loopback address (any address in 127/8, or `::1`);
     - if `management.server.port` is set and differs from the server port, unless `management.server.address` is
       set and passes the same check;
     - and, on `WebServerInitializedEvent`, if the address the server actually bound is not loopback.

     So an environment override that binds all interfaces, a blank `SERVER_ADDRESS=`, or `MANAGEMENT_SERVER_PORT=9000`
     cannot put it on the LAN.
   - It does not bind the Tailscale address, which ADR-0022 allowed:
     - the image's `HEALTHCHECK`, `deploy.sh` and `release.sh` all probe `127.0.0.1:<port>`;
     - after a reboot, `tailscale0` may have no address yet when the container starts;
     - `tailscale serve` gives the tailnet HTTPS and Tailscale ACLs with no change to the app.
   - `server.request.header.forwarded.strategy: none`: the app never trusts `X-Forwarded-*`. Behind
     `tailscale serve` every request's remote address is `127.0.0.1` (SETUP says so). The app never reads or logs
     `Tailscale-User-*` headers.
   - ADR-0022 gets a dated "narrowed" note. ufw needs no rule.
5. **The browser never reaches a service.** The services refuse any `Origin` and have no CORS (ADR-0014), and nothing
   changes there. Art is relayed by the admin app: the page uses `/art/sonos/…` on its own origin, and the admin
   relays from sonos-service. The browser sees neither the service's address nor anything from a speaker.
6. **Security headers on every response** of the admin app, including errors, static files, art and the starter's
   own 403, 404 and 405:
   - `Content-Security-Policy: default-src 'none'; style-src 'self'; img-src 'self'; base-uri 'none';
     form-action 'self'; frame-ancestors 'none'` (`'none'` until step 12.3e's search box). There is no `script-src`, so no script can run even if markup were
     injected. No inline `style` attributes: dynamic widths use `<meter>`, and a few precomputed CSS classes stand
     where the mockups used inline styles.
   - `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`,
     `Cross-Origin-Opener-Policy: same-origin`, `Cross-Origin-Resource-Policy: same-origin`.
   - `Cache-Control: no-store` on pages, which show live state. Static files and art have their own caching rules.
   - **How every response gets them:** `SecurityHeadersFilter` is registered at `Ordered.HIGHEST_PRECEDENCE` for
     every dispatcher type (`ERROR` included) and sets the headers **before** calling the chain. The starter's
     filters move down one place (8a, "Starter changes"), so the Origin filter's 403, which is written without
     calling the chain, already carries them.
   - **CSRF:** there is nothing to forge, since every handler is GET. The starter's Origin filter refuses any request
     with an `Origin`, so a cross-site POST is 403 before it reaches the 405.
   - **Host:** the starter's Host check applies (IP literal, `localhost` or `home.allowed-hosts`), which stops
     DNS-rebinding reads. If `tailscale serve` passes the MagicDNS name as `Host`, the owner adds it to
     `home.allowed-hosts` (check 8e.1).
   - No external resources: system font stack, no CDN, no brand logos, no inline SVG. A test enforces it (template
     rules).
7. **What it never shows.** It can only render what the services' API already gives, and that holds no media or stream
   URI, token, IP address or raw device id (PLAN §3.5). On top of that:
   - it has no secret mounted and never reads the Hue key;
   - it binds only `home` and `admin` from the shared `config.yaml` and never renders a configuration value;
   - it never shows the services' URLs;
   - it exposes only `health` under `/actuator`;
   - its logs carry no track text, stream title, favourite name, art id or `Tailscale-User-*` header.

   Hashed ids **are** shown: they are what a pin needs. Device text is escaped on output even though the services
   already strip it.
8. **Artwork ids in the API** (ADR-0030, with 8.0).
   - Room `reported` gains `art`: 16 hex characters, or null. The coordinator's track art, mirrored to members as
     track is.
   - Each Sonos catalogue favourite gains `art` too.
   - **The id is a keyed hash:** HMAC-SHA-256 of the art reference, truncated to 64 bits (16 hex), with a random key
     generated at each start (`SecureRandom`, never configured or logged). It changes when the art changes, so a
     client can version an image URL. Ids change on a restart; that is harmless, since clients revalidate. It is never
     an unkeyed hash of the URI, which a client could confirm a guessed URI against (ADR-0014).
   - It is null when there is no art, or when the reference fails the **shape** rules (8.0, "The fetch rules": a
     foreign host, a path outside the allow-list), so clients don't ask for art that will 404. Fetch-time checks
     (topology, subnet) are not applied at state time.
   - Additive inside `/v1`. Equal art ids raise no `state` event, so the 10 s metadata repeats (PLAN §3.4) still emit
     nothing.
9. **`pinned` in the catalogues** (8.1, no ADR: additive). A client can then show which keys survive a rename. Without
   it, the Discovery screen could not say the one thing it exists for.
10. **D9** (a generic `GET /v1/{kind}/{key}`) is not needed by the admin app, which reads `/v1/state`. It moves to the
    hardening tail (owner).
11. **The art endpoints are permanent `/v1` API** (owner, 2026-12-11), for any client, with the caching rules in 8.0
    ("Headers"). They are documented in `docs/API.md` and covered by the breaking-change rules of ADR-0028.

## Module layout

`admin-app`, `<finalName>app</finalName>`, `AdminApplication`. It goes into the parent's `<modules>` after
deck-adapter and **before hue-service and sonos-service**, so one clean build writes its pacts before the providers
verify them.

Dependencies (declared directly, because `dependency:analyze` runs with `failOnWarning`; starters alone would leave
"used undeclared" warnings, as deck-adapter's pom shows):
- `platform-core`, the starter, `spring-boot`, `spring-boot-autoconfigure`, `spring-web`, `spring-webmvc`,
  `spring-context`, `spring-beans`, `spring-core`, `spring-boot-mustache`, `jmustache`, Jackson 3 (`jackson-core`,
  `jackson-databind`), `slf4j-api`; whatever else `dependency:analyze` names, declared rather than suppressed;
- test scope: `platform-core`'s test fixtures, Pact's `junit5` consumer, `jsoup` (parsing rendered pages; version
  managed in the root pom), Spring Boot's own YAML loader and binder (already on the class path) to read the generated YAML, and the Spring test artifacts
  deck-adapter declares;
- copied from deck-adapter's pom: the enforcer's `bannedDependencies`, surefire's `pact.writer.overwrite` and
  `pact.rootDir`, and the `pit` profile.

Packages under `org.gregochr.home.admin`:

| Package | PR | Contents | May depend on | PIT |
|---|---|---|---|---|
| `settings` | 8a | `AdminSettings` (URLs and refresh, validated), `BindCheck` (shared since 13b.0, STEP-13) | JDK, `platform-core` (`http`'s `BaseUrl`) | yes |
| `read` | 8a–8d | Tolerant readers over Jackson 3 trees: `StateReader`, `CatalogueReader`, `OutcomeReader`. The records they produce (`SonosRoom`, `SonosHome`, `HueGroup`, `HueHome`, `CatalogueEntry`, `Outcome`, …), and `Read<T>` (sealed: `Got(T)` or `Missing(why)`) | JDK, Jackson 3, `platform-core` (`ResourceKey`, `naming`, `json`) | yes |
| `client` | 8a, 8d | `ServiceClient` (JDK `HttpClient`, HTTP/1.1, over `DeadlineExchange`), `ServiceSource` (the port the pages use), `ArtRelay` | `read`, `settings`, `platform-core` (`http`, `media`, `time`) | yes |
| `view` | 8a–8d | Page models and every display rule: `DevicesPage`, `DiscoveryPage`, `PinYaml`, `CommandsPage`, `HealthCards`, `CataloguePage`, `Tone`, `Percent`, `Links` (query strings) | `read`, `client` (the `ServiceSource` port only), JDK | yes |
| `api` | 8a–8d | Thin controllers (`DevicesController`, `DiscoveryController`, `CommandsController`, `CatalogueController`, `ArtController`), `SecurityHeadersFilter` | everything, and Spring | excluded by `*.api.*` |
| `config` | 8a | `AdminProperties`, `AdminBeans`, the Mustache compiler bean, `BindCheck`'s listener | everything, and Spring | excluded by `*.config.*` |

- The controllers go in `api` (they serve pages, not an API) so that the parent's existing PIT exclusions apply
  unchanged. No PIT exclusion or threshold changes.
- `api` and `config` hold no branch with a rule. Opus's diff review checks this, as in STEP-5.
- Templates live in `src/main/resources/templates/*.mustache`, the stylesheet in `src/main/resources/static/admin.css`.

**Mustache set-up** (`config`):
- An explicit `Mustache.Compiler` bean: `escapeHTML(true)`, `strictSections(true)`, **no `defaultValue` and no
  `nullValue`**, so a missing variable or section fails rendering; and **not** Boot's environment collector, so a
  template can never read a Spring property.
- `spring.mustache.servlet.expose-request-attributes`, `expose-session-attributes` and `allow-request-override` are
  `false`.
- Controllers return constant view names, never a name built from input.
- **No nulls in view models.** JMustache throws on a null with no `nullValue`, so every view record's components are
  non-null (an absent value is an empty string, an empty list or a boolean section flag). A rule test checks it over
  every record in `view`.
- **Loop names are unique to their item.** JMustache looks a name up through enclosing contexts, so inside
  `{{#rooms}}` a missing `name` would silently print the page's `name`. Item fields carry item-specific names
  (`roomName`, `sceneKey`), and an isolated-context render test proves each loop's template renders from its item
  alone.

**Static resources.** The starter sets `spring.web.resources.add-mappings=false` (`HomeDefaultsPostProcessor`). The
admin's `application.yaml` sets it back to `true`, with `spring.web.resources.static-locations: classpath:/static/`
and `spring.mvc.static-path-pattern: /static/**`, so only files under `static/` are served, only under `/static/`.
`spring.web.resources.cache.cachecontrol.no-cache: true` makes the browser revalidate the stylesheet.

**Errors in page controllers.** The starter's `HomeProblemAdvice` and `HomeErrorController` turn any thrown exception
into problem JSON, which is right for the services and wrong for a page. So:
- page controllers take query parameters as `String`, validate them in the view model, and return the **400 page**
  through a `ModelAndView` with its status set; they never throw for bad input;
- the art relay returns a `ResponseEntity` (404 with an empty body);
- framework 404 and 405 stay problem JSON, and carry every security header (decision 6).

**ArchUnit:**
- `AdminLayersArchitectureTest` with the layers above;
- `ClientRules.onlyThePlatformsPublicParts(base, "com.samskivert.mustache..", "jakarta.servlet..")`, a new overload
  (8a) taking extra allowed packages; only the admin's test uses it, so every other client keeps the strict rule;
- `TestRules.all()` and `TestRules.pactTestsAreTagged()`;
- `WallClockArchitectureTest` with **no owner**: the app reads no clock, compares no `Instant` and takes no interval
  between readings (`WallClockRules`). The relay's negative cache uses the monotonic `Ticker`;
- "every class in a listed package" and package cycles, as everywhere.

## Testing rules for every PR

As STEP-4 and STEP-5 ("Testing rules for every PR"), unchanged:
- no real waiting, `TestPatience`, every test server on `127.0.0.1:0`;
- no Mockito `any()` or `lenient()`;
- wall-clock HTTP timeouts as constructor parameters;
- the stability loops for every new HTTP test class;
- placeholders only.

For this step in particular:
- **The fake service** (`FakeService`): a JDK `HttpServer` that answers the read endpoints with scripted bodies,
  statuses and headers, and can hold headers, trickle a body or send too many bytes. It records each request's
  headers (`X-Client-Id: admin`, `Accept`, no `Origin`) and counts arrivals, so a test awaits "n requests arrived"
  instead of sleeping.
- **Page tests are MockMvc tests tagged `spring`** against a stub `ServiceSource`. They parse the HTML with jsoup and
  assert structure and text, never a full-page string compare.
- **Hostile text** (`HostileTextTest`): names, track titles and keys such as `<script>`, `"><img src=x>`, `{{x}}` and
  `$(x)` render as text on every page.
- **Template rules** (`TemplateRulesTest`, plain JUnit). It scans every template and fails on any of:
  - triple-mustache `{{{` or `{{&` (unescaped output);
  - `<script`, `<svg` or an `on…=` attribute;
  - a `style=` attribute;
  - `<form` or `<iframe` (but for the Music page's one search form, exactly as written, and no `form…=` override on a button or input);
  - any `http:` or `https:` URL (no external resource);
  - an attribute value that is not double-quoted;
  - an `href` or `src` holding a tag whose value does not start with a literal `/` (so a tag can never supply a
    scheme or host);
  - a `?` or `&` written next to a tag inside a URL: query strings are built in Java (`view.Links`, with
    `URLEncoder`) and printed whole.

  Each rule has fails-before evidence from a planted sample in a temp dir.
- **Page consistency** (rules below) is tested with deliberately inconsistent stubs: a resource in the catalogue but
  not in state, one in state but not the catalogue, a pending id that is already in the outcomes.
- **No values in logs**: a log-capture test asserts no track title, stream title, favourite name, art id or
  `Tailscale-User-*` value appears at any level.

**Page consistency rules** (every page):
- **State says what exists; the catalogue only names it.** A resource in the catalogue but not in `/v1/state` is not
  shown on Devices. One in state with no catalogue entry is shown by its key.
- **Discovery reads `unresolved` from the catalogue only**, never from the status resources, so its table and its
  counts come from one response.
- **Commands drops a "Pending" row** whose `pendingCommandId` already appears in the outcome list (the two reads are
  not one snapshot).

## 8.1: `pinned` in the catalogues

- **Where it is decided:** each service's `KeyResolver.resolve` (sonos `room.KeyResolver`, hue
  `catalogue.KeyResolver`) records, per resolved entry, whether its key **came from a pin**, and carries it on the
  entry to the catalogue. It is never recomputed by comparing names later.
- **sonos-service:** `rooms[]` and `favourites[]` gain `pinned`. A sleeping room that is listed because a pin names it
  is always `pinned: true`.
- **hue-service:** `rooms[]`, `zones[]`, `scenes[]` and `lights[]` gain `pinned`.
- A pin that matched nothing stays in `unresolved` as today.
- `openapi.json` for both, and `docs/API.md`'s catalogue tables.
- **Tests:**
  - `KeyResolverTest` (both services): a pinned entry, a derived one, a pin that wins a collision, a derived key that
    equals a pinned key on another entry (only the pinned one is `pinned`);
  - each service's `CatalogueEndpointTest` covers a pinned and a derived entry of every kind, and Sonos a sleeping
    room from a pin;
  - the OpenAPI drift test is regenerated. Existing pacts are unaffected (deck-adapter reads no catalogue).

**Done:** both catalogues say which keys are pinned; every gate is green.

## 8.0: the artwork proxy (sonos-service)

### Endpoints

| Endpoint | Art of |
|---|---|
| `GET /v1/favourites/{alias}/art` | The favourite's `upnp:albumArtURI`, from the cached favourites list |
| `GET /v1/rooms/{room}/art` | What the room's group is playing: the coordinator's `CurrentTrackMetaData` art, else its `AVTransportURIMetaData` art (radio). A member answers with its coordinator's |

`{alias}` is the favourite's catalogue key, as in `POST /v1/rooms/{room}/favourites/{alias}` (API.md).

**The order of checks**, for both endpoints:
1. Unknown or gone room or favourite: 404 `unknown-resource`.
2. `Accept` that admits neither `image/jpeg` nor `image/png`: 406 `not-acceptable`, before any fetch.
3. The art id and its reference, read together (below). `If-None-Match` equal to the current art id: **304**, with no
   device fetch. This comes before the offline check, so a cached image stays valid while a speaker sleeps.
4. Art id null: 404 `not-found`, `reason: no-art`.
5. The source speaker (below) known offline, or no online player in the household: 503 `device-offline`.
6. The cache, then the fetch.

**Answers:**

| Case | Answer | Cached |
|---|---|---|
| Art fetched and accepted | 200, `Content-Type` from the **sniffed bytes**, `Content-Length`, `ETag: "<art id>"` | 10 min |
| `If-None-Match` matches the current art id | 304 with the `ETag` | – |
| Unknown or gone room or favourite | 404 `unknown-resource` | – |
| No art, a reference refused by the rules, content refused (type, size, dimensions, header and bytes disagree, a 3xx), or the speaker's 404 | 404 `not-found`, `reason: no-art` | 60 s |
| An absolute URL whose authority matches no current player | 404 `not-found`, `reason: no-art` | no (an in-memory check) |
| The source speaker left the topology between the snapshot and the fetch | re-resolve the source once; if it is still gone, 503 `device-offline`, `Retry-After: 5` | no |
| Source known offline, or no online player | 503 `device-offline`, `Retry-After: 5` | no |
| The speaker answered 5xx | 502 `device-error` | 10 s, per key |
| The fetch ran past its deadline | 504 `device-timeout` | 10 s, per key |
| No fetch slot within 500 ms, or 16 requests already waiting | 503 `busy`, `Retry-After: 5` | no |
| The sniffed type is allowed but not acceptable to `Accept` (`Accept: image/png` and the art is JPEG) | 406 `not-acceptable` | the image is |

- `busy` is a new problem type, `ProblemType.BUSY("busy", 503)` in `platform-core` (added in 8.0, with
  `ProblemTypeTest`'s expected map updated): "the service is already fetching as much as it allows". The art
  controller sets `Retry-After: 5` on that response. New problem types are additive inside `/v1` (API.md).
- `HEAD` answers as `GET` would.
- Every error is problem JSON with an explicit `Content-Type`, whatever the `Accept` (D27, "Starter change" below).

### Headers

- **Room art:** `Cache-Control: no-cache` and the `ETag`. A room's art changes with the track, so a client must
  revalidate; the 304 path costs no device traffic.
- **Favourite art:** `Cache-Control: private, max-age=300` and the `ETag`. A favourite's art rarely changes.
- **Every art response** (200, 304 and every error): `Cross-Origin-Resource-Policy: same-origin`,
  `X-Content-Type-Options: nosniff`, and `Content-Security-Policy: default-src 'none'; sandbox`. A LAN page can then
  neither embed the image cross-origin nor tell art from no-art by probing with `<img>`, and a body opened directly
  can run nothing. ADR-0014 is amended to say so.

### Where the art reference comes from

The URI is carried internally and **never** put on `Track`, which is serialised.
- `upnp.DidlParser.trackState` and `upnp.LastChangeParser` (lines 72–73) read `upnp:albumArtURI` (unescaped exactly
  once) into `TrackState.Present` and so into `PlayerReport`; `upnp.link.FullReads` (line 82) does the same on a full
  read. `room.PlayerParts` and `room.StateProjector` (line 46) carry it to `RoomState`, which gains an internal `art`
  component (the reference and its id). A room whose coordinator is offline **keeps its last art id**, so its art
  endpoint answers 503 rather than no-art; an **asleep** room has none (404 no-art).
- `device.Favourite` gains `artUri` (both constructors), hidden from `toString`; `room.FavouritesCache`,
  `Catalogue.FavouriteEntry` and `CatalogueBody.FavouriteBody` carry the id, never the URI.
- `device.ArtRef(String uri)` carries the reference; its `toString` shows nothing of it. The URI **never** enters
  `reported`, an event, a problem or a log line; only its id does, through `room.ArtIds` (the HMAC, keyed at start).
- `device.ArtShape` holds the **shape** rules (below), which are pure: the projector and the favourites cache use it
  to null the id of a reference that can never be fetched.
- The room endpoint reads the room's art id, its reference and the current coordinator **in one `StateLock`
  snapshot**, the same one that produced `reported.art`. The favourite endpoint reads the favourite and the household
  topology the same way.

### The source speaker

- **Room art:** the coordinator from that snapshot.
- **Favourite art with a relative path:** the online player with the **lowest hashed id** in the chosen household's
  current topology. The choice is deterministic, so the cache and single flight see one source.
- **Favourite art with an absolute URL:** the player whose current address equals the URL's authority. If no current
  player has that address, the answer is `no-art`, **not cached** (the check is in memory): an absolute URL names its
  speaker and is never redirected to another.

### The fetch rules (no SSRF)

**Shape rules** (`device.ArtShape`, applied at state time and again at fetch time):
- **A speaker-relative path:**
  - starts with exactly one `/` (not `//`);
  - begins with the allow-listed prefix **`/getaa?`** (the only one in v1; 8e.3 may widen it by a later PR);
  - printable ASCII only: no space, `\`, `#`, `;`, CR or LF;
  - no dot segment (`/./`, `/../`, or a trailing `/.` or `/..`);
  - no `%2e`, `%2f` or `%5c`, in any case;
  - at most 2,048 characters.
- **An absolute URL**, parsed with `URI.create` (a failure is no-art):
  - scheme `http`, compared case-insensitively;
  - no user-info and no fragment;
  - the host is a strict dotted-quad IPv4 literal: four decimal octets 0–255, no leading zeros, no short or integer or
    hex forms, no trailing dot. Never a name, so DNS is never asked and rebinding is impossible;
  - it is then reduced to (authority, `rawPath` plus `?rawQuery`), and the path must pass the relative-path rules
    above.
- **Anything else is no-art:** `https`, `file:`, `x-sonos-…`, `[::1]`, a name.

**Choosing the source** (`art.ArtPolicy`, at fetch time). It decides only which player to ask:
- room art: the coordinator from the snapshot;
- favourite art with a relative path: the lowest hashed online player;
- favourite art with an absolute URL: the player whose `ArtSource.address(PlayerId)` matches the URL's authority.
  `Player.address()` is an `InetSocketAddress`, so the comparison is between
  `getAddress().getHostAddress() + ":" + getPort()` and the URI's `rawAuthority`. An absolute URL with no explicit
  port never matches. When **no** current player matches, the answer is no-art and is **not cached**: the check is
  an in-memory lookup, so caching would only hide a speaker that appears a moment later;
- if the chosen player has left the topology when the fetch starts (`ArtSource` answers "source gone"), it re-resolves
  the source **once**; if that fails too, 503 `device-offline`.

**Fetch rules** (`upnp.link.LinkArtSource`, the `ArtSource` implementation). These are enforced next to the HTTP
client, below the `art` layer, and a refusal comes back as a refused kind, which `art` answers as no-art:
- the player's address must be accepted by `SpeakerEndpointPolicy`. There is no port literal in the rules: the policy
  already decides which ports a speaker may have, and a test injects its own;
- the address must lie in the subnet of the interface the service advertises its event callback on. The prefix comes
  from the `InterfaceAddress` matching the advertise address (`NetworkInterface.getByInetAddress`), read once at start
  behind an injectable seam (`AdvertisedSubnet`). **If no prefix is found, every fetch is refused** (no-art);
- the address must not be in `100.64.0.0/10` (the tailnet) or one of the host's own addresses;
- the target URI is built from the player's address and the validated path, then its `rawAuthority` is compared with
  `getHostAddress() + ":" + getPort()` of the player's address again.

**What "a speaker" means** (ADR-0030): a player in the topology is an unauthenticated claim made on the LAN, as for
every UPnP call the service makes. The rules bound what such a claim can make the service fetch (a speaker-shaped
address on the home subnet, one path prefix, an image), not who made it. The address is checked and then connected to
separately, so a DHCP change in between (a TOCTOU window of milliseconds) could reach the address's new holder with an
art path. That is accepted and documented in ADR-0030.

**The client** (`upnp.ArtFetcher`, used only by `upnp.link`):
- its own `HttpClient`: HTTP/1.1, `Redirect.NEVER`, no proxy (a no-proxy selector), no cookie handler, connect timeout
  1 s;
- a 3xx is no-art and is never followed;
- over `DeadlineExchange` with a **3 s** deadline and a **1 MiB** body cap (`TooLarge` is no-art).

**Content checks:**
- `Content-Type`, parameters ignored, must be `image/jpeg` or `image/png`, or `image/jpg`, which is accepted as an
  alias of JPEG (CloudFront sends it; 2026-12-16, `ImageType.fromClaimedContentType`; the bytes must still be a JPEG, and
  the service always sends `image/jpeg` on). **WebP is not accepted in v1**; 8e.3
  records whether speakers send it, and a later PR may add it with its own dimension parser;
- the bytes must be the same type, and **`ImageType` parses the dimensions** from the header (PNG: the `IHDR` chunk;
  JPEG: walking segments to the first `SOFn` marker). It refuses more than 4,000 px on a side, more than 12
  megapixels (both can bite: 4,000 x 3,001 is over 12 MP), zero dimensions, a truncated header or a segment length that runs past the body;
- the image is **never decoded** server-side;
- a missing header, or a header and bytes that disagree, is no-art. SVG, GIF, HTML and empty bodies are never served.

`ImageType` is `platform-core`'s new `org.gregochr.home.platform.core.media.ImageType`, shared with admin-app's relay
(two users, so it belongs in the platform, PLAN §2). It is Spring-free and PIT-mutated in the `platform-core` shard.

**What the fetch never touches:** no household lock, no command queue, no `DeviceReports`. It does not mark a player
offline: art failing says nothing about commands.

### Layering: the `ArtSource` seam

- **`device.ArtSource`** (a port): `fetch(PlayerId source, ArtPath path, Deadline deadline)` returning a sealed result
  (image bytes and type, refused with a kind, speaker 404, speaker 5xx, timeout, source gone), and
  `address(PlayerId)` answering the player's current address.
- **Implemented in `upnp.link`** (`LinkArtSource`), with `upnp.ArtFetcher`, `SpeakerEndpointPolicy` and the
  `AdvertisedSubnet` seam. It owns every fetch rule (endpoint policy, subnet, tailnet range, own addresses, the
  `rawAuthority` recheck). `FakeSonos` implements `ArtSource` too (scripted results, a gate, arrival counts and the
  maximum concurrency per player), so every art test but `ArtFetcherTest` and `LinkArtSourceTest` runs without HTTP.
- **The `art` package** (`ArtPolicy`, which only picks the source and re-resolves once; `ArtCache`; `ArtService`) uses
  `room` (the snapshot and `ArtIds`) and `device` (the port, `ArtShape`). It holds no address rule.
- **Exact edits to `SonosLayersArchitectureTest`:**
  - `.layer("Art").definedBy(BASE + ".art..")`;
  - `.whereLayer("Art").mayOnlyBeAccessedByLayers("Api", "Config")`;
  - `Room`: `mayOnlyBeAccessedByLayers("Api", "Command", "Config", "Art")`;
  - `Device`: `mayOnlyBeAccessedByLayers("Command", "Room", "Upnp", "Link", "Config", "Art")`;
  - `EVERY_CLASS_IS_IN_A_LAYER` gains `BASE + ".art.."`.

  `Upnp` and `Link` are unchanged, so `art` can reach the speaker only through the port, and the address rules,
  which live in `Link`, cannot be bypassed from `art`.
- **PIT:** `art` falls in the existing `sonos-service-rest` shard (everything outside `upnp`, `command`, `relay` and `device`); `upnp.ArtFetcher` in
  `sonos-service-upnp` and `LinkArtSource` in `sonos-service-link`. No shard changes.

### Cache and concurrency

- **`art.ArtCache`:**
  - keyed by **(source player id, art id)**, so the same reference fetched from another speaker or household is a
    different entry;
  - at most **64 entries** and **16 MiB** of image bytes, least recently used evicted first, until under both bounds;
  - accepted images expire after **10 min**, no-art after **60 s**, timeouts and speaker errors (502) after **10 s**,
    all on the monotonic `Ticker`;
  - offline, busy and source-gone are not cached;
  - one lock guards the map, and no I/O runs under it.
- **Single flight.** Concurrent requests for one key share one fetch.
  - The first request (the leader) fetches on its own request thread. The rest wait on its future, each within the
    leader's deadline.
  - At most **16 requests wait in total across followers and slot waiters** (one admission budget, `WaiterBudget`);
    the 17th, of either kind, answers 503 `busy`. Each permit is given back in a `finally`.
  - A leader that fails or is interrupted completes the future exceptionally, and the followers answer as it did
    (504 for a timeout).
  - A test hook (`ArtCache.followers()`, package-private) reports how many followers are waiting, so tests release the
    gate only after they have joined.
- **Fetch slots:** at most **4** fetches at once, and at most **1 per source player**. A request waits for a slot with
  `tryAcquire`, then answers 503 `busy`. **One deadline covers the whole flight:** it starts when the leader starts
  and is the 3 s fetch deadline; the leader's two slot waits (the per-player slot, then a global one; each at most
  500 ms) and its fetch all spend that one budget, and the followers wait on the same deadline plus a fixed **250 ms
  grace** (`ArtCache.POST_FETCH_GRACE`) for the leader's own bounded work after its fetch ends (checks, copy, caching), so
  a flight about to succeed is never answered 504. So a request thread blocks for at most about **3 s** (3.25 s with the
  grace; not 3.5 s). At most 16 requests wait in total, across every speaker and across followers and slot waiters together. A test hook
  (`ArtService.slotWaiters()`, public for the `api` tests) reports how many requests wait for a slot.
- **A deliberate exception to "no blocking device call on a request thread"** (AGENTS focus 1, which is about
  commands): an art read blocks its request thread for a bounded time, at most four at a time, and takes no lock.
  Commands still answer 202 while every slot is held (tested). This goes into AGENTS.md and ADR-0030.
- **One DEBUG line per fetch:** the outcome kind (accepted, or the refusal kind), the sniffed type, the byte count
  and the elapsed milliseconds from the `Ticker`. Never the URI, path, art id or player id.

### Starter change: problems that do not depend on `Accept` (D27)

- Every problem the starter produces (unknown path 404, 405, the Origin filter's 403, `shutting-down` 503, and the
  `HomeProblemAdvice` path) is written as `application/problem+json` directly, not through content negotiation. So
  `Accept: image/jpeg` gets the problem with its own status, never a 406 or an empty body.
- It lands in 8.0, the first endpoint whose callers send an image `Accept`.

### API and docs

- `openapi.json` regenerated.
- `docs/API.md`:
  - `### GET /v1/favourites/{alias}/art` and `### GET /v1/rooms/{room}/art`, with the answer table, the headers and
    the caching rules (so `ApiDocumentationTest` stays equal);
  - `art` in the rooms' reported table and in the catalogue's favourites;
  - the problem table: `not-found` also covers "no art" (`reason: no-art`); `busy` added; the sentence saying
    `device-error` and `device-timeout` "appear only in outcomes" now excepts the art endpoints.

### 8.0 tests

- **`ImageTypeTest`** (platform-core): each type's signature; truncated signatures; JPEG bytes under a PNG header;
  GIF, SVG, WebP, HTML and empty bodies refused; dimensions read from PNG `IHDR` and from JPEG `SOF0` and `SOF2` after
  an `APPn` segment; 4,000 px passes and 4,001 fails on each side; 12 MP passes and one pixel more fails; zero
  dimensions; a segment length past the end; no `SOFn` at all.
- **`PlatformLayersArchitectureTest`**: `media` added as a layer no other layer may access, and to the "every class in
  a layer" rule.
- **`DidlArtParsingTest`**: fixtures (scrubbed, placeholder) for a favourite with a relative art path, one with an
  external URL, one with none, track metadata with art, and an `&amp;` unescaped once.
- **`ArtShapeTest`**, parameterised. Accepted: `/getaa?s=1&u=x-sonos-http%3a…`;
  `http://192.0.2.10:1400/getaa?s=1`; `HTTP://192.0.2.10:1400/getaa?s=1`. Refused:
  - `//evil.example/x`, `/\x`, a path with CR or LF, 2,049 characters;
  - `/img/x.jpg` (prefix), `/getaa/../reboot`, `/getaa?x/./y`, `/%2e%2e/x`, `/%2E/x`, `/getaa?%2Fx`, `/getaa?%5c`,
    `/getaa?x;y`, `/getaa?x#y`;
  - `http://192.0.2.010:1400/…` (leading zero), `http://192.0.2:1400/…`, `http://192.0.2.10.:1400/…`,
    `http://3221226010:1400/…`, `http://0xc000020a:1400/…`, a hostname;
  - `http://user@192.0.2.10:1400/…`, a fragment, `https://192.0.2.10:1400/…`, `[::1]`, `file:///…`,
    `x-sonos-spotify:…`;
  - an absolute URL whose path fails the path rules.
- **`LinkArtSourceTest`** (`upnp.link`, with a test `SpeakerEndpointPolicy` and a scripted `AdvertisedSubnet`): a
  player inside the subnet is fetched; a port the policy refuses, an address outside the subnet, one in
  `100.64.0.0/10` and one of the host's own addresses are each refused; with **no prefix found**, every fetch is
  refused; the built target's `rawAuthority` equals the player's `getHostAddress():getPort()`.
- **`ArtPolicyTest`** (`art`, against `FakeSonos`): an authority equal to a player's
  `getHostAddress():getPort()` picks that player; the same host on another port, and an absolute URL with no explicit
  port, match nothing and give no-art; a non-player RFC 5737 address gives no-art, **not cached** (a second request
  looks again); a relative favourite picks the lowest hashed online player; a player that has left the topology is
  re-resolved once, and a second "source gone" gives 503.
- **`AdvertisedSubnetTest`**: the prefix is read from the `InterfaceAddress` matching the advertise address; no
  matching interface gives "no prefix".
- **`ArtFetcherTest`**, the only art test with real HTTP, against a fake speaker (JDK `HttpServer` on
  `127.0.0.1:0`):
  - 200 JPEG and PNG;
  - `image/webp`; `text/html`; a header and bytes that disagree; no `Content-Type`; an oversize PNG by dimensions;
  - a body of cap + 1 bytes;
  - a trickled body failing at the deadline;
  - held headers (constructor-param timeouts);
  - a 404 (no-art) and a 500 (5xx);
  - a **302 to a second fake server, which must record zero requests**.
- **`ArtCacheTest`**, on a `ManualTicker`:
  - the entry bound and the byte bound evict LRU; the three TTLs; a wall-clock jump changes nothing;
  - keys differ by source player: the same art id from two players is two fetches;
  - single flight: with the fake gated, the test awaits `followers() == 1`, then releases, and the fake counts one
    fetch;
  - a failed leader gives the follower the same answer: the test awaits `followers() == 1` before failing the
    leader, and asserts the fake counted one fetch;
  - the 17th waiter of either kind gets `busy` while 16 wait in total (6 followers and 10 slot waiters in
    `ArtMixedWaitersTest`), and the counts return to zero.
- **`ArtServiceTest`** (against `FakeSonos`):
  - unknown and gone keys give 404 `unknown-resource`;
  - `If-None-Match` with the current (kept) id gives 304 with zero fetches, even with the coordinator known offline;
  - a coordinator known offline, with the art id kept, gives 503 `device-offline` with zero fetches;
  - an asleep room gives 404 `not-found`, `reason: no-art`;
  - a member gets its coordinator's art, from the coordinator;
  - a relative favourite is fetched from the lowest hashed online player, and from the next when that one is offline;
  - speaker 404 is no-art and cached; 5xx is 502 and a timeout is 504, and each is served from the negative cache
    for 10 s (ticker), then fetched again;
  - **slots:** four held fetches (the fake awaits four arrivals), a fifth for another player answers `busy` after the
    500 ms `tryAcquire` (a short constructor-param wait); a second fetch from the same player waits for that player's
    slot: the test awaits `slotWaiters(player) == 1` before releasing the gate, and asserts the fake's maximum
    concurrency for that player is 1;
  - **art changed during a fetch:** the room's art changes while the fetch is gated; the response carries the
    fetched art's `ETag`, never the new id, and the next request with the new id fetches again;
  - `Accept: image/png` for JPEG art gives 406.
- **`ArtCommandsStillAnswerTest`** (`spring`, in package `org.gregochr.home.sonos.art`): with all four slots held and followers waiting, a `POST` command still
  answers 202.
- **`RoomArtStateTest`**: `art` set from track metadata; a new art id is one `state` event; repeated metadata is none;
  members mirror the coordinator; a reference failing the shape rules gives a null id; two `ArtIds` with different
  keys give different ids for one URI.
- **`ArtControllerTest`** (`spring`):
  - 200 headers: sniffed type, `nosniff`, `ETag`, CORP, the sandbox CSP, and `no-cache` for a room and
    `private, max-age=300` for a favourite;
  - 304 and HEAD, with the same CORP, `nosniff` and CSP;
  - **404, 503 and 504 under `Accept: image/jpeg` are `application/problem+json` with those headers, not 406** (D27);
  - `Accept: application/json` gives 406;
  - an `Origin` gives 403.
- **`ProblemsIgnoreAcceptTest`** (starter): under `Accept: image/jpeg`, an unknown path is 404, a wrong method 405,
  an `Origin` 403, and a request while shutting down 503, each as problem JSON.
- **`ArtLogCaptureTest`**: the DEBUG line has its fields, and no art URI, path, query, art id or player id appears in
  any log line at DEBUG.

**Done:**
- art is served only from known speakers on the home subnet, within every limit above;
- every error is problem JSON under an image `Accept`, and every art response carries CORP, `nosniff` and the
  sandbox CSP;
- no URI appears in any response, event or log;
- every gate is green.

### 8.0 as built

Where the build departs from, or settles, the text above (PR 8.0):

- **`ArtIds` is in `sonos.room`, not `sonos.device`.** `SonosArchitectureTest.THE_SEAM_USES_ONLY_THE_JDK_AND_PLATFORM_CORE`
  forbids `javax.crypto` in `device..`, and the HMAC needs it. `device.ArtRef` and `ArtShape` stay in the seam; the id
  is made in `room` (`ArtIds`, `ArtViews`, `RoomArtView`).
- **`ArtBeans`** is a new `config` class holding the art beans (`advertisedSubnet`, `artSource`, `artService`) and the
  connect-timeout and body-cap constants, so `LinkBeans` and `SonosBeans` stay as they were.
- **`FakeArt`** (`testing`) holds the fake `ArtSource` and its gates; `FakeSonos.art()` returns it. `Gate` is a shared
  test helper.
- **No starter main change was needed for D27.** The starter's problem handling already ignores `Accept`;
  `ProblemsIgnoreAcceptTest` passes against it unmodified and stays as the regression guard.
- **`ArtCommandsStillAnswerTest` is in package `api`**, because `SonosApiTestBase` is package-private.
- **Source gone: retry once, then 503.** A chosen speaker that has left the household is chosen again once; if it is
  still gone the answer is 503 offline ("The speaker the art is on has gone"). It is never cached.
- **Absolute-URL art applies to room art too**, not only to favourites: a room whose track names an absolute art URL is
  fetched from the speaker whose `host:port` is that URL's authority, under the same rules.
- **No internal art ref on `RoomState`.** The ref is parsed in the projector and carried only in the internal
  `RoomArtView`; it is never on `Track` or in any event.
- **`ArtShape` is stricter than "printable ASCII"**: only unreserved characters, sub-delimiters, `:`, `@`, `/`, `?` and
  well-formed `%XX` are allowed, and `%2e`, `%2f` and `%5c` (either case) are refused with dot segments.
- **`ImageType` (platform-core)** was reshaped for the fetcher and for mutation testing: `fromContentType` takes the
  part before `;`; `inspect(body, limits)` reads a PNG IHDR or walks JPEG segments to the first frame marker
  (`C0`-`CF` except `C4`, `C8`, `CC`), skipping markers that carry no length (`01`, `D0`-`D8`) and stopping at `D9`,
  `DA` or a stuffed `00`; a PNG side is read as unsigned and clamped, so one of 2^31 or more is refused by the size check, not wrapped. The 12 MP limit is
  tested through `ImageType.Limits`.
- **`DidlParser.artOf` never fails.** A blank document is answered without parsing; a hostile one (an entity, too deep,
  not XML) names no art, so art can never fail a `LastChange` event or a `GetMediaInfo` read.
- **One flight deadline, one waiter cap.** The deadline is made when a flight starts and handed to the loader, so the
  leader's slot waits, its fetch and every follower share it (about 3 s at worst); the waiters cap counts every
  speaker together.
- **Source gone is re-resolved from a fresh view**, once; a second `gone` is 503 offline. Never cached.
- **Cache policy:** an interrupted fetch is never cached; only a speaker 404 or 410 is no-art (60 s); any other
  4xx or 5xx, or a 2xx that is not 200, is a device error and is cached for the short failure TTL (10 s) like a
  timeout.
- **Accept follows RFC 9110**: the most specific range decides and `q=0` excludes, so `*/*, image/jpeg;q=0` with a
  JPEG is 406. `If-None-Match: *` is 304 when an art id exists.
- **Protective headers by filter.** `ArtHeadersFilter` (config registration, `HIGHEST_PRECEDENCE`, ahead of the
  starter's filters) sets CORP, nosniff and the sandbox CSP on every response under `/v1/rooms/*` and
  `/v1/favourites/*` that is an art path, so the starter's Origin 403 and the framework's 404 and 405 carry them.
- **Advertised subnet** is read once per advertise address (`InterfaceSubnet`, over a reader function so a test can
  script it), not on every fetch; a prefix shorter than /16 logs one WARN for each advertise address, when its prefix is first read. An address no interface has is asked about again only every 10 s.
- **Station art follows its metadata in three states:** an event that leaves `AVTransportURIMetaData` out keeps the art,
  one that sends it empty clears it, and a full read (`GetMediaInfo`, authoritative) with blank metadata clears it.
- **Art headers** are set by `ArtHeadersFilter`, which judges the decoded servlet path (path parameters removed, never the raw
  request URI), and again by `ArtController`, so a path spelled `art;x=1` or `%72ooms` cannot miss them
  (`ArtHeadersOnTheWireTest`, on a real socket).
- **A speaker error (502) is cached for 10 s**, like a timeout; the response bytes are written from the cached read-only
  buffer, not copied per request.
- **Absolute art URLs** no longer test for user info separately: the dotted-quad authority check already refuses it.
- **Art bytes are shared and immutable**: `Served` holds a read-only `ByteBuffer`, so a request makes no copy.
- **A DEBUG refusal line names the kind** (`Refused:subnet`), never the URI.
- **Absolute-URL art for rooms** (as above): a room whose track or station names an absolute `http:` art URL is
  fetched from the speaker that URL's `host:port` names, under the same rules as a favourite's; see ADR-0030.
- **PNG dimensions are read unsigned** (as a long) and a side over the limit is refused as `DIMENSIONS`.
- **The art endpoints' OpenAPI** (200 as `image/jpeg` and `image/png`, format binary, and 304, 404, 406, 502, 503,
  504) is stated by a customizer in `OpenApiDocumentTest`, because springdoc is a test dependency and the running
  service carries no OpenAPI annotations.
- **PIT (final run, 8.0, on the merged tree):** platform-core `media` 99% (130 of 131), sonos `upnp` 95% (556 of 586),
  `upnp.link` 96% (1,564 of 1,626) and the rest of sonos 94% (1,961 of 2,085); the threshold is 85%. What is left on the
  art code is equivalent: `ImageType.skip` (a bound that the caller bounds again), `ArtFetches.tryAcquire`'s interrupt
  branch (`return false` mutated to `return false`), the multi-pattern `switch` in `ArtFetches.fetched` (the compiler's
  type-switch restart index, which the cases share), and the loop guard `eldest.hasNext()` in `ArtCache.keep`, which
  cannot be false while the size or the bytes are over a bound. A blank document in `DidlParser.artOf` is answered
  without parsing; parsing it gives the same answer, so that guard is a pure shortcut. The other survivors are in code
  this PR does not touch (the parsers, `SecureXml`, `SoapArg`, `BrowseParser`, `CatalogueBuilder.build` and `rooms`,
  `StateProjector.favourite`).
- **Starter: filter order.** `OriginRejectingFilter`, `ClientIdFilter`, `BodyLimitFilter` and `EmptyBodyFilter` move
  from `HIGHEST_PRECEDENCE` … `+3` to `HIGHEST_PRECEDENCE + 2` … `+5`, in the same relative order, so a client app's
  own first filter can run before the Origin filter's 403 and Boot's observation filter (`+ 1`) stays ahead of them. Nothing in the services registers a filter at
  `HIGHEST_PRECEDENCE`, apart from Boot's character-encoding filter, which writes no response, so they behave as
  before. A starter test pins the four orders.
- **Starter: quieter successful reads.** `ClientIdFilter` logs a successful (2xx or 304) `GET` or `HEAD` at DEBUG;
  every other request, including every command (all `POST`), stays INFO. A starter log-capture test covers each case.
- **`platform-core`: a new `json` package.** deck-adapter's `events.Fields` (tolerant field getters) and `events.Json`
  (a mapper with `StreamReadConstraints`, unknown properties ignored) move to
  `org.gregochr.home.platform.core.json`, the mapper taking its document length and depth as parameters
  (deck-adapter keeps 1 MiB and 32; admin-app uses 2 MiB and 32). deck-adapter's `DeckLayout.baseUrl` check moves to
  `platform-core`'s `http.BaseUrl`. deck-adapter is moved onto both in the same PR, and its tests pass unchanged apart
  from imports. Duplication found later is extracted the same way, never suppressed.
- **`PlatformLayersArchitectureTest`**: `json` added as a layer no other layer may access, and to the "every class in
  a layer" rule.
- **`ClientRules`**: the overload with extra allowed packages (above). `ClientRulesBiteTest` gains a case: the
  overload accepts a class using the extra package, and still rejects one using `state`, `codec` or `command`.

### Configuration (PLAN §4)

```yaml
admin:
  server-port: 8784                  # bound to 127.0.0.1, always
  sonos-url: http://127.0.0.1:8781
  hue-url: http://127.0.0.1:8782
  deck-url: http://127.0.0.1:8783    # health only; blank hides the deck card
  refresh: 15s                       # Devices and Commands pages; 5s to 60s, or 0s to turn it off
```

- Every key is **optional** with the default shown (PLAN §4: a release adds only optional keys, so a rolled-back image
  still starts).
- **Startup fails** (naming the property, never the URL) when:
  - `sonos-url` or `hue-url` is blank;
  - a non-blank URL fails `BaseUrl` (absolute `http`, no user-info, a path of nothing or `/`, no query or fragment),
    or its host is not an IP literal or `localhost`. Only `deck-url` may be blank, which hides the deck card;
  - `refresh` is neither 0 nor between 5 s and 60 s;
  - `BindCheck` fails.
- The client id is the fixed `admin`, not configuration.

### The service client

- **`ServiceClient`:**
  - one JDK `HttpClient` per service: HTTP/1.1, a named virtual-thread executor, connect timeout 1 s;
  - each read over `DeadlineExchange` with a **2 s** deadline and a **2 MiB** body cap;
  - headers: `X-Client-Id: admin`, `Accept: application/json`; no `Origin`.
- **Results:**
  - a 200 with JSON is parsed by the readers;
  - anything else becomes `Missing(why)`, where `why` is one of `unreachable`, `timeout`, `too-large`, `bad-json` or
    `status <n>`. The page banner names the service and the kind.

  Logs name the service and the kind, never a body.
- **`ServiceSource`** reads what one page needs, from both services in parallel. If one service fails, its sections
  show a banner and the page is still 200.
- **The readers** use `platform-core`'s `json` package: unknown fields are ignored; a missing or wrongly typed field is
  "unknown" for that resource only; the mapper's limits are 2 MiB and depth 32.
- **Never `platform-core`'s `state`, `codec` or `command`** (`ClientRules`): the pacts must test something real.

### The Devices page (`GET /`)

Content, from both `GET /v1/state` responses and the catalogues' display names, under the page consistency rules.

- **Sidebar:** each service's dot from its status resource (`household/home`, `bridge/home`): online, offline, or
  unreachable (the read failed). The deck adapter's dot comes from its health status. Before hue-service's first
  bridge read its catalogue answers 503, which shows as that service's banner.
- **Stats row:**
  - rooms playing (`PLAYING` or `TRANSITIONING`);
  - light groups on (n of m);
  - commands in flight (resources with a `pendingCommandId`);
  - resources offline (`online: false`, not gone).
- **Sonos room card:**
  - name, and `/v1/rooms/<key>`;
  - a status pill: Online, Offline, **Asleep** (`online` and `apiDisabled` false, `members` empty), API disabled, or
    Gone;
  - the track (`artist – title`, or `streamTitle`), source and favourite;
  - a playing indicator, a CSS animation turned off under `prefers-reduced-motion`;
  - volume as a `<meter>`, with "18 → 22" when `desired.volume` differs from `reported`, and "fixed" or "muted"
    where so;
  - the group: "leads bed1" when it is a coordinator with members, "in lounge's group", or "on its own";
  - "pending" when `pendingCommandId` is set, "settling" when `desired` is set and nothing is pending.
- **Hue group card:**
  - name, kind, path and status;
  - on or off;
  - brightness `<meter>` with "60 % → 35 %" from `desired.lighting`;
  - the active scene's name;
  - pending or settling.

  **No colour temperature**: groups don't report it (PLAN §6.1).
- **Not shown** (the mockups had them): a greeting, "not seen for N min", "sent by <client>" on a room, and relative
  ages. Each would need a clock or data the API doesn't give.
- **Art:** 8a shows a lettered tile. 8d adds the image.

### Pacts (first interactions)

- **New consumer `admin-app`**:

  | Provider | Consumer test class (tagged `pact`) | File |
  |---|---|---|
  | sonos-service | `SonosReadsPactTest` | `pacts/admin-app-sonos-service.json` |
  | hue-service | `HueReadsPactTest` | `pacts/admin-app-hue-service.json` |

  One class per file, as in 5c.
- **8a's interactions:** `GET /v1/state` and `GET /v1/catalogue` (names and keys only; 8b adds `pinned` and
  `unresolved`) from each. Type matchers on exactly the fields the readers use, with fixed examples (placeholder
  resources, a sleeping room, a gone zone, pending `desired`). Each consumer test feeds the body through the real
  reader.
- **Providers:** one new class each (`SonosAdminPactTest`, `HueAdminPactTest`, tagged `spring` and `pact`):
  - `@Consumer("admin-app")`, `@PactFolder("${pact.rootDir}")`, no `@IgnoreNoPactsToVerify`;
  - REST through `Spring7MockMvcTestTarget`;
  - provider states register the placeholder resources through each service's existing test seams (5c's routes).
- **Determinism:** two runs in different test orders write byte-identical files. CI's delete-then-check step already
  covers `pacts/*.json`.

### Deploy wiring (the whole release stays one unit, ADR-0023)

- **`compose.yaml`:** an `admin-app` entry with `<<: *service`, the `…home-control-admin-app:set-by-deploy-sh` fallback
  image, no secret and no `depends_on` (it copes with either service down). Comment: binds `127.0.0.1:8784`, needs no
  ufw rule. The header comment ("All three services are here") names all four apps.
- **`scripts/test/compose.test.sh`:** the "exactly the three services" assertion becomes the four; `admin-app` joins
  the per-service loop, plus cases that it has no secret and no `depends_on`.
- **`scripts/deploy.sh`:**
  - `admin-app` is added to the `HC_MODULES` default and `all_modules`, and `port_for admin-app` is `8784`;
  - `scripts/test/deploy.test.sh` gains the case "a release adding admin-app fails health": the rollback removes
    admin-app's container and restores the three others from `release.json`.
- **`scripts/release.sh`:** `all_modules`, the remote default module list, and port `8784` in the probe; the header
  comment's "probes ports 8781-8783" (line 18) becomes 8781-8784; its test updated. **Redeploying a tag from before
  admin-app** cannot use `HC_MODULES`: that tag's own `deploy.sh` has no `port_for admin-app` and its `compose.yaml`
  has no admin-app service. So `--redeploy` finds that the tag's `compose.yaml` has no admin-app service, and the host
  first stops and removes the admin-app container (`docker compose rm -sf admin-app`, against the current files) and
  drops admin-app from `release.json`, says so, and then runs the old tag's deploy with the other three modules; only
  three Publish jobs and three packages are expected. The script's comment, SETUP and `release.test.sh` say and
  prove it.
- **`image.yml`:** `admin-app` with `port: "8784"` in the build-only matrix **and** the publish matrix, in this PR,
  because publish, compose and deploy change together (STEP-5 5d).
- **The new GHCR package is private when first published.** `release.sh` step 5 checks every image is public, so the
  owner makes `home-control-admin-app` public after the first publish and before the first deploy that includes it
  (Owner actions; SETUP).
- **CI:**
  - `ci.yml`: one matrix entry in `mutation-shard`, `{shard: admin-app, module: admin-app, extra: ''}`, and nothing
    else;
  - DEVELOPMENT.md's "PIT shards" table updated, and its **Pacts** paragraph names admin-app as a second consumer
    (its regeneration command, and that it too is built before the providers).

  No `openapi-diff` entry: the app publishes no API.
- **`config.example.yaml`:** the `admin` section as above.
- **`docs/SETUP.md`:**
  - reaching the app: `tailscale serve --bg --https=8443 http://127.0.0.1:8784` (tailnet only; **never
    `tailscale funnel`**), with an ACL limiting it to the owner's devices; or `ssh -L 8784:127.0.0.1:8784 <host>`;
  - the tailnet needs HTTPS certificates enabled for `serve`;
  - adding the MagicDNS name to `home.allowed-hosts` if check 8e.1 shows it arrives as `Host`;
  - that the app has no login, so the tailnet ACL is its access control;
  - that behind `serve` the logged remote address is always `127.0.0.1`;
  - making the GHCR package public, and how redeploying a tag from before admin-app removes the container;
  - 8784 needs no ufw rule.

### 8a as built: deviations (2026-12-11)

- The **400 page** and `view.Links` are deferred to 8c: 8a has no query parameters, so neither has a user yet.
- The deck is optional: `DevicesReads` and `HttpServiceSource` take an `Optional<ServiceClient>` for it, not a
  nullable one, and the Devices page hides the deck card when it is empty.
- The startup test on a second loopback address is dropped (macOS binds only 127.0.0.1 on the loopback interface by default, so the
  test could not run on the owner's Mac).
- `Frame.Nav` paths have no leading slash; the headers' logic lives in `view.SecurityHeaders`.
- **Follow-up (after mute, 2026-12-11), scheduled with 8b:** the Devices card shows muted → unmuted from
  `desired.mute.muted` when it differs from `reported.muted`, which adds a `desired.mute.muted` field to the
  admin-app's pact with each service.

### 8a tests

- `AdminSettingsTest`: each URL rule; a blank `deck-url` passes; a blank `sonos-url` or `hue-url` fails; refresh 0,
  4 s, 5 s, 60 s, 61 s.
- `BindCheckTest`: `127.0.0.1`, a second 127/8 address and `::1` pass; blank, the IPv4 any address, `::`, `192.0.2.10` and a hostname
  fail; `MANAGEMENT_SERVER_PORT=9000` alone fails, and with `management.server.address: 127.0.0.1` passes; the
  bound-address assertion fails for a non-loopback bound address.
- `ServiceClientTest` against `FakeService`: headers sent; each `Missing` kind; held headers; trickled body; cap + 1
  bytes; a 403.
- `StateReaderTest` and `CatalogueReaderTest`: every field read; unknown fields; a wrong type for one resource leaves
  the others; gone; asleep; `desired` families.
- `DevicesPageTest`: stats; every pill; arrows only when `desired` differs; pending versus settling; group text; one
  service missing; the consistency cases.
- `DevicesControllerTest` (`spring`): 200; refresh meta present with 15 s by default and absent at 0;
  `HostileTextTest`.
- `SecurityHeadersTest` (`spring`): every header on a page, the 400 page, a framework 404 and 405, the Origin
  filter's 403 and a static file, each with **exactly one** `Content-Security-Policy` value and one `Cache-Control`
  value.
- `StaticResourcesTest` (`spring`): `/static/admin.css` is 200 `text/css` with `Cache-Control: no-cache`; `/admin.css`, `/application.yaml`,
  `/static/../application.yaml` and `/templates/devices.mustache` are 404.
- `MustacheSetupTest` (`spring`): the view resolver uses the app's compiler; a template with a misspelled variable,
  a misspelled section and a misspelled property name each fails rendering; `{{x}}` cannot read a Spring property;
  request attributes are not exposed.
- `ViewModelRulesTest`: no view record accepts a null component.
- `LoopIsolationTest`: each loop's template renders from its item alone.
- `OnlyGetTest` (`spring`): every handler method is GET; a POST to every page path is 403 with an `Origin` and 405
  without.
- `AdminApplicationTest`: the context loads; it binds loopback; `/actuator/env` is 404.
- Starter: the filter-order test and the DEBUG logging test. deck-adapter: its existing tests, on the moved helpers.
  `platform-core`: `json` and `BaseUrl` tests moved with the code.
- `TemplateRulesTest`, the log-capture test, the ArchUnit tests, the pacts.

**Done:**
- the app deploys and rolls back with the others;
- the Devices page renders both services' state, escapes all text and carries every header;
- both providers verify `admin-app`'s pacts;
- deck-adapter runs on the shared helpers;
- every gate is green.

## 8b: Discovery and keys (`GET /discovery`)

From both catalogues (8.1's `pinned`, and `unresolved`) and Sonos `households[]`.

- **The table.** One row per catalogue entry. Columns: service, kind, name on the device, key in use, hashed id, and
  **how** it is held:
  - **Pinned**: `pinned: true`.
  - **Derived**: from the name; a rename in the app changes it.
  - **Unresolved**: from the catalogue's `unresolved[]`, with the reason in words and what fixes it: `collision`,
    `no-key`, `no-group`, `no-room` and `pin-unmatched`. A reason this app does not know is shown as "unresolved"
    with no fix offered.
- **The YAML to copy:**
  - **Per row:** the one-line pin for that entry, for example `"lounge": "0123456789abcdef"` under its
    `sonos.pins.rooms` or `hue.pins.scenes` path. The key is always double-quoted: `ResourceKey` accepts `on`, `yes`,
    `no`, `true`, `false` and `null`, which Spring's YAML 1.1 reader takes for a boolean or null when unquoted.
  - **Per service:** the whole `pins:` block, already indented to go under `sonos:` or `hue:`, pinning every
    resolved key as it is now (already-pinned entries included) and keeping every `pin-unmatched` pin (marked, so
    replacing the block loses none), with the note "replace the `pins:` block under `sonos:` (or `hue:`) with this
    one; two `pins:` keys stop the service from starting".
  - **A collision or no-key entry** has no key to offer, so its line is a comment:
    `# choose_a_key: "<id>"  # <name>`.
  - **Several households**, or a `household` setting that matches none: the `household:` line of each, to replace the
    `household:` line under `sonos:` (a second one stops the service from starting).
  - Restart the service after editing (the services read `config.yaml` at start).
- **`PinYaml`** builds the text by hand.
  - It emits only keys that pass `ResourceKey.isValid` and ids that pass `DeviceIds.isValid`, double-quoted, and
    drops anything else with a counted note.
  - Device names appear **only in comments**, through an allow-list: letters, digits, space, and `- _ . , ( ) ' &`.
    Everything else is dropped, including every control, format and separator character (`Cc`, `Cf`, `Zl`, `Zp`):
    U+2028 and U+2029 are line breaks to YAML even though `DeviceText` keeps them. The result is cut to 60
    characters; a name with nothing left is shown as `(no printable name)`.
- **What the mockups showed that v1 corrects:**
  - The same key in Sonos and Hue is **not** a conflict: the services never correlate, and identity includes the
    service.
  - There is no "New" label: it would need memory across restarts.
  - There is no Rescan, Unpin, Rename or Remove: read-only.
  - The YAML shape is `<service>.pins.<kind>.<key>: "<id>"`, not name overrides.

### 8b tests and pacts

- `CatalogueReaderTest` additions for `pinned` and `unresolved`.
- `DiscoveryPageTest`: each "how"; every known unresolved reason and an unknown one; mixed services; one service
  missing; `unresolved` taken from the catalogue when the status resource disagrees.
- `PinYamlTest`:
  - the output is read with Spring Boot's YAML loader and `Binder` (never a bare SnakeYAML load), and the bound maps have **exactly** the expected key set and values;
  - invalid keys or ids are refused;
  - a name holding a newline, `\r`, U+0085, U+2028, U+2029, a format character, `#`, `:` and `"` stays inside its
    comment and the parse is unchanged;
  - a name made only of stripped characters;
  - the empty-catalogue case.
- `DiscoveryControllerTest` (`spring`), with `HostileTextTest`.
- **Pact interactions:** the catalogue interactions gain `pinned` and `unresolved` entries.

### 8b as built: deviations (2026-12-12)

- **The four "how" values** are Pinned, Derived, Unresolved and **Unknown**: a catalogue entry whose `pinned` is
  missing (a service from before 8.1) is not claimed to be derived.
- **An unresolved entry has no name.** The API gives `{kind, id, reason, key?}` and nothing else, so the
  `# choose_a_key: "<id>"` comment carries no `# <name>`. A resolved entry's name appears in a trailing comment on its
  line in the per-service block, through the allow-list; the per-row line is the bare `"key": "id"`.
- **Each service's block** is written already indented (`  pins:`, two spaces) to replace the `pins:` block under
  `sonos:` or `hue:`, and lists every kind of that service. A kind with nothing in it has no value (`    rooms:`,
  not `{}`), so a pin typed in under it, or a `# choose_a_key` line filled in, is valid YAML; Spring binds it to an
  empty map. A `pin-unmatched` pin is kept as `"key": "id"  # matched nothing when this page was read`, so replacing
  the block loses none (the bridge may be offline). If its key or id is already pinned above it, it is written as a
  comment saying so. An entry whose key or id fails its check, or repeats one already written for the kind, is left
  out and counted in a note, which says a pin already held for it must be kept by hand. A collision or no-key entry
  is a comment, and replacing the block removes no other pin.
- **Duplicate keys.** Spring Boot's YAML loader refuses a duplicate key, so a second `pins:` or `household:` stops the
  service from starting; the page says that, not that "YAML keeps one" (`PinYamlSpliceTest` shows it).
- **Several households:** when the catalogue lists more than one, or a `household` setting matched none, the page
  shows the `household: "<id>"` line of every household, marking the one followed now, and says to replace the
  `household:` line under `sonos:` (the example config already has one).
- **Reasons.** All six reasons the services emit have words and a fix: the five of the plan and `ambiguous` (kind
  `household`). A `pin-unmatched` household has its own words. Only a reason that is none of these shows as
  "Unresolved" with no fix.
- **Which reasons can hide a pin (Codex P1, checked in both services' code).** The block can write only what the
  catalogue lists. Reason by reason:
  - `no-group` (Hue scene): **hides a pin.** `CatalogueBuilder.scenes()` drops a scene's pin
    (`pinned.values().removeAll(unroutableIds)`) before `KeyResolver` runs, so a pinned scene that lost its group is
    in neither the entries nor `pin-unmatched`. The page cannot see its key.
  - `collision`, `no-key`: no pin is hidden. `KeyResolver` lists only candidates with no pin (a pinned candidate
    always keeps its key); the block writes each as a `# choose_a_key` comment.
  - `pin-unmatched`: no pin is hidden; the block keeps the line (a live line, or a comment when it clashes).
  - `no-room` (`max-volume-per-room` and `default-coordinator`) and household `ambiguous` / `pin-unmatched`: no
    pin is hidden. These name settings (`max-volume-per-room`, `default-coordinator`, `household`), not `pins:`
    entries, so replacing the `pins:` block never removes them; the household lines cover the household.
  - An entry of a kind the page does not pin (or a reason it does not know) is treated like `no-group`: a newer
    service may drop a pin the same way.
  So every unresolved entry that is not a setting and that the block does not write as a live line or a comment
  counts as left out: the intro takes its "except" form and the note names it by kind, id and reason, saying that
  if `config.yaml` pins it, that line is to be kept by hand because the page cannot see its key. Entries with an
  invalid key or id were already counted.
- **The YAML is proved with Spring's own reader** (`YamlPropertySourceLoader` and `Binder`, `SpringYaml` in the
  tests), including keys such as `on` and `yes`, two of them in one kind, and the block spliced into the committed
  `config.example.yaml` with and without a `choose_a_key` line filled in.
- **The page reads what Devices reads** (`ServiceSource.devices()`: both catalogues, and the state and the deck's
  health only for the sidebar's dots). It takes `unresolved` from the catalogues alone. It does not reload itself,
  and it has a Reload link.
- **Layers: no rule changed.** The plan has `PinYaml` check keys and ids with `ResourceKey.isValid` and
  `DeviceIds.isValid`, but `view` may use only `read`, and `read` may use `ResourceKey` and not the naming package. So
  the two checks live in `read.Checks` (`key` delegates to `ResourceKey`; `id` is the same 16 lower-case hex pattern
  written out), the readers apply them once, and `PinYaml` takes them from `read`. `ChecksTest` fails if `Checks.id`
  and `DeviceIds.isValid` ever disagree. `AdminLayersArchitectureTest` is unchanged.
- **SnakeYAML** is not declared in admin-app's pom. Spring Boot brings it in at run time (it reads `application.yaml`),
  and the tests read the generated YAML with Boot's own loader and binder, which use it from there. (An earlier
  version of this PR declared it at runtime scope so that a test could parse with it directly; a test scope would
  have taken it off the runtime path. Nothing names it now, so `dependency:analyze` calls a declaration unused.)
- **`Frame.of`** takes the path of the current page and builds the sidebar from one list of pages in `Frame`.
- **Pact:** one catalogue interaction per provider (a second with the same request cannot be told apart by Pact's mock
  server), with a new provider state each. Sonos checks exact arrays (`rooms`, `favourites`, `households` and all six
  `unresolved` entries, with reasons and kinds as literals); Hue's four lists are type-matched with `pinned` and `id`
  and its five `unresolved` entries are exact, and the Hue provider state itself asserts that a zone is pinned (a zone, not a room: the pins belong to the whole provider class, and the 8c command states address `room_1` by its derived key).
  The states are seeded through the services' own seams: `@DynamicPropertySource` pins and a per-room volume cap,
  `FakeSonos` favourites, household and topology (two rooms named alike, one named `!!!`), and `Fx` renames and a
  removed `group` for Hue. All five known reasons are seeded honestly (`no-room` through a per-room volume cap that
  names no room; `no-group` by a scene that lost its group); none had to be left out.

## 8c: Commands and health (`GET /commands`)

- **Recent commands, one section per service** (Hue, then Sonos). There is **no merge**: each section lists
  `GET /v1/commands?limit=200` (the API's cap) in that service's own order, newest recorded first. Merging would need
  `Instant` ordering across two services' clocks, which `WallClockRules` bans in a client and which a missing
  `finishedAt` would break anyway. `?service=hue` or `?service=sonos` shows one section.
  - Columns: time (the service's `finishedAt` ISO string as given, in UTC, unparsed), client (`clientId`), resource,
    command, status, and the problem's type and reason. There is **no "took"** column: it would need a wall-clock
    owner in the app. A service-side `durationMs` is a post-v1 idea, listed in PLAN, not built.
  - **Filters are links** built by `view.Links`: `?status=` (`succeeded`, `failed`, `merged`, `superseded`,
    `dropped_stale`, `abandoned`), `?client=`, `?resource=`, `?service=`. `client` and `resource` are passed through
    to the API; `status` filters the 200 read, so its label says "in the last 200". Values are validated (status from
    the list, client a `ResourceKey`, resource a `kind/key` path of keys, service `sonos` or `hue`); an invalid one is
    the 400 page, which echoes nothing.
  - "Pending" lists the resources whose state has a `pendingCommandId`, less those already in the outcomes.
- **Detail panel:** `?service=<service>&id=<commandId>` reads `GET /v1/commands/{id}` from that service. The id must
  be a lowercase UUID, and `service` must be given; otherwise it is the 400 page, which never echoes the id. It shows:
  - the status (including `queued` or `running`);
  - `enqueuedAt`, `startedAt` and `finishedAt`, as given;
  - a link to the `intoCommandId` command for a merged or superseded one;
  - the problem's type, title, `detail`, `reason` and `failedStep`;
  - the client.

  A 404 says "not found: outcomes are kept for 10 minutes". The mockups' "queued → merged → running → succeeded"
  timeline is only as rich as these three times: the API keeps no per-step history, and it never shows device calls.
  Commands refused at enqueue leave no outcome (API.md), so "Rejected 503" rows don't exist.
- **Health cards**, informational:
  - each service's `/actuator/health` status, and the read result;
  - Sonos from `household/home`: `online`, `playersFound`, `discovery`, `eventsSilent`, `apiDisabled`, the unresolved
    count;
  - Hue from `bridge/home`: `online`, `tlsFailed`, `keyRejected`, the unresolved count;
  - deck-adapter's health status.

  Subscription renewal times, limiter depth and Companion push timing (in the mockup) aren't in any API and are not
  shown.

### 8c tests and pacts

- `OutcomeReaderTest`: list and single outcome; absent members; an unknown status shown as given.
- `CommandsPageTest`: each section keeps its service's order; `?service=` shows one; each filter; the "in the last
  200" label; the pending de-duplication; detail found, 404 and the `intoCommandId` link.
- `HealthCardsTest`.
- `CommandsControllerTest` (`spring`): invalid filters, an invalid id and an id without `service` give a 400 that
  echoes no value; `HostileTextTest` on `detail`.
- **Pact interactions:** `GET /v1/commands` from each provider (failed with a problem, merged with `intoCommandId`,
  succeeded), and `GET /v1/commands/{id}` (found, and 404).

### 8c as built: deviations (2026-12-12)

- **Pending rows are hidden under a status or client filter** (a pending command has neither a final status nor, in
  the state, a client); a resource filter keeps only that resource's pending row. So that the hiding is never silent,
  the section's note then says "Pending commands are not listed under a status or client filter."
- **The 200 label.** The services filter by `client` and `resource` before they take the limit, so the label reads
  "in the newest 200 listed" (not "last 200 recorded"), and the note says "The service's list was cut at 200." when the
  list reached the cap.
- A `404` on the detail read is the expected answer for an id the service no longer holds (outcomes are kept for 10
  minutes): it is logged at `DEBUG` only and does not count as a failed read (`ServiceClient.getOutcome`).
- The health cards follow the section order: Hue, Sonos, then the deck adapter.
- The **time column is `finishedAt`**, or `-` when an outcome has none. No `Instant` is parsed or ordered, and there
  is no "took" column.
- The service filter reads only the named service's outcomes (the other service's list is `not read`); both
  services' state and health are always read, so the dots and cards stay whole.
- `Frame.of` takes the current page's path, so the sidebar marks Commands as current; the sidebar dot logic moved
  from `DevicesPage` to a shared `view.Dots`.
- The single outcome has no `resource` (API.md: the listing only), so the pact for it does not ask for one; the panel
  still shows a resource if one is present, and a missing one is simply not shown.
- The pacts use `arrayContaining` for the list, so the order and any other outcome in the ledger do not matter. The
  provider states run real commands through each service's own seams (Hue's stub executor held, failed and merged;
  Sonos's `FakeSonos` hold and a failed `SET_VOLUME`), and the single-outcome state returns the id of a command it
  ran (`pathFromProviderState`). Every wait in a provider state is on the id of the command the step sent, so
  an outcome an earlier interaction left in the shared ledger cannot satisfy it. One more interaction sends `client`
  and `resource` to each provider.

## 8d: Favourites and scenes, and art (`GET /catalogue`, `/art/sonos/…`)

- **Favourites** (Sonos catalogue):
  - name, type in words, key, playable or "can't be played";
  - the request to copy: `POST /v1/rooms/{room}/favourites/<alias>`;
  - art when `art` is set.

  There is no Play button or "try it in" room picker: read-only.
- **Scenes** (Hue catalogue), grouped by `group`:
  - name, key, intended `level` as a percentage;
  - "active" when that group's state has `activeScene` equal to the key;
  - the request to copy: `POST /v1/scenes/<key>/recall`.

  There is no Recall button, and no colour swatch (the catalogue has no colour).
- **The art relay** (`ArtRelay`, `ArtController`):
  - **Paths:** `GET /art/sonos/rooms/{room}` and `GET /art/sonos/favourites/{alias}`, with `v=<art id>`; the page
    only links art whose `art` id is set.
  - **Input checks:** `{room}` and `{alias}` must pass `ResourceKey.isValid` and `v` must be 16 hex, or it is 404 with
    no call made.
  - **The call:** to sonos-service with `Accept: image/jpeg, image/png`, a 4 s deadline and a 1 MiB cap. At most 4
    relays at once: a slot is taken with `tryAcquire` (500 ms), else 404.
  - **Checks again:** status 200, an allowed `Content-Type`, and `ImageType` (type and dimensions) on the bytes. This
    is defence in depth, so nothing but an image is ever served from the admin's origin.
  - **Answer:** 200 with the sniffed type, `nosniff`, `Content-Security-Policy: default-src 'none'; sandbox` and
    CORP. The relay **replaces** the page CSP and `Cache-Control` that `SecurityHeadersFilter` set (`setHeader`, never
    `addHeader`), so each appears once. `Cache-Control: private, max-age=86400, immutable` **only when the service's `ETag` equals `"<v>"`**;
    otherwise (the art changed since the page was rendered) `no-store`, so a browser never keeps new bytes under an
    old version.
  - **Failure:** every failure is 404 with an empty body and `no-store`. No service header is relayed. A timeout is
    remembered for 10 s per path and `v` (monotonic `Ticker`), during which the relay answers 404 without a call.
- **Devices** gains the room art image (8a's tile stays as the fallback beneath it).

- **Art ids must never reach logs.** `ClientIdFilter` logs the request path of every request (DEBUG for a successful
  GET or HEAD, INFO otherwise), so an art id in a path would be logged. The art relay must therefore take the id in a
  way that keeps it out of that path logging (for example by logging a fixed route template), and a test must prove
  it.

### 8d tests and pacts

- `CataloguePageTest`.
- `ArtRelayTest` against `FakeService`:
  - 200 for JPEG and PNG, `immutable` when the `ETag` equals `v`;
  - **`ETag` B for `v` = A gives 200 with `no-store`**;
  - `text/html` with a JPEG name; a header and bytes that disagree; an oversize PNG by dimensions; cap + 1; a timeout,
    then a second request within 10 s that makes no call; a 404 and a 503 from the service;
  - an invalid key and an invalid `v` make no call (the fake records zero requests);
  - slots: with four relays held (the fake awaits four arrivals), a fifth answers 404 after the `tryAcquire` wait.
- `ArtControllerTest` (`spring`): headers on 200 and 404, with exactly one `Content-Security-Policy` value and one
  `Cache-Control` value on each.
- **Pact interactions (sonos only):**
  - `GET /v1/favourites/radio_one/art` → 200, matching status, `Content-Type` by regex `image/(jpeg|png)` and an
    `ETag`, body not matched;
  - `GET /v1/favourites/radio_one/art` in the state "has no art" → 404 problem JSON.

  The provider state serves a JPEG made at test time (`ImageIO`, 1×1) from `FakeSonos`'s `ArtSource`; no image is
  committed.

### 8d as built: deviations (2026-12-12)

- **The relay is a servlet, `ArtServlet`, not a Spring MVC `ArtController`.** MVC logs the URL and query at DEBUG and
  TRACE, and the art id is in the query. A servlet at `/art/*` is outside the dispatcher, and the starter's request
  line logs the path and never the query (pinned by a new `ClientIdFilterTest` case). `ArtIdsStayOutOfLogsTest` sends
  every kind of art request with the root logger at TRACE and finds no id in any event (loggers that
  `application.yaml` pins, such as `org.apache.coyote`, stay at INFO, as the app runs); every request is read to the end
  of its socket and a sentinel request's line fences the run. `ArtFailuresStayOutOfLogsTest` does the same for a
  timeout, the memory of it, a body over the cap, no free slot and an exception from the exchange, through a scripted
  relay. `ArtIdsStayOutOfLogsTest` also sends a request through Spring MVC, which does log a query, so the check can fail. Tomcat prints each raw request at TRACE
  (`org.apache.coyote`), so `application.yaml` sets that logger to INFO.
- **Logging that would leak ids is refused or documented.** The app does not start when
  `server.tomcat.accesslog.enabled` is true as Spring reads it (`on`, `yes`, `1` and `true` all count; the listener
  uses `environment.getProperty(name, Boolean.class, false)`) or either system property
  `jdk.httpclient.HttpClient.log` or `jdk.internal.httpclient.debug` is set (`BindCheck.checkLogging`; the messages
  never quote the value). Out of scope: `jdk.httpclient.HttpClient.log` set in `$JAVA_HOME/conf/net.properties`, a
  JDK file that only the operator controls.
  `org.apache.coyote`, `org.apache.catalina` and `org.springframework.web` at DEBUG or lower can log art ids, so their
  levels must not be lowered (docs/SETUP.md).
- **Every relay failure is contained.** `ArtRelay.relay` and `ArtServlet` catch `RuntimeException` (a
  `CancellationException` included) and answer the empty 404 with `no-store`, never a 500 or an error dispatch (which
  logs the query). The only log line is a fixed reason (`busy`, `interrupted`, ...); for an unexpected exception it is
  one WARN line with the exception's class name and never its message or stack (a defect or a misconfiguration, so it
  must not be invisible). An `Error` (not a `RuntimeException`) is deliberately not caught: it still goes to Tomcat's
  500 and error dispatch, and nobody should "fix" that by catching `Throwable`; at the shipped log levels that path
  does not write the query.
- **The timeout memory is keyed by kind and key only**, not by `v`: the outbound call never sends `v`, so a different
  `v` is the same call and is answered from memory. The size is bounded exactly (purge, size check and put happen under
  one lock), and a test proves the lock by holding one thread between the size check and the put (a package-private
  constructor takes the map). `ArtRelay` takes a package-private `Sender` seam so tests script exchanges and the
  memory, expiry and bound tests use no short deadline. The tests that exercise the deadline itself (`ArtRelayTest`)
  still hand a short one to a held or trickling fake, and the slot-wait tests use a 50 ms wait with held gates. The
  trickle test wraps the client so its deadline starts only after the response headers reach the client, which proves
  a body-phase timeout on every run.
- **The Favourites and scenes page does not refresh itself** (decision 3): it has a Reload link like Discovery. A
  favourite that cannot be played still shows its request, next to "can't be played". Room and zone groups with the
  same name are ordered by kind and key. `ArtControllerTest` runs on a real socket (MockMvc cannot reach the
  servlet).
- **The ArchUnit client rule gains `org.gregochr.home.platform.core.media..`** (for `ImageType`, as the module table
  says the client may use); no rule was widened beyond that package.
- `ArtRelay` has a package-private constructor with `memoryMax` so a test can bound the timeout memory at 2; the public
  one uses 256.
- `CatalogueEntry.plain(...)` builds an entry with only key, name, id and pin, for the Discovery code and its tests.
- **Pact:** the 200 interaction has no body (Pact's MockMvc target cannot carry binary bytes back, and its image body
  matcher needs a detector the provider does not carry), so the consumer test drives the relay and reads the status and headers off the
  exchange the relay made. The provider state serves a 1x1 JPEG made with `ImageIO` at test time. The "no art" interaction uses the key
  `quiet_one`, because two interactions with the same request would be answered by the first. The consumer test drives
  both art reads through `ArtRelay` itself (against the mock server, with the real exchange underneath), so the mock
  verifies the request the relay really sends, and reads what the service answered off that exchange. The pacts also
  carry every field the pages read: a favourite's `type`, `playable` and `art`, a room's reported `art`, and a scene's
  `group` and `level`, with the provider states seeded to match.
- The Favourites and scenes page reuses the Devices reads (`devices()`), so it adds no new read.

**Done for 8b–8d:** each screen renders its data with every header and the escaping proven; the pacts verify; every
gate is green.

## 8e: checks with the owner

After the release that carries 8d. Results go into PLAN §10 step 8 in public-safe terms.

1. **Through `tailscale serve`**: which `Host` the app sees (a MagicDNS name needs `home.allowed-hosts`); pages and art
   load; a device not allowed by the ACL can't reach it.
2. **Browsers** (Safari and one other): no `Origin` on same-origin page and image GETs (no 403); the CSP blocks nothing
   the pages need; meta refresh works, and a refresh does not refetch an `immutable` image.
3. **Art on the real speakers**:
   - a queue track (relative `/getaa…`), a radio favourite, an Apple Music favourite and TV or line-in;
   - record which have relative art, which use another path prefix (a candidate for the allow-list, by a later PR),
     and which name a foreign host (those show the tile);
   - record the `Content-Type` values sent (`image/jpg` is accepted as an alias of JPEG since 2026-12-16; if a speaker sends `image/webp`, support is a
     follow-up PR);
   - record typical sizes and dimensions against the 1 MiB and 4,000 px caps, and fetch latency against 3 s;
   - decide whether to refuse an `http(s)` `u=` inside a `/getaa?` path (ADR-0030, accepted risk b): the speaker
     fetches such a URL for us, and the service relays any valid JPEG or PNG it returns.
4. **Memory**: the four containers' RSS against the box's free memory.
5. **A failed admin deploy**: a release whose `admin` section fails a startup check rolls all four back (ADR-0023).

## Gates and delivery

- **Every gate as it stands**, with no threshold, exclusion or suppression change:
  - Checkstyle with its metrics, SpotBugs with FindSecBugs, ArchUnit;
  - JaCoCo 95/90 per class and 90% of changed lines;
  - PIT at 85%;
  - Sonar with **zero open issues**, which covers `admin.css`;
  - `dependency:analyze` with `failOnWarning`;
  - OWASP (the Mustache and jsoup additions included), CodeQL, and the linters (shellcheck for the scripts, actionlint
    for `ci.yml` and `image.yml`, hadolint unchanged).
- **`PublicFilesScanTest`** already scans `pacts/**` and every doc: the new pact files and this plan must pass. The
  templates are under `src/` and hold no names at all.
- **Each PR:** Sonnet in a worktree, from this file and the PLAN sections it names, with a `changelog.d/` entry, the
  stability loops for new HTTP test classes, then one gated `./mvnw clean verify`.
- **Before the PR opens**, Opus reviews the diff read-only, and 8a and 8.0 get a second independent lens. The checks:
  - grep for `any(` and `lenient(`;
  - grep for a logged URI, track text, art id or header value;
  - no rule in `api` or `config`;
  - no template breaks the template rules;
  - for 8.0, every row of the shape, fetch and answer tables has a test.

  Then CI, Codex 👍 on the head commit, zero Sonar issues, and a squash-merge. Nits go to `docs/NITS.md` under step 8.

## Decisions to record

- **ADR-0029, The admin app's pages: server-rendered, no JavaScript, read on request** (confirmed by the owner
  2026-12-11).
  - Mustache (logic-less, so the rules stay in gated Java), with the explicit compiler and no environment access;
  - no script and a CSP without `script-src`;
  - reads at render time instead of following event streams, for the reasons in decision 2: a second follower would
    duplicate deck-adapter's or force an unreviewed extraction of concurrency code; nothing would use the liveness;
    no resident cost; a bounded, quietly logged read load. Revisited when a second stream consumer arrives (D31);
  - meta refresh, 15 s by default;
  - the options weighed: SPA, Thymeleaf, an event-stream mirror, a small hand-written script.
- **ADR-0030, The artwork proxy** (the endpoints made permanent `/v1` API by the owner, 2026-12-11).
  - the one place where a service fetches for a client;
  - **the media sub-resource convention**: a resource's binary media is `GET /v1/{kind}/{key}/<media>`, versioned by
    an opaque id in the resource's state, revalidated with `ETag` and `If-None-Match`, its errors problem JSON
    whatever the `Accept`, and every response carrying CORP, `nosniff` and a sandbox CSP. A later device type (a
    doorbell snapshot) follows it;
  - **"speaker" means an unauthenticated LAN claim**; the rules bound what it can make the service fetch: one path
    prefix, dotted-quad authorities equal to a current player's, the home subnet, no tailnet or own address, no
    redirects or proxy, JPEG and PNG with checked dimensions, never decoded;
  - **the DHCP TOCTOU** between check and connect, accepted;
  - keyed art ids instead of URIs, rotating at restart;
  - the caching rules (room `no-cache`, favourite `max-age=300`, negative caching);
  - a bounded blocking read on the request thread, taking no lock, with per-speaker slots.
- **ADR-0014 amended** (dated note): art responses carry `Cross-Origin-Resource-Policy: same-origin`,
  `X-Content-Type-Options: nosniff` and `Content-Security-Policy: default-src 'none'; sandbox`, so a LAN page cannot
  embed or probe them; art ids are keyed hashes.
- **ADR-0022 amended** (dated note, narrowed, confirmed by the owner 2026-12-11): loopback bind only, enforced by
  `BindCheck`, reached by `tailscale serve` or an SSH tunnel, never Funnel; the app relays art and checks it again.
- **AGENTS.md deliberate decisions:**
  - the admin app is GET-only with no JavaScript (ADR-0029);
  - it reads on request, not from event streams (ADR-0029);
  - loopback only, with `BindCheck` (ADR-0022);
  - the art fetch blocks a request thread, bounded and lock-free (ADR-0030);
  - "no art" is 404 `not-found` with `reason: no-art`; `busy` is 503;
  - art ids and `pinned` are additive; art ids change at restart;
  - the art endpoints' caching and security headers (ADR-0030, ADR-0014);
  - the starter's filters start at `HIGHEST_PRECEDENCE + 2`, leaving the first place to a client's header filter and the second to Boot's observation filter;
  - successful GETs are logged at DEBUG;
  - the Commands page never merges services' outcomes;
  - the controllers sit in `api` for PIT's exclusion, and never throw for bad input.
- **PLAN hardening tail, D31:** extract deck-adapter's stream follower (loop, session, resume, applier) into a
  `platform-client` module when a second stream consumer arrives (the admin app with live updates, or Apple Home).

## Owner decisions (2026-12-11)

Each was asked in plan v1 and confirmed by the owner on 2026-12-11.

1. **No JavaScript in v1.** Pages refresh themselves (Devices and Commands, every 15 s by default), and YAML is copied
   by select-all, with no copy button.
2. **Access:** loopback only, reached through `tailscale serve` (tailnet HTTPS, ACL-limited) or an SSH tunnel, never by
   binding the Tailscale address, and never Funnel.
3. **Art from other hosts** (many radio logos and Apple Music art live on outside servers) is never fetched, so those
   favourites show a lettered tile. Fetching through the speaker's own `/getaa` might cover some; 8e.3 records it, and
   any widening is a later PR. *Amended 2026-12-13: outside art is now fetched, under its own rules (ADR-0032, `docs/STEP-8F.md`).*
4. **One release unit:** a failed admin-app start rolls back all four modules (ADR-0023). **The cost:** a defect in the
   admin app's startup or configuration fails the whole release, so a fix to sonos-service, hue-service or
   deck-adapter waits until the admin app is fixed, or is deployed with `HC_MODULES` leaving the admin app out.
5. **Memory:** a fourth JVM with the same 512 MiB limit as the others, measured in 8e.4.
6. **D9** (generic per-resource GET) moves out of step 8 to the hardening tail, since the admin app doesn't use it.
7. **The two art endpoints are permanent `/v1` API** for any client, with the caching rules of 8.0 ("Headers").

## Owner actions

Steps only the owner can take; they are not decisions.
- **Tailnet:** enable HTTPS certificates for `tailscale serve`, and add an ACL that lets only the owner's devices reach
  the served port. Before check 8e.1.
- **GHCR:** make the new `home-control-admin-app` package public after its first publish and before the first deploy
  that includes it (`release.sh` refuses a private image).

## Risks

- **Mustache's auto-configuration on Boot 4.1** is managed by the BOM but unproven here. `MustacheSetupTest` is the
  stop rule, with Thymeleaf as the fallback.
- **`tailscale serve`'s `Host` header** is unknown until 8e.1. A MagicDNS name needs one line in `home.allowed-hosts`.
- **Speaker art in practice** (header values, sizes, dimensions, path prefixes, how much is relative) is unknown until
  8e.3. The allow-list, the types and the caps may need a follow-up.
- **A browser that sent `Origin` on a same-origin GET** would get 403 from the starter's filter. The spec says it
  doesn't; 8e.2 confirms.

## Nits (into docs/NITS.md when the build PRs land)

None. Every nit raised was either about behaviour or was a one-line correction, and is folded in above (see the review
log).

## Changes in this PR, outside STEP-8.md

- **CLAUDE.md:**
  - the architecture line names `admin-app` as a fourth app and a client, loopback on 8784;
  - the v1 scope line notes the art endpoints (permanent `/v1` API) and the catalogue's `pinned`.
- **PLAN:**
  - **§2:** `admin-app/` and its packages; `platform-core`'s `media` and `json` packages, and `http.BaseUrl`.
  - **§3.5:** 8784 on `127.0.0.1`, reached by `tailscale serve` or an SSH tunnel; no ufw rule.
  - **§4:** the `admin` section.
  - **§5.1:** the two art endpoints, `art` in room state and favourites, `pinned`, `busy`.
  - **§6.1:** `pinned`.
  - **§8:** the `admin-app` consumer and its pact files.
  - **§9:** the fourth module in compose, deploy and release; redeploying a tag from before admin-app.
  - **§10 step 8:** this split and order, the narrowed bind, D9 moved, D27 folded into 8.0, and "needs its own auth"
    corrected to "has no login; the tailnet ACL is its access control" (ADR-0014). The hardening tail gains D31 and,
    as a post-v1 idea, a service-side `durationMs` on outcomes.
- **ADR-0029, ADR-0030**, the ADR-0014 and ADR-0022 notes, and the index rows.
- **AGENTS.md:** the deliberate decisions above.

## Review log

**2026-12-11, plan v1 → v2.** Three independent reviews of v1: design (8 must-fix, 13 should-fix, 3 nits), security
(3 must-fix, 11 should-fix, 3 nits) and codebase fit (6 must-fix, 14 should-fix, 6 nits). The owner then confirmed
every open question, and made the art endpoints permanent API (2026-12-11). Nothing was rejected; where reviews
differed, the planner's decision is what the body says.

| Review | # | Severity | Finding | Where it landed |
|---|---|---|---|---|
| design | 1 | must | relay `immutable` only when `ETag` equals `v` | 8d relay; `ArtRelayTest` |
| design | 2 | must | room art revalidates; 304 without a fetch, before 503 | 8.0 order of checks, Headers |
| design | 3 | must | split no-art, source gone, 5xx | 8.0 answers, source speaker |
| design | 4 | must | catalogue reader and pact into 8a; 8d needs 8a and 8.0 | split table; 8a pacts |
| design | 5 | must | state is truth; Discovery from catalogue; Pending de-dup | page consistency rules |
| design | 6 | must | stable merge of outcomes | decided instead: no merge (8c) |
| design | 7 | must | deterministic seams | `followers()`, arrival counts, art-changed test (8.0, 8d) |
| design | 8 | must | `ArtSource` port, no loopback allowance | 8.0 layering |
| design | 9 | should | ADR-0029 reasons; stream follower later | decision 2; ADR-0029; D31 |
| design | 10 | should | `Accept`-independent problems in the starter | 8.0 starter change |
| design | 11 | should | media sub-resource convention | ADR-0030 |
| design | 12 | should | short negative cache for timeouts | 8.0 cache (10 s); relay |
| design | 13 | should | one DEBUG line per fetch | 8.0 cache; `ArtLogCaptureTest` |
| design | 14 | should | JMustache nulls and loop names | Mustache set-up; 8a tests |
| design | 15 | should | one `StateLock` snapshot; state-time shape only | 8.0 reference; decision 8 |
| design | 16 | should | cache key includes the source | 8.0 cache key |
| design | 17 | should | `no-room` and unknown reasons | 8b table |
| design | 18 | should | "in the last 200", limit 200, detail by id | 8c |
| design | 19 | should | refresh log flood | decision 3 (15 s); 8a starter DEBUG |
| design | 20 | should | `BindCheck` management port, `::1` | decision 4 |
| design | 21 | should | bound on waiters; commands still 202 | 8.0 single flight; `ArtCommandsStillAnswerTest` |
| design | 22 | nit | PLAN §10 "own auth" wording | outside STEP-8 (PLAN §10) |
| design | 23 | nit | API.md `not-found` meaning | 8.0 API and docs |
| design | 24 | nit | no refetch on refresh | 8e.2 |
| design | – | owner | Q4 cost; owner actions; art endpoints permanent | Owner decisions 4 and 7; Owner actions |
| security | 1 | must | CORP and sandbox CSP on every art response | 8.0 Headers; ADR-0014 |
| security | 2 | must | `BindCheck` literal, management port, bound address | decision 4; `BindCheckTest` |
| security | 3 | must | `PinYaml` comment allow-list | 8b `PinYaml`; `PinYamlTest` |
| security | 4 | should | relay `immutable` (as design 1) | 8d relay |
| security | 5 | should | path allow-list and refusals | 8.0 shape rules (`/getaa?` only) |
| security | 6 | should | absolute URL parse spec | 8.0 shape rules; `ArtShapeTest` |
| security | 7 | should | dimensions; no WebP; never decode | 8.0 content checks; `ImageTypeTest` |
| security | 8 | should | cache key by source | 8.0 cache key; source speaker |
| security | 9 | should | subnet, tailnet and own addresses; "speaker" claim | 8.0 fetch rules; ADR-0030 |
| security | 10 | should | `tryAcquire`, bounded followers, per-source slots, negative cache | 8.0 cache; 8d relay |
| security | 11 | should | explicit Mustache compiler and servlet flags | Mustache set-up; `MustacheSetupTest` |
| security | 12 | should | quoted attributes, `/` prefix, `URLEncoder`, `?id=` | template rules; 8c detail |
| security | 13 | should | static locations and pattern | Static resources; `StaticResourcesTest` |
| security | 14 | should | keyed art id | decision 8 |
| security | 15 | nit | forward headers, `Tailscale-User-*`, remote address | decision 4; SETUP |
| security | 16 | nit | dead 4 MiB rule | removed (1 MiB cap) |
| security | 17 | nit | document the TOCTOU | 8.0 "what a speaker means"; ADR-0030 |
| codebase | 1 | must | starter turns static mappings off | Static resources |
| codebase | 2 | must | Origin 403 bypasses later header filters | 8a starter filter order; decision 6 |
| codebase | 3 | must | `ClientRules` forbids Mustache | `ClientRules` overload (8a) |
| codebase | 4 | must | `WallClockRules` ban the `OutcomeTimes` owner | owner dropped; no "took", no time zone (8c) |
| codebase | 5 | must | sonos layering for `art` | 8.0 layering, exact edits |
| codebase | 6 | must | `FakeSonos` implements the seam | 8.0 layering; tests |
| codebase | 7 | should | `media` in `PlatformLayersArchitectureTest` | 8.0 tests; `json` in 8a |
| codebase | 8 | should | art URI never on `Track`; files | 8.0 reference |
| codebase | 9 | should | no literal 1400 | 8.0 fetch rules |
| codebase | 10 | should | `pinned` in `KeyResolver` | 8.1 |
| codebase | 11 | should | 8.0 and 8.1 conflict | 8.1 first, then 8.0 |
| codebase | 12 | should | errors in page controllers | Errors in page controllers |
| codebase | 13 | should | explicit compiler, no nulls | Mustache set-up |
| codebase | 14 | should | BOM manages Mustache; jsoup version | decision 1 (stop rule softened); dependencies |
| codebase | 15 | should | declared dependencies, pom copies, CI matrix | Module layout; 8a CI |
| codebase | 16 | should | `compose.test.sh` asserts three | 8a deploy wiring |
| codebase | 17 | should | GHCR private; `HC_MODULES`; comments | 8a deploy wiring; Owner actions |
| codebase | 18 | should | extract deck-adapter helpers | 8a `json` package, `http.BaseUrl` |
| codebase | 19 | should | host-check banner is dead | removed; dropped from 8a |
| codebase | 20 | should | request log per refresh | 8a starter DEBUG; decision 3 |
| codebase | 21 | nit | `{alias}` for favourites | 8.0 endpoints; 8d |
| codebase | 22 | nit | all statuses; `clientId` and `client` | 8c filters and columns |
| codebase | 23 | nit | allowed type not in `Accept` | 8.0 answers (406) |
| codebase | 24 | nit | blank address (as security 2) | decision 4 |
| codebase | 25 | nit | DEVELOPMENT pacts paragraph | 8a CI |
| codebase | 26 | nit | no inline SVG | template rules |

**Second pass (refuter), 2026-12-11.** A refutation of v2 against the code; every correction folded in.

| # | Severity | Correction | Where it landed |
|---|---|---|---|
| 1 | must | the fetch rules belong in `upnp.link`, not `art`; `ArtPolicy` only picks the source and re-resolves once | 8.0 choosing the source, fetch rules, layering; `LinkArtSourceTest` and `ArtPolicyTest` split |
| 2 | must | the `ClientRules` overload's packages, and a bite test | Module layout (ArchUnit); 8a changes outside the module |
| 3 | should | `busy` as `ProblemType.BUSY` in `platform-core`, `Retry-After: 5` set by the controller | 8.0 answers |
| 4 | should | an offline coordinator keeps its art id (503); an asleep room has none (no-art) | 8.0 reference; `ArtServiceTest` |
| 5 | should | `InetSocketAddress` compared as `getHostAddress():getPort()`; no explicit port is no-art | 8.0 choosing the source; `ArtPolicyTest` |
| 6 | should | the subnet prefix from the matching `InterfaceAddress`, behind a seam; none found refuses every fetch | 8.0 fetch rules; `LinkArtSourceTest`, `AdvertisedSubnetTest` |
| 7 | should | deterministic seams: `slotWaiters`, the failed-leader await, the test's package | 8.0 cache; `ArtCacheTest`, `ArtServiceTest`, `ArtCommandsStillAnswerTest` |
| 8 | should | the relay replaces the page CSP and `Cache-Control`; one value each; static `no-cache` | 8d relay; Static resources; `SecurityHeadersTest`, `ArtControllerTest`, `StaticResourcesTest` |
| 9 | should | only `deck-url` may be blank | 8a configuration; `AdminSettingsTest` |
| 10 | should | an authority matching no player is no-art, not cached | 8.0 answers, source speaker, choosing the source |
| 11 | nit | "two to seven" GETs, "about 20 a minute" | decisions 2 and 3 |
| 12 | nit | Boot's character-encoding filter | 8a starter filter order |
| 13 | – | the CLAUDE.md scope bullet names both `pinned` and the art endpoints | unchanged here; made by the companion change |
| 14 | nit | the host-check row's wording | review log |
