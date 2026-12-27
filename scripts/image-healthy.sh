#!/bin/bash
# ============================================================================
# Starts a built image and requires it to become healthy (.github/workflows/image.yml; docs/DEVELOPMENT.md).
# The tests run with the test classpath, so an app whose packaged jar lacks a library passes them all and then fails
# to start. This starts what was actually built.
#
#   scripts/image-healthy.sh IMAGE SERVICE
#
# The container is limited as compose.yaml limits it (read-only root, tmpfs, memory, CPUs, no capabilities), gets a
# config.yaml made from config.example.yaml and, for hue-service, a made-up app key. No device answers: liveness must
# not need one. It is NOT put on the host's network, so that a run on the owner's LAN finds no real speaker.
#
# Waits on the image's own HEALTHCHECK, gives up at once if the container stops, prints its last log lines on failure
# and removes the container it created, and nothing else. HEALTH_LIMIT (seconds, 180) and HEALTH_POLL (seconds, 2)
# may be set.
# ============================================================================

set -euo pipefail

usage="usage: $0 IMAGE sonos-service|hue-service|deck-adapter|admin-app|music-service"
[ "$#" -eq 2 ] || { echo "$usage" >&2; exit 2; }
image="$1"
service="$2"
case "$service" in
    sonos-service | hue-service | deck-adapter | admin-app | music-service) ;;
    *) echo "$usage" >&2; exit 2 ;;
esac

limit="${HEALTH_LIMIT:-180}"
poll="${HEALTH_POLL:-2}"
root="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
container=""

cleanup() {
    if [ -n "$container" ]; then
        docker rm --force "$container" > /dev/null 2>&1 || echo "could not remove container $container" >&2
    fi
    rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

fail() {
    echo "FAILED: $service: $1" >&2
    if [ -n "$container" ]; then
        echo "--- last log lines ---" >&2
        docker logs --tail 40 "$container" >&2 || true
    fi
    exit 1
}

# compose.yaml sets no user: the image's own is what runs on the box, and it must not be root.
user="$(docker image inspect --format '{{.Config.User}}' "$image")" || fail "no image $image"
[ "$user" = "10001" ] || fail "the image runs as '$user', not as uid 10001"

# The container's user is not the one running this script, so everything it reads is world-readable.
# The bridge id's placeholder is not hex. Without a country music-service never calls Apple.
sed -e 's/001788fffeXXXXXX/001788fffe000000/' -e '/^  country: /d' "$root/config.example.yaml" > "$work/config.yaml"
chmod 0755 "$work"
chmod 0644 "$work/config.yaml"

mounts=(--mount "type=bind,source=$work/config.yaml,target=/config/config.yaml,readonly")
case "$service" in
    hue-service)
        printf '%s\n' "made-up-key-for-the-image-check-0000000" > "$work/hue.app-key"
        chmod 0644 "$work/hue.app-key"
        mounts+=(--mount "type=bind,source=$work/hue.app-key,target=/run/secrets/hue.app-key,readonly")
        ;;
    music-service)
        mkdir "$work/music"
        cp "$root/music.example.yaml" "$work/music/music.yaml"
        chmod 0755 "$work/music"
        chmod 0644 "$work/music/music.yaml"
        mounts+=(--mount "type=bind,source=$work/music,target=/music,readonly")
        ;;
esac

container="$(docker create --read-only --tmpfs /tmp --memory 512m --pids-limit 512 --cpus 1 --cap-drop ALL \
    --security-opt no-new-privileges:true --env SPRING_CONFIG_IMPORT=file:/config/config.yaml \
    "${mounts[@]}" "$image")" || fail "the container could not be created"
docker start "$container" > /dev/null || fail "the container could not be started"

deadline=$((SECONDS + limit))
while :; do
    state="$(docker inspect --format \
        '{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$container")" \
        || fail "the container cannot be inspected"
    case "$state" in
        "running healthy")
            echo "ok: $service is healthy"
            exit 0
            ;;
        "running none") fail "the image has no HEALTHCHECK" ;;
        "running unhealthy") fail "the container is unhealthy" ;;
        "running "*) ;;
        *) fail "the container stopped (${state%% *})" ;;
    esac
    [ "$SECONDS" -lt "$deadline" ] || fail "not healthy within ${limit}s"
    sleep "$poll"
done
