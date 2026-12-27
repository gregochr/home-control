### Added — music-service searches Apple Music and names artists (step 12.3c.1)

`GET /v1/search?provider=apple-music&type=album|track&q=` answers with at most 25 items, each with its name and artist,
and answers a share link with its item. It needs `X-Client-Id`. The list's albums and tracks gain their `artist`, and
the catalogue says what can be searched. Both need the new, optional `music.country` in `config.yaml`; without it Apple
is never called. Calls stay within Apple's limit (ADR-0042), and nothing Apple does changes the list or the service's
health. New problem type: `source-unavailable` (503).
