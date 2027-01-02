### Changed — the stream follower is its own module, platform-client (13a.2)

deck-adapter's `follow` package moved to a new library, `platform-client`, for the history app to use, with no change
of logic. It depends on `platform-core` only; its test jar holds the fake event server and the helpers that went with
it. It has its own architecture rules, coverage gate and PIT shard. The follower's logger names are now
`org.gregochr.home.platform.client.follow.StreamLoop` and `...StreamSink`.
