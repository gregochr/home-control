### Fixed — an unreliable test of a pause sent while music moves to the relay

The test could read the speaker calls before the pause had run. It now waits for the pause, and a second case covers a pause from a member room. No service behaviour changes.
