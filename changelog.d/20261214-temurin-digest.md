### Changed — Temurin base images refreshed

The `eclipse-temurin:25-jdk` and `25-jre` digests in every Dockerfile move to Adoptium's latest rebuild. On linux/amd64, the box's architecture, the JDK is unchanged at 25.0.5.1+2; only the multi-architecture index moved. Dependabot #118.
