### CI — actions/setup-java moved to v6

`actions/setup-java` is now v6, on the Node 24 runtime. Temurin downloads are now checked against Adoptium's checksums, and the Maven wrapper distribution is cached apart from the dependency cache. The Adopt distributions v6 removes were never used here (every job uses `temurin`). Dependabot #120.
