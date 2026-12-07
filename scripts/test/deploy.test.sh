#!/bin/bash
# Tests scripts/deploy.sh with stub gh, docker and curl on PATH, against a throwaway HC_ROOT. Nothing here touches
# Docker, GitHub, GHCR or the network.

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=/dev/null
. "$HERE/helpers.sh"
SCRIPT="$HERE/../deploy.sh"

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

NEW_HEX=$(printf 'a%.0s' $(seq 1 64))
OLD_HEX=$(printf 'b%.0s' $(seq 1 64))
TOKEN_VALUE="stub-token-value-0123"
IMAGE="ghcr.io/gregochr/home-control-hue-service"

# --- stubs ------------------------------------------------------------------

BIN="$WORK/bin"
mkdir -p "$BIN"

cat > "$BIN/gh" <<'STUB'
#!/bin/bash
echo "gh $*" >> "$STUB_LOG"
echo "GH_TOKEN=${GH_TOKEN:-unset}" >> "$STUB_LOG.gh-env"
if [ -n "${STUB_GH_FAIL:-}" ]; then
    echo "verification failed: no matching attestation" >&2
    exit 1
fi
echo "Loaded digest and attestations"
STUB

cat > "$BIN/curl" <<'STUB'
#!/bin/bash
echo "curl $*" >> "$STUB_LOG"
[ -z "${STUB_CURL_FAIL:-}" ]
STUB

# docker: health depends on which image is in the override, so a rollback to the old digest turns healthy.
cat > "$BIN/docker" <<'STUB'
#!/bin/bash
echo "docker $*" >> "$STUB_LOG"
echo "GH_TOKEN=${GH_TOKEN:-unset}" >> "$STUB_LOG.docker-env"
case "$1" in
    info) exit 0 ;;
    buildx) echo "sha256:${STUB_DIGEST_HEX}" ;;
    compose)
        case "$*" in
            *" ps -q "*) echo "cid-${*##* }" ;;
            *" up -d"*)
                if [ -n "${STUB_UP_FIFO:-}" ] && [ ! -e "$STUB_UP_STARTED" ]; then
                    : > "$STUB_UP_STARTED"
                    cat "$STUB_UP_FIFO" > /dev/null
                fi
                # STUB_UP_FAIL_ON: `up -d` fails while the override contains this text.
                if [ -n "${STUB_UP_FAIL_ON:-}" ] && grep -q "$STUB_UP_FAIL_ON" "$HC_ROOT/compose.images.yaml"; then
                    echo "pull access denied" >&2
                    exit 1
                fi
                ;;
            *) ;;
        esac
        ;;
    inspect)
        if grep -q "${STUB_BAD_HEX:-none}" "$HC_ROOT/compose.images.yaml"; then
            # The first read is the recorded baseline; STUB_BAD_AFTER_FIRST is what every later read shows.
            echo x >> "$STUB_LOG.inspects"
            if [ -n "${STUB_BAD_AFTER_FIRST:-}" ] && [ "$(wc -l < "$STUB_LOG.inspects")" -gt 1 ]; then
                echo "$STUB_BAD_AFTER_FIRST"
            else
                echo "${STUB_BAD_STATE:-running unhealthy 0}"
            fi
        else
            echo "running healthy 0"
        fi
        ;;
esac
STUB
chmod +x "$BIN"/gh "$BIN"/curl "$BIN"/docker

# flock and jq are the real ones: the lock and the JSON handling are part of what is under test. A missing flock
# fails the run; it is never skipped.
if ! command -v flock >/dev/null 2>&1; then
    echo "flock is required to run this test (Ubuntu: util-linux; macOS: brew install flock)"
    exit 1
fi
if ! command -v jq >/dev/null 2>&1; then
    echo "jq is required to run this test"
    exit 1
fi

# --- harness ----------------------------------------------------------------

# new_case: a fresh root with the files the script needs.
new_case() {
    CASE=$(mktemp -d "$WORK/case.XXXXXX")
    export HC_ROOT="$CASE/root"
    mkdir -p "$HC_ROOT/secrets"
    echo "services: {}" > "$HC_ROOT/compose.yaml"
    echo "home: {}" > "$HC_ROOT/config.yaml"
    printf '%s\n' "$TOKEN_VALUE" > "$HC_ROOT/secrets/gh-token"
    export STUB_LOG="$CASE/stub.log"
    : > "$STUB_LOG"
    export STUB_DIGEST_HEX="$NEW_HEX"
    export HC_POLL_INTERVAL=0.1
    export HC_HEALTH_TIMEOUT=1
    unset STUB_GH_FAIL STUB_CURL_FAIL STUB_BAD_HEX STUB_BAD_STATE STUB_BAD_AFTER_FIRST STUB_UP_FAIL_ON
}

# run_deploy ARGS...: OUT is stdout and stderr together, RC the exit code.
run_deploy() {
    OUT=$(PATH="$BIN:$PATH" bash "$SCRIPT" "$@" 2>&1)
    RC=$?
}

# release_with_current VERSION HEX: a release.json as a previous successful deploy would have left it.
release_with_current() {
    jq -n --arg v "$1" --arg ref "$IMAGE@sha256:$2" \
        '{current: {version: $v, deployedAt: "2026-12-01T00:00:00Z", images: {"hue-service": $ref}}, previous: null}' \
        > "$HC_ROOT/release.json"
}

# --- happy path -------------------------------------------------------------

echo "happy path"
new_case
release_with_current v0.9.0 "$OLD_HEX"
run_deploy v1.0.0
assert_eq "a healthy deploy exits 0" "0" "$RC"
assert_contains "it says the version is live" "$OUT" "v1.0.0 is live"
assert_file_has "it verifies the attestation of the digest" "$STUB_LOG" \
    "gh attestation verify oci://$IMAGE@sha256:$NEW_HEX --repo gregochr/home-control --signer-workflow gregochr/home-control/.github/workflows/image.yml"
assert_file_has "the override pins the image by digest" "$HC_ROOT/compose.images.yaml" "image: $IMAGE@sha256:$NEW_HEX"
assert_file_lacks "the override has no tag" "$HC_ROOT/compose.images.yaml" ":v1.0.0"
assert_file_has "it brings the stack up" "$STUB_LOG" "up -d"
assert_eq "release.json current is the new version" "v1.0.0" "$(jq -r .current.version "$HC_ROOT/release.json")"
assert_eq "release.json current has the new digest" "$IMAGE@sha256:$NEW_HEX" \
    "$(jq -r '.current.images["hue-service"]' "$HC_ROOT/release.json")"
assert_eq "release.json previous is the old version" "v0.9.0" "$(jq -r .previous.version "$HC_ROOT/release.json")"
assert_file_has "it recorded the RestartCount" "$STUB_LOG" "docker inspect"
assert_file_has "it probed the liveness endpoint" "$STUB_LOG" "http://127.0.0.1:8782/actuator/health/liveness"
if flock -n "$HC_ROOT/deploy.lock" true; then ok "the lock is released"; else bad "the lock is still held"; fi

echo "the token"
assert_file_has "gh got the token in its environment" "$STUB_LOG.gh-env" "GH_TOKEN=$TOKEN_VALUE"
assert_file_lacks "docker never saw the token" "$STUB_LOG.docker-env" "$TOKEN_VALUE"
assert_not_contains "stdout does not show the token" "$OUT" "$TOKEN_VALUE"
assert_file_lacks "no command line carries the token" "$STUB_LOG" "$TOKEN_VALUE"

echo "first deploy, no release.json"
new_case
run_deploy v1.0.0
assert_eq "a first deploy exits 0" "0" "$RC"
assert_eq "release.json previous is null" "null" "$(jq -c .previous "$HC_ROOT/release.json")"

# --- attestation failure ----------------------------------------------------

echo "attestation failure"
new_case
release_with_current v0.9.0 "$OLD_HEX"
cp "$HC_ROOT/release.json" "$CASE/release.before"
export STUB_GH_FAIL=1
run_deploy v1.0.0
assert_eq "a failed attestation exits non-zero" "1" "$RC"
assert_contains "it says nothing was changed" "$OUT" "nothing was changed"
assert_file_missing "no override is written" "$HC_ROOT/compose.images.yaml"
assert_eq "release.json is untouched" "$(cat "$CASE/release.before")" "$(cat "$HC_ROOT/release.json")"
assert_file_lacks "compose is never run" "$STUB_LOG" "compose"
if flock -n "$HC_ROOT/deploy.lock" true; then ok "the lock is released"; else bad "the lock is still held"; fi

# --- health timeout, rollback -----------------------------------------------

echo "health timeout rolls back"
new_case
release_with_current v0.9.0 "$OLD_HEX"
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="running starting 0"
run_deploy v1.0.0
assert_eq "a timeout exits non-zero" "1" "$RC"
assert_contains "it reports the timeout" "$OUT" "not healthy after 1s"
assert_contains "it rolls back" "$OUT" "rolling back to v0.9.0"
assert_contains "the rollback is healthy" "$OUT" "rolled back to v0.9.0, which is healthy"
assert_file_has "the override is back on the old digest" "$HC_ROOT/compose.images.yaml" "sha256:$OLD_HEX"
assert_file_lacks "the new digest is gone from the override" "$HC_ROOT/compose.images.yaml" "sha256:$NEW_HEX"
assert_eq "release.json still names the old release" "v0.9.0" "$(jq -r .current.version "$HC_ROOT/release.json")"

echo "an unhealthy container fails at once"
new_case
release_with_current v0.9.0 "$OLD_HEX"
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="running unhealthy 0"
export HC_HEALTH_TIMEOUT=30
run_deploy v1.0.0
assert_eq "unhealthy exits non-zero" "1" "$RC"
assert_contains "it names the state" "$OUT" "health unhealthy"
assert_not_contains "it did not wait out the timeout" "$OUT" "not healthy after"
assert_contains "it rolls back" "$OUT" "rolling back to v0.9.0"

echo "a restart is a failure"
new_case
release_with_current v0.9.0 "$OLD_HEX"
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="running starting 0"
export STUB_BAD_AFTER_FIRST="running healthy 3"
run_deploy v1.0.0
assert_eq "a restart exits non-zero" "1" "$RC"
assert_contains "it reports the restart" "$OUT" "restarted (0 -> 3)"

echo "nothing to roll back to"
new_case
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="exited unhealthy 0"
run_deploy v1.0.0
assert_eq "a failed first deploy exits non-zero" "1" "$RC"
assert_contains "it says there is nothing to roll back to" "$OUT" "nothing to roll back to"
assert_file_has "it stops the containers" "$STUB_LOG" "compose --project-directory"
assert_file_has "the stop is a compose stop" "$STUB_LOG" " stop"
assert_file_missing "no release.json is written" "$HC_ROOT/release.json"

# --- compose up fails ---------------------------------------------------------

echo "compose up fails, with a previous release"
new_case
release_with_current v0.9.0 "$OLD_HEX"
export STUB_UP_FAIL_ON="sha256:$NEW_HEX"
run_deploy v1.0.0
assert_eq "a failed up exits non-zero" "1" "$RC"
assert_contains "it reports the failed up" "$OUT" "docker compose up -d failed"
assert_contains "it rolls back" "$OUT" "rolling back to v0.9.0"
assert_contains "the rollback is healthy" "$OUT" "rolled back to v0.9.0, which is healthy"
assert_file_has "the override is restored to the previous digest" "$HC_ROOT/compose.images.yaml" "sha256:$OLD_HEX"
assert_file_lacks "the new digest is gone from the override" "$HC_ROOT/compose.images.yaml" "sha256:$NEW_HEX"
assert_eq "release.json still names the old release" "v0.9.0" "$(jq -r .current.version "$HC_ROOT/release.json")"

echo "compose up fails, with no previous release"
new_case
export STUB_UP_FAIL_ON="sha256:$NEW_HEX"
run_deploy v1.0.0
assert_eq "a failed first up exits non-zero" "1" "$RC"
assert_contains "it says there was nothing to roll back to" "$OUT" "nothing to roll back to"
assert_file_has "it stops the containers" "$STUB_LOG" " stop"
assert_file_missing "no release.json is written" "$HC_ROOT/release.json"

echo "compose up fails during the rollback too"
new_case
release_with_current v0.9.0 "$OLD_HEX"
export STUB_UP_FAIL_ON="sha256:"
run_deploy v1.0.0
assert_eq "both ups failing exits non-zero" "1" "$RC"
assert_contains "it says to fix it by hand" "$OUT" "fix this by hand"

# --- lock -------------------------------------------------------------------

echo "lock held by a running deploy"
# The first deploy blocks inside `compose up -d` on a fifo (STUB_UP_FIFO); the second starts while it holds the lock.
new_case
mkfifo "$CASE/up.fifo"
export STUB_UP_FIFO="$CASE/up.fifo"
export STUB_UP_STARTED="$CASE/up.started"
(PATH="$BIN:$PATH" bash "$SCRIPT" v1.0.0 > "$CASE/first.out" 2>&1; echo $? > "$CASE/first.rc") &
FIRST=$!
# Wait on a condition, not a delay: the stub creates this file once the first deploy is inside `up -d`.
while [ ! -e "$STUB_UP_STARTED" ]; do :; done
override_before=$(cat "$HC_ROOT/compose.images.yaml")
lookups_before=$(grep -c imagetools "$STUB_LOG")
run_deploy v1.0.1
assert_eq "a second deploy exits non-zero" "1" "$RC"
assert_contains "it says another deploy is running" "$OUT" "another deploy is running"
assert_eq "it looked nothing up" "$lookups_before" "$(grep -c imagetools "$STUB_LOG")"
assert_eq "it left the override alone" "$override_before" "$(cat "$HC_ROOT/compose.images.yaml")"
assert_file_missing "it wrote no release.json" "$HC_ROOT/release.json"
echo go > "$STUB_UP_FIFO"
wait "$FIRST"
assert_eq "the first deploy still succeeds" "0" "$(cat "$CASE/first.rc")"
assert_eq "release.json is the first deploy's" "v1.0.0" "$(jq -r .current.version "$HC_ROOT/release.json")"
run_deploy v1.0.2
assert_eq "the lock is free once the first deploy has exited" "0" "$RC"
unset STUB_UP_FIFO STUB_UP_STARTED

# --- arguments and preconditions --------------------------------------------

echo "bad arguments"
new_case
for bad in 1.0.0 v1.0 latest "v1.0.0-rc1" "v1.0.0; rm -rf /"; do
    run_deploy "$bad"
    assert_eq "'$bad' is rejected with usage" "2" "$RC"
done
run_deploy
assert_eq "no argument is rejected" "2" "$RC"
run_deploy v1.0.0 v1.0.1
assert_eq "two arguments are rejected" "2" "$RC"
assert_file_lacks "nothing ran" "$STUB_LOG" "docker"
assert_file_missing "no override is written" "$HC_ROOT/compose.images.yaml"
assert_file_missing "no lock is left" "$HC_ROOT/deploy.lock"

echo "missing token file"
new_case
rm "$HC_ROOT/secrets/gh-token"
run_deploy v1.0.0
assert_eq "a missing token file exits non-zero" "1" "$RC"
assert_contains "it points at the setup doc" "$OUT" "docs/SETUP.md"
assert_file_missing "no override is written" "$HC_ROOT/compose.images.yaml"

echo "docker not usable"
new_case
cat > "$WORK/nodocker" <<'STUB'
#!/bin/bash
exit 1
STUB
mkdir -p "$CASE/bin"
cp "$WORK/nodocker" "$CASE/bin/docker"
chmod +x "$CASE/bin/docker"
OUT=$(PATH="$CASE/bin:$BIN:$PATH" bash "$SCRIPT" v1.0.0 2>&1)
RC=$?
assert_eq "an unusable docker exits non-zero" "1" "$RC"
assert_contains "it says what needs root" "$OUT" "Needs root, the owner's step"

finish_tests
