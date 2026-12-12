### Added — Sonos artwork proxy (`GET /v1/rooms/{room}/art`, `GET /v1/favourites/{alias}/art`)

sonos-service now serves the artwork of what a room plays and of a favourite, fetched from the speaker so a client
never learns a speaker's address. Room state (`reported.art`) and the catalogue's favourites carry an opaque keyed id
of the art, which is also the `ETag`; a client revalidates with `If-None-Match` and a 304 costs no speaker traffic.
The service fetches only from known speakers on its own subnet (never the tailnet, never its own address), follows
no redirect, accepts only JPEG and PNG whose header and bytes agree and whose size is bounded, and runs at most four
fetches at once and one per speaker, with a small cache and a single flight. Every art response, errors included,
carries `Cross-Origin-Resource-Policy: same-origin`, `X-Content-Type-Options: nosniff` and a sandbox
`Content-Security-Policy`. Also: `busy` (503) is a new problem type, `platform-core` gains `media.ImageType`, and
the starter has a test that every problem is `application/problem+json` whatever the `Accept` header says.
