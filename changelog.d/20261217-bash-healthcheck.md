### Ops — the container healthcheck is a bash probe, not a JVM

The image `HEALTHCHECK` and the compose healthcheck now run `/opt/healthcheck/probe.sh` (`docker/healthcheck.sh`), which
asks `/actuator/health/liveness` over bash's `/dev/tcp` and passes only on `HTTP/1.1 200`, so no JVM starts every 10 s.
`docker/Healthcheck.java` and its `javac` step are gone. Liveness only, `HEALTH_PORT` defaulting to 8080, as before.
