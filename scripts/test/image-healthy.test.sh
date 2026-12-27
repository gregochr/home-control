#!/bin/bash
# Tests scripts/image-healthy.sh with a stubbed docker: it needs no Docker.

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=/dev/null
. "$HERE/helpers.sh"
SCRIPT="$HERE/../image-healthy.sh"

ROOT=$(mktemp -d)
trap 'rm -rf "$ROOT"' EXIT
mkdir "$ROOT/bin"

# The stub logs each call, and at create copies what was mounted. Each inspect of the container takes the next line of
# $STUB_DIR/states, and repeats the last.
cat > "$ROOT/bin/docker" <<'STUB'
#!/bin/bash
echo "$*" >> "$STUB_DIR/calls"
case "$1" in
    image) [ -f "$STUB_DIR/no-image" ] && exit 1; cat "$STUB_DIR/user" ;;
    create)
        [ -f "$STUB_DIR/create-fails" ] && exit 1
        for arg in "$@"; do
            case "$arg" in
                type=bind,source=*)
                    source="${arg#type=bind,source=}"
                    cp -R "${source%%,*}" "$STUB_DIR/mounted-$(basename "${source%%,*}")"
                    ;;
            esac
        done
        echo "cid-of-this-run"
        ;;
    start) [ ! -f "$STUB_DIR/start-fails" ] ;;
    inspect)
        head -n 1 "$STUB_DIR/states"
        if [ "$(wc -l < "$STUB_DIR/states")" -gt 1 ]; then
            sed 1d "$STUB_DIR/states" > "$STUB_DIR/rest" && mv "$STUB_DIR/rest" "$STUB_DIR/states"
        fi
        ;;
    logs) echo "the last log line of the app" ;;
    rm) ;;
esac
STUB
chmod +x "$ROOT/bin/docker"

# setup STATE...: a fresh stub whose inspects answer with these, in turn.
setup() {
    export STUB_DIR="$ROOT/stub"
    rm -rf "$STUB_DIR"
    mkdir "$STUB_DIR"
    : > "$STUB_DIR/calls"
    echo 10001 > "$STUB_DIR/user"
    printf '%s\n' "$@" > "$STUB_DIR/states"
}

# check SERVICE [LIMIT]: runs the script; sets OUT and RC.
check() {
    OUT=$(PATH="$ROOT/bin:$PATH" HEALTH_LIMIT="${2:-60}" HEALTH_POLL=0 /bin/bash "$SCRIPT" an-image:ci "$1" 2>&1)
    RC=$?
}

calls() {
    cat "$STUB_DIR/calls"
}

count() {
    grep -c "^$1 " "$STUB_DIR/calls"
}

echo "healthy after a while: passes, and removes its own container"
setup "running starting" "running starting" "running healthy"
check admin-app
assert_eq "passes" 0 "$RC"
assert_eq "asked until healthy" 3 "$(count inspect)"
assert_eq "removes exactly the container it created" "rm --force cid-of-this-run" "$(grep '^rm ' "$STUB_DIR/calls")"
assert_not_contains "no log on success" "$OUT" "last log line"
run=$(grep '^create ' "$STUB_DIR/calls")
for flag in "--read-only" "--tmpfs /tmp" "--memory 512m" "--pids-limit 512" "--cpus 1" "--cap-drop ALL" \
    "--security-opt no-new-privileges:true" "--env SPRING_CONFIG_IMPORT=file:/config/config.yaml" \
    "target=/config/config.yaml,readonly"; do
    assert_contains "created with $flag" "$run" "$flag"
done
assert_not_contains "not on the host's network" "$run" "--network"
assert_not_contains "no secret for admin-app" "$run" "hue.app-key,"
assert_not_contains "no music folder for admin-app" "$run" "target=/music"
assert_file_has "the bridge id is hex" "$STUB_DIR/mounted-config.yaml" "001788fffe000000"
assert_eq "no placeholder is left" 0 "$(grep -c XXXXXX "$STUB_DIR/mounted-config.yaml")"
assert_eq "no country, so Apple is never called" 0 "$(grep -c '^  country:' "$STUB_DIR/mounted-config.yaml")"

echo "hue-service gets a made-up key, music-service its folder"
setup "running healthy"
check hue-service
assert_eq "passes" 0 "$RC"
assert_contains "the secret is mounted" "$(calls)" "target=/run/secrets/hue.app-key,readonly"
assert_file_has "and it is made up" "$STUB_DIR/mounted-hue.app-key" "made-up-key"
setup "running healthy"
check music-service
assert_eq "passes" 0 "$RC"
assert_contains "the folder is mounted" "$(calls)" "target=/music,readonly"
assert_eq "with the example list" "$(cat "$HERE/../../music.example.yaml")" "$(cat "$STUB_DIR/mounted-music/music.yaml")"

echo "a container that stops fails at once, with its log"
setup "running starting" "exited starting" "running healthy"
check admin-app
assert_eq "fails" 1 "$RC"
assert_eq "no further question" 2 "$(count inspect)"
assert_contains "says it stopped" "$OUT" "stopped (exited)"
assert_contains "prints the log" "$OUT" "the last log line of the app"
assert_contains "removes it" "$(calls)" "rm --force cid-of-this-run"

echo "a restarting container has stopped too"
setup "restarting starting"
check admin-app
assert_eq "fails" 1 "$RC"

echo "unhealthy, or no HEALTHCHECK: fails"
setup "running unhealthy"
check deck-adapter
assert_eq "fails" 1 "$RC"
assert_contains "says so" "$OUT" "unhealthy"
setup "running none"
check deck-adapter
assert_eq "fails" 1 "$RC"
assert_contains "says so" "$OUT" "no HEALTHCHECK"

echo "never healthy: gives up at the limit"
setup "running starting"
check sonos-service 0
assert_eq "fails" 1 "$RC"
assert_contains "says so" "$OUT" "not healthy within 0s"
assert_contains "removes it" "$(calls)" "rm --force cid-of-this-run"

echo "an image that runs as root, or is not there, is not started"
setup "running healthy"
echo "" > "$STUB_DIR/user"
check admin-app
assert_eq "fails" 1 "$RC"
assert_eq "nothing created" 0 "$(count create)"
setup "running healthy"
: > "$STUB_DIR/no-image"
check admin-app
assert_eq "fails" 1 "$RC"
assert_eq "nothing removed" 0 "$(count rm)"

echo "a container that cannot be created or started"
setup "running healthy"
: > "$STUB_DIR/create-fails"
check admin-app
assert_eq "fails" 1 "$RC"
assert_eq "nothing to remove" 0 "$(count rm)"
setup "running healthy"
: > "$STUB_DIR/start-fails"
check admin-app
assert_eq "fails" 1 "$RC"
assert_contains "the created one is removed" "$(calls)" "rm --force cid-of-this-run"

echo "a wrong use"
setup "running healthy"
check no-such-service
assert_eq "refused" 2 "$RC"
assert_eq "docker is not called" "" "$(calls)"

finish_tests
