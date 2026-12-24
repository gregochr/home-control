### Fixed — a speaker coming back is let in by the radio relay

A speaker that returns to the household can connect to the relay before the service has heard that it is back. It was
closed with no answer and nothing logged, which may be how a stereo pair's music stopped for good. The relay now admits
any speaker's address it has seen since start-up, waits up to 2 s for one it has not, and warns when it turns one away
(`docs/STEP-11.md` section 4).
