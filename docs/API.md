# home-control API

This is the reference for anything that talks to the home-control device services: CineLight, liminal, the admin
app, a future Apple Home bridge, or a `curl` in a terminal. It is written for callers, not for the Stream Deck in
particular. It covers three services, `sonos-service`, `hue-service` and `music-service`, which share one shape.

The committed `sonos-service/openapi.json`, `hue-service/openapi.json` and `music-service/openapi.json` list every
endpoint and are checked against this file by a test (`ApiDocumentationTest` in each service). Every request body and every resource kind's
`reported` and `desired` state is typed there; this file adds the rules a schema cannot say. The design behind it is in [PLAN.md](PLAN.md); where the two ever differ,
the running code is right and this file follows it.

All examples use made-up names (`lounge`, `bed1`, `guest_room`, the favourite `radio_one`, the scene
`lounge_relax`) and the loopback address. Substitute your own keys, which you read from `GET /v1/catalogue`.

## Overview

**Where the services are.** `sonos-service` listens on port 8781 and `hue-service` on port 8782, on the home
server. There is one instance per household or bridge. `music-service` (port 8785) holds the owner's list of things
to play; it is not yet deployed (step 12.3b.2), and no firewall rule opens it until a client off the box needs one.
Another process, `deck-adapter` (port 8783, loopback only),
belongs to the Stream Deck and is not part of this API.

**Trust.** There is no authentication. The network is the boundary: the services are reachable only from the home
LAN and the owner's Tailscale network, enforced by the host firewall. Anyone who can reach port 8781 or 8782 can send
every command.

**What a caller sends.**

| What | Rule |
|---|---|
| `X-Client-Id` | A short label for your app, such as `cinelight`. It is optional on every request except `GET /v1/events`, where a valid one is required (400 `invalid-request` without it). It must be shaped like a resource key (below). A missing header is logged as `unknown`, and a malformed one as `invalid`. It is a label for logs and for picking out your own commands in the outcome list. It is **not** authentication: any caller can send any value. |
| `Content-Type` | `application/json` when you send a body to an endpoint that takes one. Another type there is 415 `unsupported-media-type`. An endpoint that takes no body (play, pause, playpause, next, previous, volume up and down, mute, unmute, mute/toggle, ungroup, group/toggle, and Hue snapshot) ignores any body and its `Content-Type`. |
| Body | Commands that take an optional body also accept no body at all, or `{}`. A body whose `Content-Length` is 0 counts as no body whatever its `Content-Type`, so it is never 415. A required body that is missing is 400. Unknown fields are ignored (the one exception: `shuffle` on a favourite or stream play is 400). On an endpoint that takes a body, one that is not valid JSON, or not a JSON object, is 400 `invalid-request`. |
| Size | At most 16 KB (16,384 bytes). More is 413 `payload-too-large`. |
| `Origin` | Must be absent. Any request with an `Origin` header, including `Origin: null`, is 403 `forbidden-origin`. No caller is a browser, and this stops web pages from sending commands. There is no CORS, ever. |
| `Host` | Must be an IP address, `localhost`, or a name on the service's `home.allowed-hosts` list (for example a Tailscale name). Any other `Host` is 403 `forbidden-origin`. The port is ignored. This stops DNS-rebinding pages from reading state. |

`/actuator/health` and its two probes are exempt from the `Origin` and `Host` checks (see Operations).

The service answers `Accept: application/json` (or none) with JSON. Errors are always `application/problem+json`.

## The shared shape

Both services, and every device service to come, follow the same rules.

### Resources and keys

A device is a **resource** at `/v1/{kind}/{key}`: `rooms/lounge` in Sonos, `rooms/lounge` and `zones/guest_room` in
Hue, plus one status resource per service: `household/home` (Sonos), `bridge/home` (Hue) and `library/home` (music). `rooms/lounge` in Sonos
and in Hue are unrelated resources: the services never correlate names, and a client that combines them keeps its own
mapping. Where a resource needs a name across services it is `{service}:{kind}/{key}`, such as `hue:rooms/lounge`.

A **key** is a lowercase letter followed by up to 31 lowercase letters, digits or underscores (`[a-z][a-z0-9_]{0,31}`).
Keys of devices are derived from the device's own name (a room called "Guest Room" becomes `guest_room`; music's entry
keys are the ones the owner writes in the list) unless the owner pinned
a key in the service's configuration. A key that follows a name changes when the device is renamed, so a client that
must survive renames either uses a pinned key or watches `catalogue-changed` events (below). Hue scenes are keyed
`<group>_<scene>`, for example `lounge_relax` for the scene "Relax" in the room "Lounge".

Every resource's `reported` state has an opaque `id`: 16 lowercase hex characters, derived from a SHA-256 of the
device's own id (with a per-service prefix; for example `0123456789abcdef`). Raw device ids, IP addresses, stream or media URIs and tokens never
appear in any response or event. The `id` lets a client tell a renamed device from a different one.

Time stamps are ISO-8601 UTC with milliseconds, such as `2026-12-11T09:30:00.000Z`.

### `GET /v1/state`

Returns every resource's state at once, in the shape the `state` events carry:

```json
{
  "service": "sonos",
  "resources": {
    "household/home": { "reported": { "...": "..." }, "desired": null, "pendingCommandId": null, "ramp": null },
    "rooms/lounge": { "reported": { "...": "..." }, "desired": { "volume": { "volume": 30 } },
                      "pendingCommandId": "00000000-0000-4000-8000-000000000001", "ramp": null }
  }
}
```

A resource's state has four members, and all four are always present:

| Member | Meaning |
|---|---|
| `reported` | What the device last said. It is the truth. Its fields are listed per service below. A member with no value is `null` or left out; read the two alike. |
| `desired` | The service's optimistic intent: what the commands still queued or running (and the ones that just succeeded) are going to make the state. It is `null` when there is none, otherwise an object with one entry per command family (`{"volume":{"volume":30}}`). Each family's value uses the same field names as `reported`. |
| `pendingCommandId` | The newest queued or running command on this resource, or `null`. |
| `ramp` | The ramp running or waiting on this resource, or `null` when there is none (it is always `null` until a service offers ramps). It is never left out. Its members are listed below. A ramp never shows in `pendingCommandId` or `desired`: `reported` shows the device gliding. |

`desired` is for responsive displays: show it ahead of `reported` while it is present, then fall back. It can be
present while `pendingCommandId` is `null`, because a succeeded command's result stays in `desired` until the device
reports the same value, or 3 seconds pass, or a later dependent command succeeds (see "What clients must know"). Sonos volume and Hue
lighting settle like this; a Sonos `grouping` value is cleared as soon as its command succeeds. A Hue brightness step
is the exception unless it turns the group on: it starts no new window (see its endpoint).

**The `ramp` member.** A ramp is one value moving along a curve between two times. Every member is always present,
and is `null` where it does not apply:

| Member | Meaning |
|---|---|
| `commandId` | The ramp command's id. Its outcome arrives as a `command` event when the ramp ends. |
| `rampKey` | The client's idempotency key, 1 to 64 characters of `A-Z a-z 0-9 . _ -`. |
| `curve` | `cubic`, `linear`, `logarithmic` or `wake`. |
| `from`, `to` | The start and end value, as plain JSON numbers (never `6E+1`), from 0 to 100. `from` is the **resolved** start, never "the current value". A Hue ramp is a brightness percentage with two decimals in both (`60.00`, `0.00`), a Sonos ramp a whole volume level in both (`40`, `0`): each service writes one scale, so a client can compare values as written. |
| `mirekFrom`, `mirekTo` | The resolved start and the end colour temperature (153 to 500), both or neither; `null` when the ramp does not move it, and always `null` for Sonos. |
| `durationMs` | The length of the curve in milliseconds. |
| `startAt`, `endAt` | When the curve starts and ends, as UTC timestamps to the millisecond (`2026-12-14T22:00:00.000Z`), the same format as `ts`. `endAt` is never before `startAt`. |
| `thenOff` | `true` when the lights go off (Hue) or the room is paused (Sonos) at the end. |
| `state` | `scheduled` (before `startAt`), `running`, or `ending` (the end point has been taken). A client must tolerate values it does not know. |
| `failures` | How many points in a row have failed; a point that lands resets it to 0. A client can say "the fade is struggling" when it is above 0. |
| `lastProblem` | The last failed point's problem as `{"type":"urn:home-control:problem:device-timeout","failedStep":"ramp/end"}` (`failedStep` is `null` where the problem names none), or `null`. It carries no detail and no device value. |

After a ramp is rebased, `from`, `startAt` and `durationMs` describe the rebased curve, so posting the member as it
stands resumes it exactly.

Three members of `reported` mean the same in every service, so a client needs no per-service rule for them:

- **`online`**: `true` when commands to this resource's own device can work. Each service folds every reason a
  command would be refused into it (Sonos: the speaker answers and does not refuse the service; Hue: the event
  stream has caught up, a catalogue exists, the bridge's identity checked out and it accepts the app key). The
  specific flags (`apiDisabled`, `tlsFailed`, `keyRejected`) stay beside it for diagnosis. `online: true` is not a
  promise about every command: a Sonos transport command also needs the group's coordinator, and a play that names
  `members` needs them too, so such a command can still get 503 for another resource.
- **`gone`**: present and `true` only when the device has left (a Sonos player left the household, a Hue room was
  deleted). The state is then exactly `{"id":"…","online":false,"gone":true}`, commands to it get 404, and it stays in
  state until the service restarts. It returns to a normal state if the device comes back. A live state has no
  `gone` member.
- **`unknown`** (`household/home`, `bridge/home`, Sonos rooms, Hue rooms and zones, music entries): the names of the
  members the service **does not know** (not read yet, or it cannot tell which), sorted, and left out when it knows them all. A member named there is not stood by, `online` included: it
  shows what it would without `unknown`, which is the last value heard or a placeholder. A member is known only while
  its source is heard without a break, so losing a speaker's events or the bridge's stream names members that were
  known. **Every other member is the service's word: null or missing means there is none.** A client that
  shows what is so now may ignore it; one that records or compares must not take a named member as a change. See
  [ADR-0045](adr/0045-a-service-says-what-it-does-not-know.md).

The status resource is always `<kind>/home`, with kind `household` (Sonos), `bridge` (Hue) or `library` (music). `home` is not a
reserved key: a room called "Home" is `rooms/home`, beside the status resource. Identify the status resource by its
kind as well as its key.

### `GET /v1/catalogue`

Lists what the service has discovered, with keys, hashed ids and display names, so a client never hard-codes a name.
It is served from a cache, so reading it never causes traffic to a speaker or the bridge. When discovery adds,
removes or renames a room, zone, scene or favourite (Sonos sends it on any difference in the catalogue), the service
sends a `catalogue-changed` occurrence on its event stream, and a client then reads the catalogue again. The body differs per service and is described in each
service's section below.

### Problems (errors)

Every error is an [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem, with
`Content-Type: application/problem+json`:

```json
{
  "type": "urn:home-control:problem:queue-full",
  "title": "Queue full",
  "status": 429,
  "detail": "Too many commands are waiting for rooms/lounge"
}
```

`type` is always `urn:home-control:problem:<slug>`. It is a stable name that resolves nowhere, which RFC 9457
allows. Match on `type` (or the slug), not on `title` or `detail`, which are for people. `detail` never carries a
stack trace or an exception message. A problem may carry extra string members:

| Extension | Meaning |
|---|---|
| `reason` | A machine-readable cause inside the type, such as `self-join`, `no-snapshot`, `fixed-volume` or `no-art`. |
| `failedStep` | Which step of a multi-step command failed. Sonos: `volume/<room>`, `regroup`, `member`, `browse`, `play`, `lock`, or a device step such as `set-volume` or `set-uri`. Hue: `light/<key>`, `limiter`. |
| `invalidMembers` | In a 400 for a play: the unknown room keys, sorted and comma-separated (a malformed key shows as `<invalid>`). |

Clients ignore members they do not know. New problem types and extensions may be added inside `/v1`.

| Slug | Status | When | `Retry-After` |
|---|---|---|---|
| `invalid-request` | 400 | The request breaks a rule: a body field of the wrong type or range, an unknown `to` room, no `X-Client-Id` on the event stream or on music-service's search, a `limit` under 1. | |
| `forbidden-origin` | 403 | The request has an `Origin` header, or a `Host` that is not allowed. | |
| `unknown-resource` | 404 | The room, zone, scene or favourite key is unknown, not resolved, or the device has gone. | |
| `not-found` | 404 | An unknown path, or a command id that is unknown, malformed or expired. On the art endpoints, `reason: no-art`: the room or favourite has no art, or none that the service will fetch. | |
| `method-not-allowed` | 405 | The path exists but not for this method. The response has an `Allow` header. | |
| `not-acceptable` | 406 | The `Accept` header names nothing the endpoint can send. | |
| `conflict` | 409 | The request alone shows a conflict (a room joining its own group), or, as a **failed outcome**, the device cannot do it now (a fixed-volume speaker, `next` on radio, a restore with no snapshot). `reason` says which. | |
| `stale` | 409 | A command that waited too long and was dropped. Returned only to a caller using `Prefer: wait`. | |
| `payload-too-large` | 413 | The body is over 16 KB. | |
| `unsupported-media-type` | 415 | A body with a `Content-Type` other than `application/json`. | |
| `queue-full` | 429 | The resource already has 16 commands waiting. | 1 |
| `internal` | 500 | A bug in the service. Nothing else is said about it. | |
| `device-error` | 502 | The device answered with a fault the service cannot map to anything better. | |
| `device-offline` | 503 | The device is known to be offline, or the service has not found it yet. | 5 |
| `api-disabled` | 503 | The device refuses the service (Sonos: UPnP is off or needs a sign-in; check the Sonos app's connection security). | 5 |
| `rate-limited` | 503 | The Hue bridge kept answering that it is rate limited. | 1 |
| `shutting-down` | 503 | The service is stopping and takes no new commands or streams, or a command that was running when it stopped may or may not have been applied. | 5 |
| `busy` | 503 | The service is already fetching as much art as it allows (see the art endpoints), or music-service's search did not get its turn to ask Apple in time. | 5 |
| `source-unavailable` | 503 | An outside source gave no usable answer, or is not set up (music-service's search). | 5 |
| `subscriber-limit` | 503 | Too many event streams are open (see Events). | 5 |
| `device-timeout` | 504 | The device did not answer in time. | |

`Retry-After` is in seconds and is sent on every 429 and 503; the table shows the value each type gets.

Problems reach a caller in two ways. A request that is **rejected at enqueue** answers with the problem as the
response (status 400, 403, 404, 413, 415, 429 or 503, and 409 only where the request alone shows the conflict). A
command that was accepted and later **fails** has the problem in its outcome (`GET /v1/commands/{id}`, a `command`
event, or the response to a `Prefer: wait`). Everything the device decides is an outcome, never a synchronous
answer: `device-error`, `device-timeout`, a device `conflict` and `rate-limited` appear only in outcomes, except on the
art endpoints, which answer `device-error` (502) and `device-timeout` (504) directly because they fetch while the
request waits. A 503 at
enqueue is a fast, best-effort refusal for a device already known to be offline; the outcome is authoritative.

## Commands

A command asks a device to do something. The service checks the request, queues it and answers at once; the work
happens afterwards.

### The answer: 202

```
HTTP/1.1 202 Accepted
Location: /v1/commands/00000000-0000-4000-8000-000000000001
Content-Type: application/json

{"commandId":"00000000-0000-4000-8000-000000000001","status":"queued"}
```

`status` is the command's real state at that moment, usually `queued`. If enqueueing already settled the command
the answer says so: a pair of Hue toggles that cancel out is `succeeded` with `"noop":true` (Sonos mute toggles never cancel). A command id is a
lowercase UUID.

### Command statuses

| Status | Meaning |
|---|---|
| `queued` | Waiting in its resource's queue. |
| `running` | Being carried out now. |
| `succeeded` | The device did what was asked. A clamped volume still succeeds; `reported` shows the truth. |
| `failed` | It failed; the outcome carries a `problem`. |
| `dropped_stale` | The command was dropped without being applied: a relative command (play, `playpause`, next, previous, volume up or down, mute/toggle, favourite, stream, item, Hue brightness up or down) that did not start within 5 seconds (so a recovered speaker does not replay a burst of old button presses); a Sonos `pause` that did not start within 30 seconds; a volume set (`set-volume` or `group-volume`) overtaken by a newer volume write to the same room; or any command still queued when the service stopped. |
| `superseded` | A later command of the same family for the same resource replaced it before it ran. Also a Sonos `pause` that waited over 5 seconds and was followed by a `play`, `playpause`, favourite, stream or item for its group (see `POST /v1/rooms/{room}/pause`). `intoCommandId` names the later one. |
| `merged` | It was folded into an adjacent command (volume steps merge into one, and so do Hue brightness steps the same way). `intoCommandId` names the survivor. |
| `cancelled` | A long-running command (a ramp) was stopped before its end. `cancelReason` says why, and `byCommandId` names the command that did it, where one did. Being cancelled is an answer, not a failure of the request. |
| `abandoned` | It was running when the service shut down, so it may or may not have been applied. |

A client must tolerate statuses it does not know; more may be added. `superseded` and `merged` point, through
`intoCommandId`, at the command that carries the effect. `cancelled` points, through `byCommandId`, at the command
that stopped it, beside `intoCommandId` and in the same way: one names the command that carries on, the other the
command that cut short.

`cancelReason` is one of:

| `cancelReason` | Meaning |
|---|---|
| `replaced` | A newer ramp on the same resource (or an overlapping Hue group) took its place. |
| `deleted` | The client deleted it. |
| `overridden` | A later command of the same family on the resource, or on an overlapping one, overrode it. |
| `all-off` | An all-off swept it away. |
| `external-change` | The device was changed from outside the service. |
| `paused` | The room's playback was paused. |
| `device-offline` | The device stayed offline until the ramp's end had passed. |
| `resource-gone` | The resource left. |

A client must tolerate reasons it does not know. A problem's own `reason` extension is something else, which is why
this member is `cancelReason`.

The body of an outcome (the same shape in `GET /v1/commands/{id}`, in each item of `GET /v1/commands` and in the
`data` of a `command` event) is:

| Field | Meaning |
|---|---|
| `commandId` | The command's id. |
| `command` | The command's name: `play`, `pause`, `playpause`, `next`, `previous`, `volume-up`, `volume-down`, `set-volume`, `group-volume`, `mute`, `unmute`, `mute-toggle`, `group`, `ungroup`, `group-toggle`, `favourite`, `stream`, `item`, `reload` (Sonos; queued by the service itself); `on`, `off`, `toggle`, `brightness-up`, `brightness-down`, `light`, `recall`, `all-off`, `snapshot`, `restore` (Hue). |
| `status` | One of the statuses above. |
| `intoCommandId` | For `superseded` and `merged`. |
| `cancelReason` | For `cancelled`: why, from the list above. Present exactly when `status` is `cancelled`. |
| `byCommandId` | For `cancelled`, where another command caused it: that command's id. Left out when none did (a delete, a device going offline). |
| `noop` | `true` when a pair of commands cancelled out, a Sonos volume step found the room already at its cap or at 0, or a Hue brightness down found the group off. |
| `problem` | The problem, for `failed`. |
| `clientId` | The caller's `X-Client-Id` label, so a client can pick out its own commands. |
| `enqueuedAt`, `startedAt`, `finishedAt` | When it was accepted, started and ended. |
| `finalStatus` | Only in a `Prefer: wait` answer for a superseded command: the survivor's final status. |
| `resource` | Only in the listing: the resource path, such as `rooms/lounge`. |

Absent members are left out of the JSON.

### Waiting: `Prefer: wait=N`

A command, and `GET /v1/commands/{id}`, honour the standard `Prefer: wait=N` header (N whole seconds, at most 10;
more is cut to 10, and 0 means no wait). The request is held until the command reaches its final outcome:

| Final status | Answer |
|---|---|
| `succeeded` | 200 with the outcome and `Preference-Applied: wait`. |
| `failed` | The problem's own status, with the problem as the body and `Preference-Applied: wait`. |
| `dropped_stale` | 409 `stale`. |
| `abandoned` | 503 `shutting-down`. |
| `merged` | The survivor's outcome, with the survivor's `commandId`: the command was folded into another, so the wait follows it. |
| `cancelled` | 200 with the command's own outcome (`status` `cancelled`, `cancelReason`, `byCommandId`) and `Preference-Applied: wait`. Being cancelled is not a failure of the request. |
| `superseded` | 200 with the superseded command's own `status` (`superseded`), `intoCommandId` and the survivor's `finalStatus`. "Your change was replaced" is not a success of this command. |
| a ramp has started (a ramp endpoint only, from step 9c) | 202 with `status: running`, `Location` and `Preference-Applied: wait`, as soon as the ramp is installed. It never waits for the fade; if the ramp ends first, the row for its final status applies. |
| N seconds pass first | The normal 202, **without** `Preference-Applied`. |

Use it where you need to know the result (CineLight, liminal). Do not use it for a button that does not care.

### `GET /v1/commands/{id}`

Returns where a command is. A queued or running command has status `queued` or `running`; a finished one has its
outcome. Outcomes are kept for 10 minutes, up to 1,000 of them. An unknown, expired or malformed id, and any id from
before a service restart, is 404 `not-found`.

### `GET /v1/commands`

Lists recent final outcomes, newest first, for administration and debugging. It is never a source of state: follow
`state` events for that. Query parameters, all optional:

| Parameter | Meaning |
|---|---|
| `resource` | Only commands on this resource path, such as `rooms/lounge`. |
| `client` | Only commands from this `X-Client-Id`. |
| `limit` | How many to return: 50 by default, at most 200 (a larger value is cut to 200). Under 1, or not a number, is 400 `invalid-request`. |

The body is `{"commands":[ … ]}`, each item an outcome with `resource` set.

### Queues and their bounds

- Every resource has its own queue, worked by one thread, so commands for one resource run **in order**. Commands
  for different resources may run at the same time.
- A queue holds **16** commands, counted after merging; the running command is not counted. A command that would be
  the 17th is rejected: 429 `queue-full` with `Retry-After: 1`. A rejected command leaves no outcome and no event.
- Nothing ever interrupts or reorders the command that is running. Queued commands may be merged or superseded
  (see the statuses above).
- Sonos queues are per room. Hue queues are per group a command acts on: a scene recall is queued on the scene's
  group (`rooms/lounge`), and `all-off` on `bridge/home`.
- Each device call has timeouts, and a command has an overall run limit (30 seconds by default). A device that does
  not answer fails the command with `device-timeout`.
- A command is retried by the caller, never by the service. See "What clients must know" for which commands are safe
  to retry.

## Events

### `GET /v1/events`

A [server-sent event](https://html.spec.whatwg.org/multipage/server-sent-events.html) stream of everything that
changes. It needs an `X-Client-Id` header (400 `invalid-request` without a valid one, before any slot is used).

```bash
curl -N -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/events
```

Each message looks like this (the `id` and `data` lines are the two that matter; there is no `event:` line, so read
the type from the JSON):

```
id: 00000000-0000-4000-8000-00000000e0c4-42
data: {"type":"state","service":"sonos","resource":"rooms/lounge","seq":42,"epoch":"00000000-0000-4000-8000-00000000e0c4","ts":"2026-12-11T09:30:00.000Z","data":{"reported":{"...":"..."},"desired":null,"pendingCommandId":null,"ramp":null}}

```

A heartbeat is a comment line, `:heartbeat`, sent as soon as a stream opens, behind its snapshot or replay, and then
every 15 seconds. So the response headers arrive at once, even for a resume that missed nothing, and a resumed stream
has delivered everything it missed when its first comment arrives. A client that sees nothing at all for about 45
seconds should reconnect.

The line after it says the service's time, in a comment of its own, sent in the same write:

```
:heartbeat
:ts 2027-01-10T08:00:15.000Z

```

**A `ts` line means: every event of this service from before that time has been sent before this line**, or replaced
by a newer `state` event that has. It is true by itself, so a client need not pair it with the heartbeat: a heartbeat
without one just gives no time (an older service sends none). The time is UTC with exactly three decimals, like an
event's `ts`, and from the same clock, the service's own wall clock, so compare it only with times of the same service.
It is when the service queued the line, not when the line was written or arrived. An event with the same millisecond
may follow, and if the service's clock is set back, later events have earlier times. A periodic heartbeat may be left
out, with its time, while a client is behind.

Comments are for a client to ignore if it has no use for them. Ignore any it does not know; to recognise one, match its
first word, allowing an optional space after the colon, never the whole line; and ignore a `ts` it cannot read.

**The envelope.** Every event is `{"type","service","resource","seq","epoch","ts","data"}`:

| Field | Meaning |
|---|---|
| `type` | `snapshot`, `state`, `occurrence` or `command`. |
| `service` | `sonos`, `hue` or `music`. |
| `resource` | The resource path, such as `rooms/lounge`. Left out of a `snapshot`. |
| `seq` | A whole number that increases per event, per service. A stream may skip numbers: a newer `state` event replaces an older pending one for the same resource, so a gap is not a loss. Only a `snapshot` after you asked to resume means events were missed. Ordering is guaranteed within one service only. |
| `epoch` | A UUID that changes every time the service restarts. `seq` starts again with each epoch. |
| `ts` | When the event was made. |
| `data` | The payload, by type (below). |

The SSE `id` of an event is `<epoch>-<seq>`.

**What a client does with each type.**

| Type | `data` | A client |
|---|---|---|
| `snapshot` | `{"resources":{"rooms/lounge":<state>, …}}`: every resource's state. It has the `seq` of the last event it includes. | Replaces all of its local state with it. |
| `state` | One resource's full state (`reported`, `desired`, `pendingCommandId`, `ramp`), never a delta. | Replaces that resource's state. |
| `occurrence` | Something that happened and must not be merged. Today only `{"name":"catalogue-changed"}`, on `household/home` (Sonos), `bridge/home` (Hue) or `library/home` (music). | Reacts: for `catalogue-changed`, reads `GET /v1/catalogue` again. Ignores names it does not know. |
| `command` | An outcome, in the shape under Commands. | Updates a progress display, or finds its own commands by `commandId` or `clientId`. |

A `state` event is sent only when the resource's state really changes, with one exception: a resource's first
appearance is always announced, so a client that is already following learns of a resource added later.

**Opening and resuming.** A new stream opens with one `snapshot` event, then every later event. To resume after a
dropped connection, send the last `id` you saw as the `Last-Event-ID` request header (the usual `EventSource`
behaviour). The service replays what you missed only when **both** the `epoch` is the current one **and** the
event right after your `seq` is still among the last 1,000 events it keeps. Otherwise (a restart, a gap that is too
long to replay, a malformed id, a `seq` ahead of the service) it sends a fresh `snapshot` instead. A partial replay is never
sent. So: **a `snapshot` straight after sending `Last-Event-ID` means events were missed; replace your local state
with it.**

**Limits.** At most 32 streams are open at once, and at most 8 from one remote address; the next is 503
`subscriber-limit` (as problem JSON, even though you asked for `text/event-stream`). Each stream has one ordered queue
of 256 events. A newer `state` event for a resource replaces that resource's pending one in the queue, so a slow
reader sees only the latest state of each resource. A stream whose queue fills, or that is blocked for 30
seconds, is closed by the service; reconnect with `Last-Event-ID` and expect a snapshot. During shutdown a new
stream is 503 `shutting-down`, and open ones are closed.

### `HEAD /v1/events`

Answers 200 with `Content-Type: text/event-stream` and no body, without opening a stream or using a slot. It is for
checking that the endpoint is there. (It needs no `X-Client-Id`.)

## sonos-service

Controls Sonos speakers through the speakers' local UPnP interface. Listens on `http://127.0.0.1:8781` from the
server itself, and on the server's LAN address from elsewhere. The resources are `rooms/{room}` and `household/home`.

A **room** is one visible speaker (or stereo pair), keyed from its name: `lounge`, `bed1`, `guest_room`. A **group**
is rooms playing together; one of them is the group's **coordinator**, and transport commands (play, pause, next,
favourites, streams, items) act on it whichever room you name. Volume and mute commands act on the room you name.

### Rooms: reported state

`reported` for `rooms/{room}`:

| Field | Meaning |
|---|---|
| `id` | The room's hashed id. |
| `online` | Commands to this room can work: the speaker answers and does not refuse the service. A speaker that does not answer is checked, and goes offline at once if it refuses the connection or cannot be reached, or after two silent checks 10 s apart if it accepts connections and says nothing (so one that stalls for 15 to 30 s may show offline briefly). One that returns is found within about 10 s for the first 2 minutes, then within a minute. If no speaker at all was online, it is also checked as soon as a search hears from it. |
| `apiDisabled` | The speaker refuses the service (a diagnostic already folded into `online`). |
| `coordinator` | The key of the group's coordinator, or null if it has no key. |
| `members` | Every room of the group, **including this one**, sorted by key. A room on its own has just itself (except a sleeping one, below). |
| `playback` | `PLAYING`, `PAUSED`, `STOPPED`, `TRANSITIONING` or `NO_MEDIA`. A member shows its coordinator's. |
| `volume` | This room's own volume, 0 to 100, as the speaker reports it. |
| `muted` | `true` if this room's own speaker is muted. The rest of its group is not affected; there is no group mute. |
| `fixedVolume` | `true` if this room's output is fixed, so volume commands cannot change it. |
| `track` | `{"title","artist","album"}` of what the coordinator is playing; each part may be null. On radio they come from the station's now-playing text, so the station decides what they hold (a programme's name, for one): a line `Artist - Title` is split at its first ` - `, any other line is the `title`, and the list of fields that some stations send (`\|TYPE=SNG\|TITLE …\|ARTIST …\|ALBUM …`) is read field by field. |
| `art` | An opaque id of the artwork of what the coordinator plays (the track's art, else the station's), or null when there is none or none the service will fetch (art on an outside host counts unless the service is set to `sonos.art.outside: off`, or to `listed` without that host). It changes when the art does. Fetch the image from `GET /v1/rooms/{room}/art`. The id is also that endpoint's `ETag`. It changes every time the service restarts. |
| `source` | What the coordinator plays from: `queue`, `radio`, `stream`, `tv`, `linein`, `airplay`, `connect`, `none` or `other`. |
| `favourite` | The key of the favourite the room is loaded with, or null. It is set whichever app started the favourite and whatever the transport state (playing, paused or stopped while still loaded). The service matches the favourite's address with the one the speaker reports, ignoring the `flags` and `sn` parameters a speaker rewrites on `x-sonosapi-*` addresses (every other address must match exactly; a favourite with no `res` is recognised by the container address it is queued under). It is null when anything else is loaded, when the favourite has no key (see `no-key` in the catalogue's unresolved list), and when two favourites share one address and this service did not play either (it cannot tell which). |
| `item` | The music item the room is loaded with, `{"provider","type","id"}` as `POST /v1/rooms/{room}/item` takes it, or null. Like `favourite`, it is set whichever app loaded it and whatever the transport state, and it is null when anything else is loaded. That includes a playlist started in the Sonos app from the person's own library: the speaker names it by a private library id that cannot be turned into the share link's id, even for the same Apple Music playlist, and the service does not guess by name. A room playing an item names a `favourite` too only if the favourite's address is the same. A full read of a speaker does not carry the address, so after a restart `item` is null until the speaker's first event that has it, and after a lost event it can show the previous item until the next one: **do not take it as proof that a play worked**; the command's outcome says that. |
| `streamTitle` | The `title` you gave a stream started through `stream`. The stream's URL is never shown. |
| `gone` | Only when `true`; see the shared shape. |

A portable speaker that is asleep is a room that is `online: false`, with `members: []` and a null `coordinator`;
`unknown` names every other member but `id`, as what a sleeping speaker holds is not known (the other fields show
placeholders, `apiDisabled: false` among them). Commands to it get
503 `device-offline`. Text that came from a speaker (track and names) has control characters removed and is cut to
length.

`desired` for a room can hold three families: **`volume`**, `{"volume": 30}`, **`grouping`**,
`{"coordinator": "lounge", "members": ["bed1", "lounge"]}` (a join wants the members, and no particular coordinator,
so `coordinator` may be null), and **`mute`**, `{"muted": true}` (while a mute command is queued, running or
settling).

### household/home: reported state

`reported` for `household/home`, the service's status:

| Field | Meaning |
|---|---|
| `id` | The household's hashed id, or null until one is chosen. |
| `online` | True while any player is usable (it answers and does not refuse the service). |
| `playersFound` | How many visible players the last topology listed. `0` means discovery found nothing (said, not unknown, once a search has ended with no household). |
| `discovery` | How the speakers were found: `ssdp`, `mdns`, `seed` (configured addresses) or `none`. |
| `apiDisabled` | `true` while any player refuses the service. A diagnostic; `online` does not fold it in. |
| `eventsSilent` | `true` if a speaker subscription delivered no event: the firewall, or the advertised address, is wrong. |
| `relay` | The radio relay: `on`, `off` (switched off, or it could not start) or `unreachable` (no speaker could connect to its port; radio plays directly for an hour). |
| `unresolved` | What matched nothing or collided, as `kind/key` labels, sorted: a pin, the default coordinator, a per-room cap, the household, or two rooms whose names make the same key. They answer 404 until fixed. |
| `unknown` | Names of the members not known. `id`, `playersFound`, `unresolved`, `online` and `apiDisabled` until a topology has been read (and `discovery` until a first search has ended; `playersFound` and `online` are said once a search has ended with no household); `unresolved` also until the favourites have been read; `playersFound` and `unresolved` while a change of grouping may have been missed, and `unresolved` also while one of the favourites may have been; `online` while no player says yes and some have not been reached; `apiDisabled` while no player refuses and not every player has answered or is known to be offline; `relay` until its first status; `eventsSilent` until a subscription exists, and again when none is left. |

`reported.unknown` for `rooms/{room}` names:

- `playback`, `source`, `track`, `volume`, `muted` and `fixedVolume` until the speaker has said them, by an event or a
  read. A group member takes the coordinator's members, so they are unknown while the coordinator's are, and while the
  topology and the speaker's own transport disagree about who leads (for a moment while rooms are joined or unjoined).
- `favourite`, `item` and `streamTitle` until what is loaded is known (a queue also needs to be told where it was
  filled from, and is told no more after a lost event until the next one that says it), and `art` until what it comes
  from has been said.
- `favourite` until the favourites have been read, unless nothing is loaded or this service loaded it; and while two
  favourites share the address, unless this service's own play is what is loaded and it has sent that address as no
  other favourite since it started.
- `streamTitle` in two cases. This service's own latest successful play to the group's coordinator is what is loaded,
  but since it started it has also sent that address under another title, or as a favourite or item (which have none).
  Or that play is not what is loaded, and the address has been sent under a title to any speaker since the service
  started, or was loaded already when the service first heard what a speaker plays. So an address once sent with a
  title, or found loaded, that somebody else starts later has an unknown title until the service restarts.
- `online` until a first contact with the speaker has succeeded or failed (one that accepts connections and says
  nothing is offline after two silent checks 10 s apart), and `apiDisabled` until the speaker has answered.
- Everything a speaker that is offline, refusing, asleep or gone held or played, until it is heard whole again (a
  read, or the first event of a new subscription).
- While `online` is `false`: `playback`, `source`, `track`, `favourite`, `item`, `streamTitle`, `art`, `volume`,
  `muted` and `fixedVolume`, in that same report. A group member also names everything its group plays while the
  coordinator is offline or refusing. `coordinator` and `members` follow the grouping alone.
- While events are on, what a speaker's subscription covers is named whenever that subscription is not live (not yet
  granted, refused, run out, or granted and sending nothing), whatever has been read: the values are the latest read,
  and the names stay until the subscription is live and the source has been heard whole again.
- `members` and `coordinator`, and `favourite` where only the list tells, are also named when the last read of the
  topology or of the favourites failed.
- What plays, or the volume, mute and fixed output, while events of that service may have been missed; `coordinator`,
  `members` and a group's shared members while a change of grouping may have been; `favourite` while a change of the
  favourites may have been. Without eventing a change is told up to one sweep late, and `coordinator`, `members`, `playersFound` and
  `unresolved` are named from the moment no speaker is left to read them from until one has been read again.

### Radio through the relay

sonos-service may play a radio favourite through its own relay, so that a cut connection to the station is not heard
(ADR-0037). Nothing changes for a client: the room's `favourite`, source and track are the same, and no address is
ever shown. To move a room on or off the relay the service queues a command of its own, `reload`, which you will see
in `GET /v1/commands` and as `command` events with the client id `sonos-service`. It sends nothing (and succeeds as a
no-op) if anything has been done to the room's group since it was decided on, and it never cancels a ramp: a reload
towards the relay waits for a ramp over the group to end, and a ramp carries on through a reload back to the station.
A station started in the Sonos app is left as it is.

The relay keeps what it has learned of a Global Player station by the station (service 279 and its number), so favourites
of one station share it, two under different accounts included: one learned address, one verdict on whether the station
can be relayed, and one spell of being left alone after silence, for all of them. An address that stops working is
dropped as before, and learned again from the next direct play. A Global Player favourite edited to another station does
not disturb a room already playing it through the relay: that room stays on the old station until it is played again. A
room playing a favourite directly, by a command of this service, is moved to the relay as soon as the station can be,
though never within 10 s of a command for its group, and at most twice for one play: after that it stays direct until it is
played again. What a room is given back, and what its state names, is
still the favourite it was played with.

### GET /v1/state

Every resource: `household/home` and each `rooms/{room}`. See the shared shape.

```bash
curl -s -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/state
```

### GET /v1/catalogue

```bash
curl -s -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/catalogue
```

```json
{
  "rooms": [
    { "key": "lounge", "id": "0123456789abcdef", "name": "Lounge", "model": "Example Model",
      "coordinator": "lounge", "volumeCap": 60, "pinned": false }
  ],
  "favourites": [
    { "key": "radio_one", "id": "fedcba9876543210", "name": "Radio One", "type": "radio", "playable": true, "pinned": true,
      "art": "0f1e2d3c4b5a6978" }
  ],
  "households": [ { "id": "00112233445566ff", "players": 3, "chosen": true } ],
  "unresolved": []
}
```

| Field | Meaning |
|---|---|
| `rooms[].coordinator` | The key of the room's group coordinator, or null if it has no key or no topology has been read. |
| `rooms[].volumeCap` | The room's effective volume maximum (see "Volume caps"). |
| `rooms[].pinned`, `favourites[].pinned` | `true` when the entry's key came from a pin in the service's config, `false` when it was derived from the name (and so changes if the name does). A sleeping portable listed because a pin names it is always `true`. A pin that matched nothing is not an entry: it stays in `unresolved[]`. |
| `favourites[].type` | `radio`, `playlist`, `album`, `artist`, `track`, `container` or `other`. |
| `favourites[].art` | An opaque id of the favourite's artwork, or null when it has none or none the service will fetch. Fetch the image from `GET /v1/favourites/{alias}/art`. It changes when the art does and at every restart. |
| `favourites[].playable` | `true` when the service has a way to play it. Shortcuts, favourites whose details cannot be read and ones of an unknown kind are `false`. |
| `households[]` | Every household found; `chosen` marks the one followed. |
| `unresolved[]` | `{kind, id, reason, key?}` for what has no usable key, or a setting that matches nothing. `reason` is `collision` (two rooms or favourites whose names make the same key), `no-key` (a name that makes no usable key), `pin-unmatched` (a pin whose id matches nothing now, with the pinned `key`; for `kind` `household` it is `sonos.household` naming no household found), `no-room` (kind `max-volume-per-room` or `default-coordinator`: a setting that names a room that is not among those found) or `ambiguous` (kind `household`: several households were found and none is chosen). `id` and `key` are absent when the entry has none. |

The catalogue is read from the service's cache and never causes speaker traffic. If no speaker has been found yet,
the lists are empty.

### GET /v1/rooms/{room}

One room's state, in the shape of a `state` event's `data`. 404 `unknown-resource` for an unknown key or a room that
has left the household.

```bash
curl -s -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge
```

### GET /v1/rooms/{room}/art

The artwork of what the room's group is playing, as an image. The service fetches it itself, from the speaker or from
the outside host the art is on, so a client never learns a speaker's address or an art host's name and never needs to
reach one. A member of a group answers with its coordinator's art.

```bash
curl -s -H 'X-Client-Id: myapp' -o art.img -D - http://127.0.0.1:8781/v1/rooms/lounge/art
```

The checks run in this order, and the first that applies answers:

1. An unknown room, or one that has left the household: 404 `unknown-resource`.
2. An `Accept` header that admits neither `image/jpeg` nor `image/png`: 406 `not-acceptable`, before any fetch.
3. `If-None-Match` equal to the art's current id (`reported.art`): **304**, with no fetch. This comes before the offline
   check, so a client's copy stays valid while a speaker sleeps. Entity tags may be listed and may be weak.
4. No art id (the room has none, or what it has breaks the service's rules): 404 `not-found`, `reason: no-art`.
5. The speaker to ask is known to be offline: 503 `device-offline`. Art on an outside host asks no speaker, so a room
   whose coordinator is offline still gets it.
6. The cache, then a fetch from the speaker or the outside host.

| Case | Answer | Kept by the service |
|---|---|---|
| The art was fetched and is a JPEG or PNG | 200, `Content-Type` of what the bytes really are, `ETag: "<art id>"` | 10 min |
| `If-None-Match` names the current id | 304 with the `ETag` | |
| Unknown room | 404 `unknown-resource` | |
| No art; a reference or content the service refuses (type, size, dimensions, a redirect, a bad answer); the speaker or host had none (404, 410 or another 4xx); an outside host whose name has no answer, has too many, or has an address the service will not connect to | 404 `not-found`, `reason: no-art` | 60 s |
| The speaker to ask is offline, or has just left the household | 503 `device-offline`, `Retry-After: 5` | |
| The speaker or outside host answered with an error (5xx), could not be reached, failed the TLS handshake or showed a certificate for another name, or the body was cut short | 502 `device-error` | 10 s |
| The speaker or outside host did not answer in time (the lookup included) | 504 `device-timeout` | 10 s |
| The service is already fetching as much as it allows, too many requests wait, the lookups are full, or the outside fetches reached 60 a minute | 503 `busy`, `Retry-After: 5` | |
| The image is a type the `Accept` header refuses (`Accept: image/png` for a JPEG) | 406 `not-acceptable` | the image is kept |

A reference that is an absolute `http:` URL (a station's logo, for example) is fetched from the speaker whose
address and port that URL names, and is no art if no speaker has them. `Accept` follows RFC 9110: the most specific
range decides and `q=0` excludes. `If-None-Match: *` is 304 whenever the room has art.

**Art on outside hosts** (ADR-0032). Speaker art is often an `https` URL on a public host (a radio logo on a CDN). The
service fetches it itself, under its own rules, and a client sees only the image or `no-art`:
- Only an `https` URL on a named public host (port 443 or none, no user-info, no fragment, no IP literal) is outside
  art. Every address the name resolves to must be a public one that is neither the service's own nor on one of its
  networks (private, link-local, tailnet and documentation ranges and the like); one bad address refuses the name. The
  connection is made to the checked address, over TLS with the host's certificate checked against the JDK's trust
  store, with no proxy and no revocation check, and at most one redirect (a 301, 302, 303, 307 or 308 with one
  `Location`, checked again from scratch like any other outside art, ADR-0034; under `listed` its host must be listed
  too, and a followed fetch counts as two of the 60 a minute). The answer must be a JPEG or PNG within the same size and
  dimension limits as speaker art. Its `Content-Type` may be `image/jpeg`, `image/png` or the non-standard `image/jpg`
  (an alias of JPEG, sent by CloudFront); the bytes must still agree, and the art endpoint always answers `image/jpeg`.
- At most 4 lookups and 2 outside fetches run at once (speaker art keeps
  the rest of the 4 fetch slots), 1 per host, and at most 60 outside fetches start a minute across the
  service, so it cannot be used to hammer a host; beyond that the answer is 503 `busy`.
- It is on by default (`sonos.art.outside: any`). `listed` allows only the hosts in `sonos.art.outside-hosts`, matched
  exactly, and `off` gives every outside reference a null art id, so clients show their own placeholder. The service
  also turns outside art off at start-up, logging it once, if the JDK is set to fetch what a certificate names (AIA,
  OCSP, CRL or revocation checking). An id issued before a setting changed answers 404 `no-art`.
- A host name, path, query or address is never logged or shown; the art id is a keyed hash of the whole reference.

`HEAD` answers as `GET` would. A room's art changes with the track, so the response carries `Cache-Control: no-cache`:
a client revalidates with `If-None-Match`, and a 304 costs no speaker traffic. If the art changes while a fetch runs,
the response carries the `ETag` of the art that was fetched, not the new id, so the next request fetches again.

Every response from an art endpoint, errors included, carries `Cross-Origin-Resource-Policy: same-origin`,
`X-Content-Type-Options: nosniff` and `Content-Security-Policy: default-src 'none'; sandbox`, so a web page on another
origin cannot embed the image or tell art from no art, and a body opened directly can run nothing. Errors are problem
JSON whatever the `Accept` header says.

### GET /v1/favourites/{alias}/art

The artwork of a favourite, as an image. `{alias}` is the favourite's catalogue key. The checks, the answers and the
protective headers are those of `GET /v1/rooms/{room}/art`, with these differences: an unknown favourite is 404
`unknown-resource`; the speaker is the online one with the lowest hashed id, so the choice is stable, except that a
favourite whose art is an absolute `http` URL is fetched from the speaker that URL names, and one whose art is an
`https` URL on an outside host is fetched from that host (so it still has art when no speaker is online); and the
response carries `Cache-Control: private, max-age=300`, since a favourite's art rarely changes.

### GET /v1/commands

See Commands. Lists recent outcomes, newest first (`resource`, `client`, `limit`).

```bash
curl -s -H 'X-Client-Id: myapp' 'http://127.0.0.1:8781/v1/commands?resource=rooms/lounge&limit=10'
```

### GET /v1/commands/{id}

See Commands. Add `Prefer: wait=5` to wait for the outcome.

```bash
curl -s -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/commands/00000000-0000-4000-8000-000000000001
```

### GET /v1/events

See Events. The stream opens with a snapshot of `household/home` and every room.

```bash
curl -N -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/events
```

### HEAD /v1/events

See Events.

```bash
curl -I -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/events
```

### How a Sonos command is checked

Every command endpoint below checks, in this order, and stops at the first problem:

1. The household has been found and read, and not every speaker refuses the service (else 503 `device-offline` or
   `api-disabled`), so a caller never mistakes an unreachable household for a bad key.
2. The room key matches a room (else 404 `unknown-resource`). For a favourite, the favourite key too.
3. The body (else 400 `invalid-request`).
4. The speakers' last-known health: the room, and for a transport command its group's coordinator, is not asleep,
   offline or refusing the service (else 503). A mute command checks only the room's own speaker. `group` and `group/toggle` also check the room they join and that room's
   coordinator. A play that names `members` skips the coordinator check, since it decides the coordinator itself.
5. The queue has room (else 429).

Everything after that is the command's outcome.

### POST /v1/rooms/{room}/play

Starts playing, on the room's group coordinator. No body.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/play
```

A relative command: dropped as `dropped_stale` if it does not start within 5 seconds. Not safe to retry blindly.

### POST /v1/rooms/{room}/pause

Pauses, on the room's group coordinator. No body.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/pause
```

A pause waits longer than the other transport commands, so that it is not lost behind a slow speaker: it is
`dropped_stale` only if it has not started within **30 seconds** of being accepted, and it may wait for the household's
locks for what is left of those 30 seconds.

A pause that has waited **more than 5 seconds** gives way to a later wish. If a `play`, `playpause`, favourite,
stream or item was accepted after it, for its own room or any room of its group (as the group is when the pause would be sent;
a play's `members` count), nothing is sent and the pause ends `superseded`, with `intoCommandId` naming the newest such
command. That is so even if the newer command then fails or is dropped: the music is left as it was.

What this means for a client:

- A pause may still be `queued` or `running` when `Prefer: wait` runs out, so expect the 202 and follow the command.
- A pause that waited can succeed up to 30 seconds after the press.
- While it waits, other commands for the **same room** queue behind it, and the relative ones among them are dropped
  after their 5 seconds as before.

### POST /v1/rooms/{room}/playpause

Pauses if the group is playing, otherwise plays. The service asks the coordinator when the command runs, and counts
`PLAYING` and `TRANSITIONING` as playing, so a press while a track is starting pauses it. No body.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/playpause
```

### POST /v1/rooms/{room}/next

Skips to the next track. On radio and streams the outcome fails with `conflict` (`reason: not-available`), because
the speaker refuses. In a paused room it moves to the next track and **stays paused**: it does not start playing. No
body.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/next
```

### POST /v1/rooms/{room}/previous

Goes back to the previous track. Fails like `next` on radio and streams. No body. In a paused room it is expected to
stay paused, as `next` does, but that has **not been tested** on a speaker.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/previous
```

### POST /v1/rooms/{room}/volume/up

Raises **that room's** volume by one step (3 unless the owner configured another), never above the room's cap, and
never lowering a room already above its cap. No body. Steps that queue up together are merged into one command
(`merged`). Not safe to retry blindly.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/volume/up
```

### POST /v1/rooms/{room}/volume/down

Lowers that room's volume by one step, never below 0. No body.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/volume/down
```

### PUT /v1/rooms/{room}/volume

Sets that room's volume. Body (required):

| Field | Type | Meaning |
|---|---|---|
| `volume` | integer, 0 to 100 | The volume to set. A string, a fraction, a missing field or another body is 400. |

The volume is clamped to the room's cap; the command still succeeds, and `reported.volume` shows what was set. A room
with a fixed output fails with `conflict` (`reason: fixed-volume`). This command is idempotent.

```bash
curl -s -X PUT -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' -d '{"volume":25}' \
  http://127.0.0.1:8781/v1/rooms/lounge/volume
```

### PUT /v1/rooms/{room}/group-volume

Sets **every room of the room's current group** to one volume, each clamped to its own cap. There is no
proportional scaling. Body (required): `{"volume": 0-100}`, as above. Fixed-volume members are skipped (if every member is fixed, the outcome is `conflict` with `reason: fixed-volume`; if
every write was overtaken by a newer volume write, it is `dropped_stale`); a member
that fails does not stop the others, and the first failure becomes the outcome (`failedStep: volume/<room>`). All volume writes in one group are
carried out one at a time, so two of these commands never leave a mixed result: the later one wins for every room.
Idempotent.

```bash
curl -s -X PUT -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' -d '{"volume":20}' \
  http://127.0.0.1:8781/v1/rooms/lounge/group-volume
```

### POST /v1/rooms/{room}/ramp

Ramps the room's volume along a curve, from one level to another, and can pause the room at the end. The service
does the fading, so the caller can go away. Body (required):

| Field | Meaning |
|---|---|
| `rampKey` | Your key for the ramp, 1 to 64 characters of `A-Z a-z 0-9 . _ -`. Posting the same key with the same body while that ramp is queued or running is the same ramp: you get its `commandId` back. The same key with a different body is a new ramp that replaces the old one. |
| `curve` | `cubic`, `linear`, `logarithmic` or `wake`. |
| `from` | The volume to start from, 0 to 100. Optional: the room's own volume when the ramp starts. A `startAt` in the past needs it. |
| `to` | The volume to end on, 0 to 100. |
| `durationMs` | How long it lasts, 1000 to `home.ramps.max-duration` (4 h). |
| `startAt` | When it starts, an RFC 3339 time with an offset. Optional: when the request was accepted, however long it waits in the room's queue. At most `home.ramps.max-lead` (1 h) ahead and `max-duration` behind. A past time resumes the ramp part-way along the curve, so a re-post after a restart lands where the curve should be now. |
| `thenOff` | `true` to pause the room when the ramp ends. |

Every room of the room's current group is ramped together, each capped at its own maximum, and the group is read again
at each point. Rooms with a fixed output are left alone. Other fields (a Hue ramp's colour temperatures) are ignored,
so one body can go to either service.

The answer is 202 with a `commandId`. With `Prefer: wait` it is 202 with `status: running` and
`Preference-Applied: wait` as soon as the ramp is installed: it never waits for the fade. The ramp shows as the `ramp`
member of the room's state, and its outcome arrives as one `command` event: `succeeded` when it ends (and the pause, if
asked for, has landed), `failed` with `failedStep` `ramp/end` or `ramp/pause`, or `cancelled` with a `cancelReason`.

A Sonos ramp writes its start level (`from`, or the curve's level at that moment for a ramp that starts late) to the
room and every room of its group at once, and its points follow along the curve, so the room does not wait at its old
volume for the first point.

**What ends a ramp.** A ramp ends `cancelled` when:

- the room, having played, settles paused, stopped or with no media (a pause, a stop, a lost stream, the queue running
  out), or it keeps playing but loads a different source (a different stream or queue, not the next track of the
  same one): `cancelReason: paused`. `PLAYING` to `TRANSITIONING` alone is not a stop, as a speaker reports it at every
  track change of a queue, so a fade over a playlist goes on through them. A state alone never cancels, so a ramp
  started while the stream is still loading goes on when it starts playing. The ramp's own pause at its end does not
  cancel it;
- a `pause` is sent to the room or to a room of its group: `paused`; so is a `playpause` that pauses (what it does is
  decided when it runs), while one that resumes leaves the ramp, so a fade-in started while paused goes on;
- a `PUT .../volume`, a `PUT .../group-volume` or a play with a volume writes any room the ramp is fading, the ramp's
  own room included: `overridden`, as soon as the command is accepted;
- a room joins or leaves the room's group while it runs: `external-change`, at the ramp's next point and before any
  room is written, so a room the ramp did not start with is never ramped;
- a newer ramp is posted on the room: `replaced`; or the room goes offline: `device-offline`.

`byCommandId` of the cancelled outcome names the command that ended the ramp when one did: the set volume, group
volume, play or pause that wrote or paused a room the ramp covers. It is absent when the ramp was found overridden at one
of its own points (a write is recorded by order, not by command), and for a `DELETE`, a regroup or a stop the speaker
reported.

A ramp's end that pauses the room checks, under one hold of the topology lock, that the group is still the rooms the
ramp fades and that no command has overridden it, and a pause that is tried again is not made if the room was seen
stopped since the first try: so a regroup or a play by the user after the fade's last level is not paused over.

A volume **step** (`volume/up`, `volume/down`) does not end it: the ramp carries on from the level the step reached.
So does a volume changed in the Sonos app. A ramp that is already pausing the room at its end can no longer be
cancelled.

Refused when the command runs: `conflict` with `reason: fixed-volume` (the room's output is fixed), `volume-unknown`
(no `from` and no known volume) or `ramp-limit` (`sonos.ramps.max-active` other rooms are already ramping).

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' -H 'Prefer: wait=5' \
  -d '{"rampKey":"sleep-1","curve":"logarithmic","to":0,"durationMs":1800000,"thenOff":true}' \
  http://127.0.0.1:8781/v1/rooms/lounge/ramp
```

### DELETE /v1/rooms/{room}/ramp

Cancels the room's ramp, or only the one with `?rampKey=...`. It makes no device call, so it works while the speaker is
offline and when the queue is full. The volume stays where the fade had reached.

| Answer | When |
|---|---|
| 200 | The ramp was cancelled: the body is its `cancelled` outcome with `cancelReason: deleted`. |
| 404 `not-found`, `reason: no-ramp` | The room has no ramp, or none with that `rampKey`. |
| 409 `conflict`, `reason: ramp-ending` | The ramp is already pausing the room at its end and can no longer be cancelled; it ends `succeeded` when the pause lands. |
| 404 `unknown-resource` | There is no such room. |

### POST /v1/rooms/{room}/mute

Mutes **that room's own speaker**, the one a volume command writes. The other rooms of its group keep playing: there
is no group mute. A stereo pair or home-theatre set is one room and is muted as one. No body. Absolute and
idempotent, so it can be repeated safely, and it is never stale. It covers an earlier `mute`, `unmute` or
`mute/toggle` of the room that is still waiting in the queue (that one ends `superseded`). While it is queued,
running or settling, `desired.mute` is `{"muted": true}`; `reported.muted` is the truth.

A play never unmutes: a muted room stays muted when a favourite, stream or item play starts, as in the Sonos app. Send
`unmute` first if you need sound. The service asks the speaker and does not check first whether it can be muted: a
speaker that refuses fails the command with `failedStep: set-mute`.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/mute
```

### POST /v1/rooms/{room}/unmute

Unmutes that room's own speaker. No body. Absolute and idempotent, never stale, and it covers an earlier `mute`,
`unmute` or `mute/toggle` of the room still waiting in the queue, as `mute` does. While it is queued, running or
settling, `desired.mute` is `{"muted": false}`. It does not change the volume.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/unmute
```

### POST /v1/rooms/{room}/mute/toggle

Mutes the room if its speaker is not muted, and unmutes it if it is, **judged on the speaker when the command runs**
(a `GetMute`, then the opposite is set). That differs from the Hue `toggle`, which reads `desired` and then
`reported`: a mute toggle never relies on a state that may be a moment behind, so N presses flip the speaker N times
whatever the events have shown yet. No body.

While it is queued or running, `desired.mute` is the opposite of the room's current desired-or-reported mute (absent
when that is unknown), as a forecast only: the speaker's read decides what is set, and when it succeeds the result
settles in `desired.mute` like a `mute` or `unmute` does, until the speaker reports it, 3 seconds pass, or a later
dependent command succeeds.

It is relative. It is `dropped_stale` if it does not start within 5 seconds, so a recovered speaker does not replay a
burst of presses; a toggle never combines with another one (two queued toggles do not cancel, they flip twice), and
a later `mute` or `unmute` for the room covers a queued toggle. A failed read fails the command with
`failedStep: get-mute`, and a failed write with `failedStep: set-mute`. Not safe to retry blindly.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/lounge/mute/toggle
```

### POST /v1/rooms/{room}/group

Makes the room join another room's group. Body (optional):

| Field | Type | Meaning |
|---|---|---|
| `to` | string, a room key | The room whose group to join. The room joins that group's **coordinator**, whichever room of the group you name. If absent, the owner's configured default coordinator is used. |

- An unknown `to` is 400 `invalid-request` (`reason: unknown-target`). If no `to` is given and no default room is
  configured or it matches nothing, 400 `invalid-request` (`reason: no-default-coordinator`).
- Joining your own room is 409 `conflict` (`reason: self-join`), at once.
- The outcome reports the coordinator the room actually joined.
- A later `group`, `ungroup` or `group/toggle` for a room can replace an earlier one still waiting in the queue
  (they are one family, `grouping`), so a queued `group` followed by an `ungroup` leaves only the `ungroup`.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' -d '{"to":"lounge"}' \
  http://127.0.0.1:8781/v1/rooms/bed1/group
```

### POST /v1/rooms/{room}/ungroup

Makes the room leave its group and play on its own. No body. If the room was the **coordinator**, Sonos hands the
group's playback to another member: the old group keeps playing, and the room that left goes quiet. A room already
on its own stays as it is.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/bed1/ungroup
```

### POST /v1/rooms/{room}/group/toggle

Joins the default coordinator's group, or leaves it if the room is already in it, decided when the command runs. No
body. On the default coordinator's own room it is 409 `conflict` (`reason: self-join`); with no default room
configured, 400 (`reason: no-default-coordinator`). Not safe to retry blindly.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8781/v1/rooms/bed1/group/toggle
```

### POST /v1/rooms/{room}/favourites/{alias}

Plays a Sonos favourite on the room. `{alias}` is the favourite's key from the catalogue (`radio_one`). Body
(optional):

| Field | Type | Meaning |
|---|---|---|
| `members` | array of room keys, at most 32 | Rooms to play on together with this one. See "Playing on a set of rooms". |
| `volume` | integer, 0 to 100 | A volume to set on every room of the resulting group **before** the audio starts. Each room is clamped to its own cap. |

The favourite is checked against the service's cached list: an unknown key is 404 `unknown-resource`, and the
service re-reads the favourites, at most once every 30 seconds however many unknown keys arrive (a miss inside that
window gets the same 404 without a re-read; a change the speakers report refreshes the list at once). The favourite is looked up again by id when it plays, so a rename in the Sonos app
does not break a pinned key; one removed since then fails with `unknown-resource`. Favourites whose music service is
signed out fail every time, with `conflict` (`reason: unplayable`). One with nothing the service knows how to play
fails with `conflict` (`reason: no-playable-uri`).

A favourite that plays through the room's queue is **appended** to the queue and played from there; the user's queue
is not wiped, and the play mode is left alone. With shuffle on, the play may start on a different track from the one
just added.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' \
  -d '{"members":["bed1"],"volume":15}' http://127.0.0.1:8781/v1/rooms/lounge/favourites/radio_one
```

### POST /v1/rooms/{room}/stream

Plays an internet audio stream on the room. Body (required):

| Field | Type | Meaning |
|---|---|---|
| `url` | string | An `http` or `https` URL with a host and no user info, at most 2,048 characters, printable ASCII with no spaces (percent-encode anything else), and a port from 1 to 65535 if it has one. |
| `title` | string | What the speaker shows. Control characters are removed and it is cut to 200 characters; it must not be blank after that. |
| `members` | array of room keys, optional | As for favourites. |
| `volume` | integer 0 to 100, optional | As for favourites. |

The service builds what the speaker is told to play and never fetches the URL itself. A plain `http` URL is played as
radio; an `https` URL is passed on as `https` and is **never** downgraded to `http`. **v1 promises live MP3 and AAC
streams** over `http` or `https`; other formats may or may not play. A stream the speaker cannot play fails with
`conflict` (`reason: unplayable`). The URL never appears in any response or event: state shows only the `title`, as
`streamTitle`.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' \
  -d '{"url":"http://198.51.100.20:8000/live.mp3","title":"Example stream","members":["bed1","guest_room"],"volume":12}' \
  http://127.0.0.1:8781/v1/rooms/lounge/stream
```

### POST /v1/rooms/{room}/item

Plays a music service's playlist, album or track on the room's group, **replacing its queue**. The music service
account is the one added in the Sonos app; the service holds no password or token. It works over the speakers'
unofficial local interface, so a speaker update can break it. Body (required):

| Field | Type | Meaning |
|---|---|---|
| `item` | object | `{"provider", "type", "id"}`. Give this or `link`, not both. |
| `link` | string, at most 2,048 characters | A share link instead of `item`. |
| `title` | string, optional | What the speaker is given as the title. Cleaned as a stream's is and cut to 200 characters; it must not be blank after that. It is not in state. |
| `shuffle` | boolean, optional | Shuffle on or off. Left out, the play mode is neither read nor set. |
| `members` | array of room keys, optional | As for favourites. |
| `volume` | integer 0 to 100, optional | As for favourites. |

`provider` is `apple-music`. `type` is `playlist`, `album` or `track`. `id` is 1 to 20 digits for an album or a track,
and `pl.` followed by 1 to 64 letters, digits or dashes for a playlist.

A `link` is an `https://music.apple.com` link with no user information or port:
`/<country>/playlist/<name>/<id>`, `/<country>/album/<name>/<id>` (with `?i=<song id>` it is that track) or
`/<country>/song/<name>/<id>`. The country and the name are not used, other query parameters are allowed, and a
repeated `i` is refused. **The service never fetches a link**: nothing goes to Apple. A playlist of your own has a link
only once it is shared.

A bad body is 400 `invalid-request`, with `reason` `unknown-provider`, `unknown-type`, `invalid-id` or
`unsupported-link` where it applies. Nothing you sent is repeated in the problem. A `shuffle` that is not `true`, `false` or `null` is also 400.

The item is added at the end of the queue, the queue is loaded and played from the first added track, and then the
tracks that were there before are removed. So:

- The service being unable to add it (`conflict`, `reason: unplayable`, `failedStep: add-to-queue`) leaves the queue and
  what was playing as they were. A playlist or album id that the music service does not know ends this way. With
  `members` or `volume`, those have already been applied by then.
- A later failure, with its `failedStep`, leaves the old tracks in the queue.
- If only the removing fails, the command still **succeeds**, as the music plays; the next item play clears what is
  left.
- Without `shuffle`, the play mode (shuffle, repeat) is left alone. With shuffle already on, the play may start on a
  different track from the first of the item, so a caller that cares sends it.

With `shuffle`, the play mode is read once the queue is loaded and set to the mode with the same repeat and the asked
shuffle (nothing is sent if it is that already). With `true` the play starts on a random track of the item; with
`false`, on the first. The mode **stays** for later plays.

- A speaker that refuses either call, or answers it with something unreadable or with a mode the service does not
  know, is logged and the item plays all the same, on the track chosen as above. The command **succeeds**, so success
  does not prove the shuffle was set.
- A speaker that does not answer fails the command, with `failedStep` `transport-settings` or `set-play-mode`. The old
  tracks are still in the queue.

`shuffle` belongs to this endpoint only: `favourites/{alias}` and `stream` answer 400 `invalid-request` to it (unless
it is `null`), rather than ignore it.

Adding a long playlist can take a while: that one call may take 15 seconds, and the whole command 30. An add that runs
out of time ends `device-timeout` at `add-to-queue` and is **not** repeated, as it may have been applied. While it
runs, other commands for the group wait, and relative ones may go `dropped_stale`.

The add also holds the household's topology lock for reading. If a `group`, an `ungroup`, or a play with `members` or
`volume` is sent meanwhile, that writer waits for it, and **every later command of the whole household** waits behind
the writer. A relative command that has already started to wait then ends `failed` with `device-timeout`,
`reason: lock-wait`, not `dropped_stale`.

A relative command: dropped as `dropped_stale` if it does not start within 5 seconds. Not safe to retry blindly. The
command's outcome does not name the item; a failed one's problem has `room` and `item`. The room's state names what it is
loaded with: see `item` under "Rooms: reported state".

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' \
  -d '{"item":{"provider":"apple-music","type":"playlist","id":"pl.0123456789abcdef0123456789abcdef"},"title":"Dinner","members":["bed1"],"volume":15}' \
  http://127.0.0.1:8781/v1/rooms/lounge/item
```

### Playing on a set of rooms

`favourites/{alias}`, `stream` and `item` can set up the whole listening arrangement in **one command**, so a caller such as
liminal does not have to group and set volumes itself.

- **`members` absent or null**: keep the current grouping. The play goes **into whatever group the room is already
  in.** (If you meant "this room alone", send `"members": []`.)
- **`members` present**: the group becomes exactly this room plus `members`. Rooms not listed leave the group, and
  listed rooms leave their old groups. `[]` means this room alone. The room you name in the path becomes the
  coordinator. A listed room that was itself a coordinator leaves as described under `ungroup`: its old group keeps
  playing and it goes quiet.
- **`volume`**: every room of the resulting group is set to it, each clamped to its own cap, before the audio
  starts. There is no proportional scaling.
- **Validation** (400 `invalid-request`, before anything is queued): the room itself, or a repeat, in `members`; more
  than 32 members; a member that is not a string. A member that is not a room is 400 with `invalidMembers` listing
  those keys (not 404, since the path's room exists). A member that is offline is 503 `device-offline`.
- **Failure**: the whole play is one command that may stop part-way. The problem has `failedStep` naming the step
  that failed; nothing is rolled back, so the rooms may already be regrouped or set to the volume. The state shows
  where things ended up.

### Volume caps

Every Sonos volume command is clamped to a maximum: 60 by default, and the owner can set a different one per room.
Each room is clamped to **its own** maximum, also when several rooms are set to one value. A clamped command still
succeeds, so a bug or a replay can never take a bedroom to 100; `reported.volume` is always the real volume, and the
catalogue lists each room's cap as `volumeCap`.

### Sonos names and failures in outcomes

A failed Sonos command's problem is one of these: `conflict` (the speaker cannot do it now: `not-available`,
`unplayable`, `fixed-volume`, `no-playable-uri`, `group-changed` when the group was regrouped while the command
waited, or `regroup-mismatch` with `failedStep: regroup` when the speakers did not end up grouped as asked in time), `unknown-resource` (the room or favourite is gone), `device-offline` (the speaker cannot be reached, or the
group has no coordinator that can be: `reason` `connect-refused`, `no-route`, `reset` or `no-coordinator`),
`api-disabled`, `device-timeout` (including a relative command that waited over 5 seconds for the household's locks,
or a pause still waiting for them 30 seconds after it was accepted:
`failedStep: lock`, `reason: lock-wait`; a play's problem also has `room`, and `favourite` for a favourite or `item`, as `<provider>:<type>:<id>`, for an item) or `device-error` (`reason: connection-reset` if the speaker's answer was lost).

## hue-service

Controls Philips Hue lights through the bridge's local interface. Listens on `http://127.0.0.1:8782`. The resources
are `rooms/{key}`, `zones/{key}` and `bridge/home`; in the paths below `{kind}` is `rooms` or `zones` (anything else
is 404 `not-found`) and `{key}` is the group's key (`lounge`, `bed1`, `guest_room`). **Scenes** are catalogue entries,
not resources: they have no state of their own, and a recall is queued on the scene's group.

The bridge accepts few calls. All of the service's calls to it pass one first-in, first-out limiter: group calls (a
room, a zone, a scene) at most one a second, and the per-light calls of a snapshot restore at most ten a second. A
command may therefore wait about a second at the limiter, longer behind a restore, and commands to different groups
reach the bridge in the order they get through the limiter.

### Groups: reported state

`reported` for `rooms/{key}` and `zones/{key}`:

| Field | Meaning |
|---|---|
| `id` | The group's hashed id. |
| `online` | The same fold as `bridge/home`: `false` until the event stream has caught up and a catalogue exists, and while the bridge is offline, `tlsFailed` or `keyRejected`. Named in `unknown` until a first attempt to connect has ended. |
| `on` | `true` if any light of the group is on. |
| `brightness` | The group's brightness as a percentage with two decimals; null if it has no dimmable lights. |
| `mirek` | The group's colour temperature in mirek: the mean of `color_temperature.mirek` over the group's lit lights whose `mirek_valid` is true, rounded half up (333.5 gives 334); null if no lit light shows one. **Approximate.** Lights in xy mode (a colour, not a white) drop out of the mean, and each light clamps a requested mirek to its own range, so it may differ from the one you asked for. |
| `activeScene` | The key of the scene active in this group; null if none is, and also when two are. |
| `snapshotAt` | When the group's snapshot was taken, or null if it has none. See "Snapshot and restore". |
| `gone` | Only when `true`; see the shared shape. |

`desired` for a group has one family, **`lighting`**: `{"on": true, "brightness": 40.0, "mirek": 300,
"activeScene": null}`, where fields nobody set are left out. `mirek` is the one a `light` command asked for. It is
never compared with the reported `mirek` when `desired` settles (see "What clients must know"), so a requested mirek
never keeps `desired` showing, and never ends it early. On `bridge/home` the family is **`all-off`**: `{"on": false}`.

A room and a zone can share lights, so a command on one changes what the other shows; the service accounts for that
in state, but commands on different groups have no order between them other than the limiter's.

### bridge/home: reported state

`reported` for `bridge/home`, the service's status. `unknown` names `online` until a first attempt to connect has
ended; `tlsFailed` until the bridge's identity has verified or failed; `keyRejected` until the bridge has taken or
refused the key; and `id`, `on` and `unresolved` until the bridge has been read once. So a failed first attempt says
offline, and says no more than it found out. When the bridge's event stream is lost, the home's `on` and `unresolved` (and each
room's and zone's `on`, `brightness`, `mirek` and `activeScene`) are named again, showing the last values, until the
bridge has been read in full on a new connection.

| Field | Meaning |
|---|---|
| `id` | The bridge's hashed id; named in `unknown` until the first full read. |
| `online` | Commands can work: the event stream has caught up, a catalogue exists, the bridge's identity checked out and it accepts the app key. False until the first catalogue exists. While it is `false`, `on` (and on a room or zone `on`, `brightness`, `mirek` and `activeScene`) is named in `unknown`. |
| `tlsFailed` | The bridge's certificate, pin or identity did not verify. The service never connects unverified. |
| `keyRejected` | The bridge refused the service's app key (HTTP 401 or 403), so the key may have been revoked. It clears on the next successful call, up to about 30 seconds after the key is fixed. |
| `on` | Whether the whole home is on; null if the bridge has no whole-home group. Named in `unknown` until the first full read. |
| `unresolved` | What has no usable key, as `<kind>/<id>`, and pins that matched nothing, sorted. They answer 404 until fixed. |

`tlsFailed` and `keyRejected` are diagnostics already folded into `online`. Until `online` is true, commands get 503
`device-offline`.

### GET /v1/state

Every resource: `bridge/home`, each `rooms/{key}` and each `zones/{key}`. See the shared shape. (Hue has no
per-resource `GET`; read the one you want from here.)

```bash
curl -s -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/state
```

### GET /v1/catalogue

```bash
curl -s -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/catalogue
```

```json
{
  "rooms": [ { "key": "lounge", "id": "0123456789abcdef", "name": "Lounge", "lights": ["lounge_lamp"],
               "pinned": false } ],
  "zones": [ { "key": "guest_room", "id": "fedcba9876543210", "name": "Guest room", "lights": ["bed_lamp"],
               "pinned": true } ],
  "scenes": [ { "key": "lounge_relax", "id": "00112233445566ff", "name": "Relax", "group": "rooms/lounge",
                "level": 35.5, "pinned": false } ],
  "lights": [ { "key": "lounge_lamp", "id": "ffeeddccbbaa9988", "name": "Lounge lamp", "rooms": ["rooms/lounge"],
                "zones": [], "capabilities": ["dimming", "colour_temperature"], "pinned": false } ],
  "unresolved": []
}
```

| Field | Meaning |
|---|---|
| `rooms[]`, `zones[]` | `key`, `id`, `name`, the keys of the group's `lights`, and `pinned`. |
| `scenes[]` | `key` (`<groupkey>_<scenekey>`), `id`, `name`, `group` (the path of its room or zone) and `level`, the mean brightness of its actions in percent (an "off" action counts as 0), or null, and `pinned`. A scene whose key would be over 32 characters or collide is unresolved unless the owner pinned its key. |
| `pinned` (every entry) | `true` when the entry's key came from a pin in the service's config, `false` when it was derived from the name (and so changes if the name does). A pin that matched nothing is not an entry: it stays in `unresolved[]`. |
| `lights[]` | `key`, `id`, `name`, the `rooms` and `zones` paths that hold it, `capabilities` (`dimming`, `colour_temperature`, `colour`, `gradient`, `effects`), and `pinned`. |
| `unresolved[]` | `{kind, id, reason, key?}`: `reason` is `collision` (two entries whose names make the same key), `no-key` (a name that makes no usable key), `no-group` (a scene whose room or zone has no key) or `pin-unmatched` (a pin whose id matches nothing now, with the pinned `key`; it is not an error, since the bridge may be offline). |

It is served from the service's cache and never causes bridge traffic. Before the bridge has been read for the first
time it is 503 `device-offline`.

### GET /v1/commands

See Commands.

```bash
curl -s -H 'X-Client-Id: myapp' 'http://127.0.0.1:8782/v1/commands?client=myapp&limit=10'
```

### GET /v1/commands/{id}

See Commands. Add `Prefer: wait=5` to wait for the outcome.

```bash
curl -s -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/commands/00000000-0000-4000-8000-000000000001
```

### GET /v1/events

See Events. The stream opens with a snapshot of `bridge/home` and every room and zone.

```bash
curl -N -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/events
```

### HEAD /v1/events

See Events.

```bash
curl -I -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/events
```

### How a Hue command is checked

Every command endpoint below checks, in this order:

1. The bridge is online and a catalogue exists (else 503 `device-offline`, **before** any lookup, so a caller never
   mistakes an unreachable bridge for a bad name).
2. The key matches a room, zone or scene (else 404 `unknown-resource`).
3. The body (else 400 `invalid-request`; the detail names the field).
4. The queue has room (else 429).

Body rules shared by all Hue commands: unknown fields are ignored, no body means `{}`, a field that is JSON `null`
counts as absent, and nothing is coerced (`"50"` is not a number, and `33.333` brightness is refused, never rounded).

| Field | Rule |
|---|---|
| `transitionMs` | An integer from 0 to 6,000,000 (100 minutes), the fade in milliseconds (brightness up and down: 0 to 800). If absent, the bridge uses its own default. |
| `brightness` | A number above 0 and at most 100: a percentage with at most **two decimal places**. The bridge treats 0 as its minimum, not off, so 0 is refused. |
| `mirek` | An integer from 153 to 500, the colour temperature. Lights without colour temperature ignore it. |
| `step` | Brightness up and down only: an integer from 1 to 100, in percentage points. |

### POST /v1/{kind}/{key}/on

Turns the room or zone on. Body (optional): `{"transitionMs": n}`. Idempotent. It replaces a queued `on` or `off`, and
merges with an adjacent queued `light` command.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' -d '{"transitionMs":2000}' \
  http://127.0.0.1:8782/v1/rooms/lounge/on
```

### POST /v1/{kind}/{key}/off

Turns the room or zone off. Body (optional): `{"transitionMs": n}`. Idempotent. An `off` replaces any lighting
commands still queued before it.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/zones/guest_room/off
```

### POST /v1/{kind}/{key}/toggle

Turns the group off if it is on, and on if it is off, judged when the command starts (from `desired` if there is
one, else `reported`, so two quick presses do not both read a stale "off"). Body (optional): `{"transitionMs": n}`.
Not safe to retry blindly. Two toggles queued together cancel out, and both end `succeeded` with `"noop":true`. A
cancelled pair leaves the group as it was only if it was fully on or fully off; on a partly lit group the pair still
cancels, which is accepted.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/rooms/lounge/toggle
```

### POST /v1/{kind}/{key}/brightness/up

Makes the room or zone brighter by a step, for a dial or a button. `brightness/down`, below, is its pair and takes the
same body; the rules here cover both. The bridge applies the step to **each lit light**, so a scene keeps its
differences. Body (optional):

| Field | Type | Meaning |
|---|---|---|
| `step` | integer, 1 to 100 | The step in percentage points. Absent: the service's `hue.brightness-step` (default 5). |
| `transitionMs` | integer, 0 to 800 | The fade. Absent: the bridge's own default. |

`transitionMs` is at most 800, unlike the other Hue commands: the bridge applies a step to the level in the **middle**
of an unfinished fade, so fades that overlap lose part of a step and leave equal lights unequal.

| The group is | `up` | `down` |
|---|---|---|
| on (or unknown) | every lit light rises by the step, up to its maximum | every lit light falls by the step, down to its minimum; it **never turns off** |
| off | turns on at `step` percent | nothing: `succeeded` with `"noop":true`, and no bridge call |
| without dimmable lights | `failed`, `conflict` with `reason: no-brightness`, no bridge call | the same |

- On a partly lit group only the lit lights change; an unlit one stays off.
- On or off is judged when the command starts (from `desired` if there is one, else `reported`).
- `up` on a group at 100 is `succeeded` without `noop`: the service does not know the lights' limits.
- `desired` carries no brightness after a step on a lit group; read `reported` for the level.
- A step that does not turn the group on leaves no new settling value. A value still settling from an earlier command
  (an `on`, a scene recall) loses its brightness and keeps that command's time limit, not a new one; if there is none,
  `desired` is empty once the step succeeds. A step up from off settles like an `on`.
- A ramp without `from` sent straight after a step on a lit group starts from the last reported level, which can be
  that step behind. While an earlier `on` or recall is still settling, it fails `conflict` with
  `reason: no-brightness` instead, as it does straight after a recall. Send `from` to avoid both.
- Steps the same way that are queued together merge into one (`merged`): the amounts add, at most 100, and the later
  command's `transitionMs` wins. An up and a down never merge. A queued step is replaced by a later `off`, `all-off`,
  scene recall or `PUT …/light` that sets `brightness`.
- A step is relative. It is `dropped_stale` if it does not start within 5 seconds; a merged step keeps the first one's
  5 seconds. The limit covers the wait to start, not the wait at the bridge's limiter. **Not safe to retry blindly.**
- The bridge takes one group call a second, so a turning dial sends its first step at once (if the bridge is idle) and
  then one merged step about every second.
- A step cancels the group's ramp (`overridden`), and, when it calls the bridge, the ramps of overlapping groups.
- A connection reset with no answer is retried once by the service, so very rarely a step is applied twice. If the
  group is switched off from outside just before a step, the step may do nothing until the service hears of it.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' -d '{"step":10,"transitionMs":800}' \
  http://127.0.0.1:8782/v1/zones/guest_room/brightness/up
```

### POST /v1/{kind}/{key}/brightness/down

Makes the room or zone dimmer by a step. The body, the rules and the outcomes are those of `brightness/up` above; it
never turns the lights off.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/zones/guest_room/brightness/down
```

### PUT /v1/{kind}/{key}/light

Sets any of `on`, `brightness` and `mirek` together, in one bridge call. Body (required, at least one of the first
three):

| Field | Type | Meaning |
|---|---|---|
| `on` | boolean | `true` to turn on; `false` to turn off. |
| `brightness` | number, above 0 up to 100, two decimals | Brightness in percent. |
| `mirek` | integer, 153 to 500 | Colour temperature. |
| `transitionMs` | integer, 0 to 6,000,000 | The fade. |

An empty body is 400 (`Give at least one of on, brightness and mirek`), and `on:false` with `brightness` or `mirek` is
400. Setting `brightness` or `mirek` on a group that is off turns it on. A body with `on:false` is an `off` command.
Idempotent. A partial update covers only earlier `light` commands whose fields it fully includes (and, when it sets
`brightness`, queued brightness steps), and never a scene
recall: brightness sent after a scene runs after it, so the scene's colours stay.

```bash
curl -s -X PUT -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' \
  -d '{"brightness":40.5,"mirek":370,"transitionMs":1500}' http://127.0.0.1:8782/v1/rooms/lounge/light
```

### POST /v1/scenes/{scene}/recall

Recalls a scene. `{scene}` is the scene's key (`lounge_relax`). Body (optional):

| Field | Type | Meaning |
|---|---|---|
| `transitionMs` | integer, 0 to 6,000,000 | The fade into the scene. |
| `brightness` | number, above 0 up to 100, two decimals | Override the scene's brightness. |
| `mode` | `"active"`, `"static"` or `"dynamic"` | `active` (the default) lets the bridge decide, as the Hue app's scene button does; `static` stops a dynamic scene animating; `dynamic` starts its dynamics. Any other value is 400. |

The command is queued on the scene's group, so it runs in order with that group's other commands. It replaces
queued `on`, `light`, brightness step, recall and restore commands for the group. Idempotent.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' \
  -d '{"transitionMs":3000,"mode":"static"}' http://127.0.0.1:8782/v1/scenes/lounge_relax/recall
```

### POST /v1/bridge/home/all-off

Turns everything off, through the bridge's whole-home group. Body (optional): `{"transitionMs": n}`. Queued on
`bridge/home`. When it **starts**, it replaces every lighting command still queued on every room and zone (each is
recorded `superseded` into the all-off), and waits for any older lighting command already running (up to 10 seconds)
before sending its own call. It also cancels every ramp accepted before it (`cancelReason: all-off`) and waits for the call
each had in flight, so no ramp call lands after the off. Lighting commands queued **after** the all-off run normally.
Idempotent.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/bridge/home/all-off
```

### POST /v1/{kind}/{key}/snapshot

Remembers every light of the room or zone exactly as it is now, for a later restore. No body. See "Snapshot and
restore".

```bash
curl -s -X POST -H 'X-Client-Id: myapp' http://127.0.0.1:8782/v1/rooms/lounge/snapshot
```

### POST /v1/{kind}/{key}/snapshot/restore

Fades every light of the group back to its snapshot. Body (required): **exactly one** of two forms.

| Form | Fields | Meaning |
|---|---|---|
| Length | `{"transitionMs": n}` | The fade lasts `n` milliseconds. |
| Position | `{"positionMs": p, "durationMs": d}` | A playback position and the length of what is playing; the fade runs to the end, `d - p` milliseconds. `p` must be 0 to `d`. |

Both forms, neither, a half pair, or `positionMs` past `durationMs` is 400. All values are integers from 0 up to
2,147,483,647. A restore with no snapshot is not refused at enqueue (a snapshot may be queued ahead of it); it fails
when it runs, see below.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' -H 'Prefer: wait=10' \
  -d '{"positionMs":5400000,"durationMs":5700000}' http://127.0.0.1:8782/v1/rooms/lounge/snapshot/restore
```

### POST /v1/{kind}/{key}/ramp

Moves a room's or zone's brightness, colour temperature or both along a curve over a length of time (`kind` is
`rooms` or `zones`). The service runs the ramp itself, one `grouped_light` call about every second per ramp, shared
across every running ramp, so a caller never polls or paces the lights. Body (required):

| Field | Meaning |
|---|---|
| `rampKey` | Required. Your idempotency key for this ramp, scoped to the group: 1 to 64 of letters, digits, `.`, `_`, `-`. A re-post of the same key and body while the ramp is queued or running returns the first command; the same key with a different body is a new ramp, which replaces the old one. |
| `curve` | Required. One of `cubic`, `linear`, `logarithmic` and `wake`. |
| `from` | Optional brightness percent, 0 to 100 with at most two decimals. Absent: the brightness the group has when the ramp starts, or 0 if it is off. |
| `to` | Required brightness percent, 0 to 100. `0` ends with the lights off. |
| `mirekFrom`, `mirekTo` | Optional colour temperature (153 to 500). `mirekFrom` needs `mirekTo`. Absent `mirekFrom`: the group's reported colour temperature when the ramp starts. |
| `durationMs` | Required, at least 1000, at most the service's ramp limit (`home.ramps.max-duration`, default 4 hours). |
| `startAt` | Optional timestamp, at most an hour ahead. A start in the past needs `from` (and `mirekFrom` when `mirekTo` is given). Absent: when the command is accepted. |
| `thenOff` | Optional boolean. `true` turns the lights off at the end. |

`from` equal to `to` is 400 unless the colour temperature moves. The command is 202 at once. `Prefer: wait` answers 202
`running` with `Preference-Applied` once the ramp has started, never when it ends; poll the group's `ramp` in
`GET /v1/state` or follow `GET /v1/events`. The ramp's outcome is `running` while it runs, then `succeeded`,
`cancelled` (with a `cancelReason`) or `failed`.

- **One ramp per group.** A new ramp replaces the old one on the same group, and on any group that shares a light with
  it (a room and the zone around it): the older, by the order the commands were accepted, ends `cancelled` with
  `cancelReason: replaced`. This works in either order of installation.
- **On.** If the group is off, the first call turns it on with no fade and then the lights follow the curve. The
  lights are never left on at 0 percent: a ramp `to: 0`, or `thenOff`, ends with an off call (a 3 second fade).
- **Cancelled by.** `DELETE` (below); an `all-off` (`cancelReason: all-off`); any other lighting command on the group or one
  that overlaps it (`cancelReason: overridden`); a change made from outside, such as the Hue app (`cancelReason:
  external-change`): the lights switched off, a scene made active, or the brightness moving outside the ramp's own
  path. A cancelled ramp leaves the lights where the last call put them.
- **Offline.** While the bridge is offline the ramp pauses and catches up on its curve once it is back. A ramp that
  cannot land its end within a minute of its end time fails.
- **Failures at start.** `conflict` with a `reason`: `ramp-limit` (as many ramps are running as `hue.ramps.max-active`
  allows, default 8), `no-mirek` (`mirekTo` was given, with no `mirekFrom` and no reported colour temperature), or
  `no-brightness` (no `from`, and the group is on but reports no brightness). Without `from`, a ramp starts
  from `desired` if there is one, else `reported`. Straight after a scene recall that has not been reported yet there is
  no brightness, so it fails; straight after a brightness step on a lit group it starts from the last reported level,
  which can be that step behind (or fails, if the step came behind a value still settling). Send `from`.

```bash
curl -s -X POST -H 'X-Client-Id: myapp' -H 'Content-Type: application/json' -H 'Prefer: wait=10' \
  -d '{"rampKey":"wake-1","curve":"wake","from":1,"to":80,"mirekFrom":454,"mirekTo":250,"durationMs":1800000}' \
  http://127.0.0.1:8782/v1/rooms/bedroom/ramp
```

### DELETE /v1/{kind}/{key}/ramp

Cancels the ramp on the room or zone, leaving the lights where they are. Optional query `rampKey` cancels only the ramp
with that key. It answers at once, makes no bridge call on the request thread, and works while the bridge is offline or
the group's queue is full.

| Status | Meaning |
|---|---|
| 200 | The ramp's command, now `cancelled` with `cancelReason: deleted`. |
| 404 | `unknown-resource`, or `reason: no-ramp`: no ramp is running on the group (or none with that key). |
| 409 | `reason: ramp-ending`: the ramp is landing its end call and cannot be cancelled now. |

```bash
curl -s -X DELETE -H 'X-Client-Id: myapp' 'http://127.0.0.1:8782/v1/rooms/bedroom/ramp?rampKey=wake-1'
```

### Snapshot and restore

This is for a caller that dims the room for a film and wants it back as it was.

- **A snapshot** records each light of the group: on or off, brightness, its colour (as colour temperature when it
  has one, else as an xy colour), a gradient's points and mode, and a running effect. It is taken when the command
  runs, **after** the commands queued before it, so `on`, `snapshot`, `recall` sees the room on. It is whole or not
  kept: if any light of the group cannot be read, the command fails `device-error` with `failedStep: light/<key>`,
  and the group keeps its earlier snapshot.
- **Where it lives.** There is one snapshot per group, **in the service's memory only**. The next snapshot replaces
  it; a restore does not clear it, so a second restore works. It is **lost when the service restarts**, and
  nothing is written to the bridge, so nothing appears in the Hue app. The group's `reported.snapshotAt` is the time
  the snapshot was taken, or `null` when there is none, so a client can tell a restart lost it.
- **A restore** sends each light its own level, colour and on/off state, one light at a time, so other groups'
  commands interleave. A light that was off fades down and ends off. A light that was on gets its brightness and
  exactly one of colour temperature, gradient or xy colour. Lights that cannot dim switch at the start, not the end.
  A light that is no longer in the group is skipped.
- **Timing.** The end of the fade is fixed when the command is accepted (the time of acceptance plus the length), so
  time spent queued or waiting at the bridge's limiter shortens the fade instead of pushing its end later. A restore
  that runs after its end time applies the snapshot at once. A fade longer than 6,000,000 ms per light ends early
  rather than being split.
- **Failures.** With no snapshot when it runs, the outcome is `failed` with `conflict` and `reason: no-snapshot`
  (a 409 to a caller using `Prefer: wait`); fall back to a scene. If a light's call fails, the restore still sends
  the rest, and the outcome is `failed` with the first problem and `failedStep: light/<key>`.
- `off`, `all-off` and a scene recall queued after a restore replace it (the user's later choice wins). A restore
  never replaces another command.
- Once a restore has sent its calls it leaves nothing in `desired`; `reported` shows what the bridge says during the
  fade, and a `toggle` or a brightness step then acts on that.

### Hue failures in outcomes

A failed Hue command's problem is one of these: `device-offline` (the bridge could not be reached; `reason` says
how), `rate-limited` (the bridge kept saying 429 for 5 seconds from the call's first attempt), `device-timeout`
(`failedStep: limiter` if it waited too long for the bridge limiter), `device-error` (the bridge answered with an
error, or refused the app key), `unknown-resource` (the bridge no longer has it), `invalid-request` (the bridge
rejected what was sent) or `conflict` (`no-snapshot`; for a brightness step `no-brightness`; and for a ramp
`ramp-limit`, `no-mirek`, `no-brightness`).

## music-service

Holds the owner's list of things to play ([STEP-12B](STEP-12B.md), [ADR-0041](adr/0041-a-service-that-owns-a-source.md)).
It listens on `http://127.0.0.1:8785` from the server itself; like the other services it listens on every interface,
and the server's firewall, which has no rule for 8785 yet, is what keeps the LAN out. It plays nothing, calls no other home service and takes no
commands. The one outside call is to Apple's public search and lookup ([ADR-0042](adr/0042-apples-public-search.md)),
and only with `music.country` set. **Nothing that plays needs it at that moment:** a client keeps the item beside the entry's key and sends it
straight to the player (`POST /v1/rooms/{room}/item` on sonos-service; stations follow in step 12.3a).

The resources are `entries/{key}` and `library/home`.

### Entries: reported state

`reported` for `entries/{key}`:

| Field | Meaning |
|---|---|
| `id` | A hash of the key. The key is the entry's identity: changing the item under a key moves every client. |
| `online` | `true` for an entry of the list (a record, not a device); `false` only for one that has gone. |
| `name` | What the entry is called, at most 100 characters. |
| `item` | `{provider, type, id}`, to be copied as it is into a play. |
| `shuffle` | `true`, `false` or `null` when the list does not say. |
| `artist` | The artist of an Apple Music album or track, or `null` for none (a playlist or a station has no single one). For an album or track it is named in `unknown` until it has been looked up, and so always without `music.country`. |
| `art` | Always `null`: music-service serves no pictures and has no art endpoint (ADR-0042; the owner can reopen it). A room's picture comes from the speaker, through sonos-service. |

**Artists.** The service looks the list's albums and tracks up at Apple, many ids in one call, and keeps each name for
a day. A playlist cannot be looked up there. A name that is found sends a `state` event for its entry and a
`catalogue-changed`; `library/home` does not change. If Apple does not answer, or no longer has the id, what was
known stays, and the lookup is tried again (after 30 s, doubling to an hour). Nothing is kept across a restart.

An entry taken out of the list reports `{id, online: false, gone: true}`.

### library/home: reported state

| Field | Meaning |
|---|---|
| `id`, `online` | A hash; always `true`. |
| `list` | `ok`, `stale` or `incomplete` (below). |
| `problems` | `[{line, key, reason}]`, empty when the file is right. `line` and `key` may be `null`. It never holds the file's text. At most 50 are listed. |
| `entries` | How many entries are served. |

| `list` | Meaning |
|---|---|
| `ok` | The served list is what the file says. |
| `stale` | The file is wrong; the last good list is served. |
| `incomplete` | No right file has been read since the service started (below). |

While `incomplete`, the right entries of the latest wrong file are served, with any entry already served that the file
lacks or has wrong; so a file that is missing, cannot be read or is not YAML leaves what was served, and no entry is
reported `gone`. New entries are added only while no more than 200 are served.

**An entry reported `gone: true` has been removed, whatever `list` says now:** only a right file produces it. An entry
that is merely absent, for example from a snapshot, is removed only if `list` is `ok`; otherwise it is "not known" and a
client keeps its copy. A wrong file never makes the service unhealthy.

The reasons are: `missing`, `not-a-file`, `too-large` (over 64 KB), `unreadable`, `empty`, `not-utf8`, `not-yaml`,
`multiple-documents`, `alias`, `too-deep` (over 10), `no-entries`, `entries-not-a-map`, `too-many-entries` (over 200),
`unknown-key`, `repeated-key`, `bad-key`, `not-a-map`, `no-name`, `item-or-link`, `unknown-provider`, `unknown-type`,
`bad-id`, `unsupported-link`, `bad-shuffle`, `shuffle-on-station`. Ignore a reason you do not know.

The file is read every few seconds (`music.read-period`, 3 s), and new content is used only when two reads running
are the same, so a half-saved file is not taken. So for a few seconds after a start the list is `incomplete`, with no
problems and no entries.

A change sends a `state` event for each entry that changed, one for `library/home` only if its status, problems or
count changed, and a `catalogue-changed` occurrence on `library/home` if the served entries changed (or an artist was
found).

### GET /v1/state

As the shared shape, with `"service": "music"`. No resource has `desired` or a pending command.

### GET /v1/catalogue

```bash
curl -s -H 'X-Client-Id: myapp' http://127.0.0.1:8785/v1/catalogue
```

```json
{
  "entries": [
    { "key": "calm", "id": "0123456789abcdef", "name": "Calm",
      "item": { "provider": "global-player", "type": "station", "id": "global_svc_374" },
      "shuffle": null, "artist": null, "art": null }
  ],
  "providers": [
    { "provider": "apple-music", "types": ["playlist", "album", "track"], "search": ["album", "track"] },
    { "provider": "global-player", "types": ["station"], "search": [] }
  ]
}
```

The entries are in the order of the file. `search` lists what each provider can search: `album` and `track` for
`apple-music` when `music.country` is set, otherwise nothing. It is served from what is already held: it never reads
the file or asks Apple.

### GET /v1/search

Apple Music's albums and tracks. **Playlists cannot be searched or looked up** there (that needs a developer account,
which the service does not have): add one to the list by its share link.

```bash
curl -s -G -H 'X-Client-Id: myapp' http://127.0.0.1:8785/v1/search \
  --data-urlencode provider=apple-music --data-urlencode type=album --data-urlencode 'q=some words'
```

```json
{
  "results": [
    { "item": { "provider": "apple-music", "type": "album", "id": "1234567890" }, "name": "An album", "artist": "An artist" }
  ]
}
```

| Parameter | |
|---|---|
| `X-Client-Id` (header) | Required and valid, as for the event stream, so that a web page on the LAN cannot spend Apple's limit. |
| `provider` | `apple-music`. |
| `type` | `album` or `track`. |
| `q` | 1 to 100 characters after trimming, no control characters; or an Apple Music share link (up to 2048). |

At most 25 results, in Apple's order. `artist` may be `null`. A share link as `q` is answered with its one item and
`name` and `artist` `null`: nothing is asked of Apple, and `type` is not used (the link says what it is).

The limit is Apple's, about 20 calls a minute. The service makes one call at a time and at most 10 searches and 5
lookups for the list in any minute. A search waits at most 2 s for its turn, then 503 `busy`. An equal search (same
`type` and words) shares an answer: one already being asked is waited for, and one answered is kept for a day (200 are
kept). Each call has 5 s and 1 MB; no redirect is followed.

| Problem | When |
|---|---|
| 400 `invalid-request` | No valid `X-Client-Id`, a parameter missing, another provider or type, or a bad `q`. |
| 503 `busy` | Its turn did not come within 2 s. |
| 503 `source-unavailable` | Apple did not answer usably (down, slow, 403 or 429, not JSON, too large), or `music.country` is not set; the `detail` says so. |
| 503 `shutting-down` | The service is stopping. |

Neither the words, nor a link, nor an id is logged above debug.

### GET /v1/entries/{key}

The entry's state, in the shape a `state` event carries. 404 `unknown-resource` for a key the list has not got.

### GET /v1/commands

Always empty: the service takes no commands.

### GET /v1/commands/{id}

Always 404 `not-found`.

### GET /v1/events

As the shared shape (needs `X-Client-Id`).

### HEAD /v1/events

As the shared shape.

## What clients must know

1. **A `snapshot` straight after sending `Last-Event-ID` means events were missed.** Replace your local state with
   it. Never merge it into what you have.
2. **A `404` can mean an unknown or expired command id, or an id from before a restart.** Outcomes live for 10
   minutes, and a service restart (a new `epoch`) forgets every command. A 404 on a command you have only just made
   a call for is therefore not a sign the command failed: read the resource's state, or the event stream.
3. **Desired-state commands are idempotent; relative ones are not.** `PUT …/volume`, `PUT …/group-volume`, `mute`,
   `unmute`, `on`,
   `off`, `PUT …/light`, a scene recall, `all-off`, `group`, `ungroup` and a snapshot restore can be repeated
   safely. Even these can end `dropped_stale` (a volume set overtaken by a newer volume write, or a command still
   queued when the service stopped), which a caller using `Prefer: wait` sees as 409 `stale`: that means it was not
   applied, so send it again if it still matters. Do not blindly retry `volume/up`, `volume/down`, `next`, `previous`, `playpause`, `mute/toggle`, `group/toggle`, a Hue
   `toggle`, a Hue brightness up or down, or a play that you cannot tell has not already started.
4. **Topology commands for different rooms run in the order they reach the household's topology lock, which is not
   the order you sent them. The last to run wins.** Two callers regrouping different rooms at once may therefore
   see the later regroup undo the earlier. If order matters, send one `members` play, or wait for one outcome
   (`Prefer: wait`) before sending the next.
5. **A favourite, stream or item play without `members` plays into the room's current group.** Send `"members": []` to
   play on that room alone, or a list to set the group.
6. **Two Sonos behaviours that catch people out.** When the coordinator of a group is the room that **leaves**
   (`ungroup`, or a `members` play that does not list it), Sonos hands playback to another member: the old group
   keeps playing and the room that left goes quiet. And after one of your volume, mute or Hue lighting commands succeeds, an outside change (a
   Sonos or Hue app) is hidden from `desired` for up to 3 seconds (a Sonos `grouping` value is cleared as soon as the
   command succeeds): a device reports a change a moment after the
   command succeeds, so the service keeps the commanded value in `desired` until the report matches it, 3 seconds
   pass, or a later dependent command succeeds. A Hue command that carries a `transitionMs` (`light`, `on`, `off`, `toggle`, `recall`, `all-off`, a brightness up that turns a group on) keeps its value in
   `desired` for the transition plus 3 seconds instead, at most 60 seconds. Any other brightness step starts no window of
   its own: it keeps only what was already settling, for the time it had left. A snapshot restore keeps nothing once it has sent its calls. `reported` is always the truth; if you need to see an outside change
   within that window, read `reported`.

Other things worth knowing:

- Commands answer fast and run later. A 202 means "accepted", not "done". Use `Prefer: wait=N` or the event stream
  to learn the result.
- A device that is offline fails fast: a command to a room or bridge already known to be offline is 503 at once, so
  a caller can give up and not queue behind it. The outcome is authoritative.
- Keys follow device names, so renaming a room or scene in the Sonos or Hue app changes its key unless the owner
  pinned it. Watch for `catalogue-changed`.
- `reported` and `desired` are typed in `openapi.json` as an `anyOf` of the per-kind schemas, and null until the
  device has reported (choose the schema by the resource's path; a state that has gone is `id`, `online` and `gone`
  only). The field lists in this file are the contract for what the schemas leave open. Within `/v1`, fields,
  event types, statuses, resource kinds and problem types may be **added**: ignore what you do not know.

## Versioning

Everything under `/v1` is versioned: `/v1/state`, `/v1/events`, `/v1/catalogue`, `/v1/commands`, every command and
every resource. `/actuator/health` is not. A change inside `/v1` only ever adds: a field, an event type, a status, a
resource kind or a problem type. Removing a field or changing what it means needs `/v2` beside `/v1`.

The committed `sonos-service/openapi.json`, `hue-service/openapi.json` and `music-service/openapi.json` are the published contract, kept in step with the code by
a test that fails when the API changes without the file being regenerated. Before the first `v1.0.0` release a `v0.x` release may still break the API; from
`v1.0.0` the build compares each `openapi.json` with the newest release (`openapi-diff`) and fails on a breaking
change. Each change is recorded in `changelog.d/` and in the release notes, with a breaking one marked.

### External consumers' pacts

Clients that live in other repositories (CineLight and liminal) write a Pact consumer file for the calls
they make, and the file is committed here under `pacts/external/`. `HueExternalPactTest` in hue-service (and
`SonosExternalPactTest` in sonos-service) verifies every file in that folder against the
running service, so a change to this API that breaks a known client fails this repository's build, not the client's
first use.

- **Refreshing a file.** The owner of the client regenerates it in their repository (for CineLight, `./mvnw verify`
  writes `target/pacts/cinelight-hue-service.json`) and copies it over the committed one in a PR here. The file is not
  regenerated by this build, and CI's "delete `pacts/*.json`" step does not touch the folder, so a stale file stays
  until its owner replaces it; a file that no longer verifies is a break to fix on one side or the other.
- **A new provider state.** An interaction's provider state is a state name in the verifier (`HueExternalPactTest` or `SonosExternalPactTest`);
  a client that needs a new one adds it in the same PR as its file.
- **No pact, no pass.** The verifier does not ignore a missing pact (no `@IgnoreNoPactsToVerify`), so removing the
  last file fails the build.

## Operations

Not part of the versioned API, and not checked against `openapi.json`.

- `GET /actuator/health`, `GET /actuator/health/liveness` and `GET /actuator/health/readiness` on each service.
  They report whether the **process** is healthy (command queues running, event loops alive), as `{"status":"UP"}`.
  An unplugged speaker or an offline bridge never makes them DOWN, so do not use them to decide whether a device
  works; read `online` in state. They are exempt from the `Origin` and `Host` checks.
- Nothing else under `/actuator` is exposed, and no endpoint sends CORS headers.
