### Fix — the IPv4 scan in the fixture scanner is a linear walk (Sonar S8786)

`SonosFixtureScanner` finds IPv4 addresses with a character walk instead of a pattern that Sonar flagged as super-linear (java:S8786). It finds the same addresses; a parameterised test compares it with the old pattern on edge cases, and a timeout test covers long runs of dotted digits.
