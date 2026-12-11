### Added — `pinned` in both catalogues (8.1)

Every catalogue entry (Sonos rooms and favourites; Hue rooms, zones, scenes and lights) now carries `pinned`: `true`
when its key came from a pin in the service's config, `false` when the key was derived from the name and so changes
with it. A Sonos sleeping room listed because a pin names it is always pinned. Additive: `openapi.json` and
`docs/API.md` are updated. A pin that matched nothing is still listed in `unresolved`.
