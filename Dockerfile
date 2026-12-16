# syntax=docker/dockerfile:1
# One image definition for every service. Build with --build-arg MODULE=<module> --build-arg PORT=<server port>
# (PORT only tells the HEALTHCHECK where to probe; the service reads its real port from config.yaml).
# The quality gates run in CI (`./mvnw verify`), so the image build only packages. Base images are pinned by digest;
# Dependabot keeps them current.

# Maven's cache from outside the build: CI passes the warmed ~/.m2 (repository and wrapper only, never settings or
# credentials) with `--build-context m2=<dir>`, so the build does not download from Maven Central in a burst. Without
# the flag this stage is empty and Maven downloads as before (a local `docker build`, or a cold cache), with the
# retries in .mvn/maven.config. It only feeds the build stage; nothing of it reaches the final image.
FROM scratch AS m2

FROM eclipse-temurin:25-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS build
COPY --from=m2 / /root/.m2/
WORKDIR /src
ARG MODULE
RUN test -n "${MODULE}"

# Layer 1: only the poms, so dependencies are re-downloaded when a pom changes, not when source does.
COPY .mvn .mvn
COPY mvnw ./
COPY --parents pom.xml */pom.xml ./
# The poms alone cannot build the reactor's own modules, so dependency:resolve and go-offline fail on them (platform-core
# is in no repository yet). Compiling the pom-only tree needs no sources, resolves every dependency (test scope
# included) and the reactor's test-jar from the reactor, and resolve-plugins fetches the packaging plugins.
RUN ./mvnw --batch-mode --no-transfer-progress -pl "${MODULE}" -am test-compile dependency:resolve-plugins \
        -DskipTests -Djacoco.skip=true -Dcheckstyle.skip=true -Dspotbugs.skip=true

# Layer 2: the source. Each module sets <finalName>app</finalName>.
COPY . .
RUN ./mvnw --batch-mode --no-transfer-progress -pl "${MODULE}" -am package \
        -DskipTests -Djacoco.skip=true -Dcheckstyle.skip=true -Dspotbugs.skip=true \
    && java -Djarmode=tools -jar "${MODULE}/target/app.jar" extract --layers --destination /extracted \
    && javac -d /healthcheck docker/Healthcheck.java

FROM eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a
ARG PORT
RUN test -n "${PORT}" && useradd --system --uid 10001 --no-create-home app
ENV HEALTH_PORT=${PORT}
WORKDIR /app
# Spring Boot's layers, least-changing first.
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
COPY --from=build /healthcheck /opt/healthcheck
USER 10001
# The JRE image has no curl, hence the small Java probe. 60 s covers a slow start on the Mac mini.
HEALTHCHECK --start-period=60s --interval=10s --timeout=5s --retries=3 \
    CMD ["java", "-Xmx32m", "-XX:TieredStopAtLevel=1", "-cp", "/opt/healthcheck", "Healthcheck"]
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-XX:+UseCompactObjectHeaders", "-jar", "/app/app.jar"]
