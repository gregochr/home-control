### Changed — docs: step 9 plan notes from the review of liminal's pacts

`docs/STEP-9.md`: liminal never deletes a Sonos ramp (it pauses), so `ramp-ending` can't reach it; the `startAt`
window is checked against the platform's `Clock`, and a pact with a past `startAt` takes it from provider state;
the scope of liminal's pacts before 9c and 9d, with its other calls in 9g; and what 9c's and 9d's external pact
tests need (a message target, an `Ongoing` stub, clean-up between interactions).
