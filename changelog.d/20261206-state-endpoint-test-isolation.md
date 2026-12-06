### Fixed — StateEndpointTest no longer depends on test class order

`StateEndpointTest` asserts the exact state of `lamps/desk` and `lamps/hall`, but it shared a cached Spring context with classes that issue commands. A command left `desired` set on `lamps/hall` (settling ends only on its 3 s cap and the manual clock never advances), so the test failed or passed by class order. It now takes its own clean context with `@DirtiesContext(BEFORE_CLASS)`, as `CommandListingTest` does. Test-only change.
