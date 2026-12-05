# syntax=docker/dockerfile:1
# One image definition for every service: pick the Maven module with --build-arg MODULE=<module>.
# The quality gates run in CI (`./mvnw verify`), so the image build only packages.

FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY . .
ARG MODULE
RUN --mount=type=cache,target=/root/.m2 \
    test -n "${MODULE}" \
    && ./mvnw --batch-mode --no-transfer-progress -pl "${MODULE}" -am package \
        -DskipTests -Djacoco.skip=true -Dcheckstyle.skip=true \
    && cp "${MODULE}"/target/"${MODULE}"-*.jar /app.jar

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 --no-create-home app
WORKDIR /app
COPY --from=build /app.jar /app/app.jar
USER 10001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
