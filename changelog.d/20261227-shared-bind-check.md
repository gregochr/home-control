### Changed — the loopback bind check is shared

`BindCheck` moved from admin-app to `platform-core`, and its two listeners to the `web.bind` package of the starter, so
the history app (13b) can use the same guarantee. admin-app behaves as before. The listeners are opt-in: the device
services do not use them.
