### Added — the follower passes on the service's time, and can read headers only

`StreamHandler.heardUpTo` is given the time of a `:ts` comment. The follower's read limits are settings: the largest
event is the parser's own limit, and a header-only reading leaves `data` to the handler to judge,
with the envelope's nesting limited to 100,000 levels and no table kept of its names. The deck reads as
before.
