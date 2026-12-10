### Changed — docs: the H5 design review's docs follow-ups (H5.4)

- **ADR-0008 is amended (D14).** Every occurrence carries a `name`, and `catalogue-changed` is a platform constant. An occurrence a client must not miss across a reconnect is also recorded in state.
- **PLAN §8 now matches the build.**
  - The Hue fake is a JDK `HttpsServer`, not okhttp's mockwebserver.
  - The weekly full PIT run and the tag on the real SSDP socket test are marked as planned (D21), not done.
- **PLAN §10 gains the H5 outcome.** It lists the H6a–H6e PRs and the before-v1 decisions, each attached to the step that needs it.
- **STEP-5 §5c widens the message pacts (D7).** They now cover a succeeded command event and the status resource going offline in both services, plus a Sonos room that has gone.
- **The `KeyResolver`/`CatalogueDiff` nit moves to decision D11.**
