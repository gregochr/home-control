#!/usr/bin/env bash
# The container HEALTHCHECK probe, with no JVM and no extra package (the JRE image has bash but no curl): it asks the
# service's own liveness endpoint on 127.0.0.1:${HEALTH_PORT:-8080} over bash's /dev/tcp and exits 0 only on an
# HTTP/1.1 200 status line. Any failure (refused, no answer within 3 s, another status) exits 1.
set -eu

port="${HEALTH_PORT:-8080}"
exec 3<>"/dev/tcp/127.0.0.1/${port}"
printf 'GET /actuator/health/liveness HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n' >&3
read -r -t 3 status <&3
case "${status}" in
  'HTTP/1.1 200'*) exit 0 ;;
  *) exit 1 ;;
esac
