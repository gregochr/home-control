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
ALL_MODULES="sonos-service hue-service deck-adapter admin-app music-service"
read -ra ALL_MODULE_LIST <<< "$ALL_MODULES"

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
            *" ps -q "*)
                # A container exists for a module the override names, or that STUB_RUNNING lists.
                m="${*: -1}"
                if grep -q "^  $m:" "$HC_ROOT/compose.images.yaml" 2>/dev/null || [[ " ${STUB_RUNNING:-} " == *" $m "* ]]; then
                    echo "cid-$m"
                fi
                ;;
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
        # STUB_BLANK_CALL=n: the nth inspect prints nothing (a docker that could not answer).
        if [ -n "${STUB_BLANK_CALL:-}" ]; then
            echo x >> "$STUB_LOG.blank-count"
            if [ "$(wc -l < "$STUB_LOG.blank-count")" -eq "$STUB_BLANK_CALL" ]; then
                echo ""
                exit 0
            fi
        fi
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

# new_case: a fresh root with the files the script needs. Most cases deploy hue-service alone (HC_MODULES) so that
# one module's behaviour is easy to read; new_case_all leaves HC_MODULES unset, which is the script's real default.
new_case() {
    CASE=$(mktemp -d "$WORK/case.XXXXXX")
    export HC_ROOT="$CASE/root"
    mkdir -p "$HC_ROOT/secrets" "$HC_ROOT/music"
    echo "services: {}" > "$HC_ROOT/compose.yaml"
    echo "home: {}" > "$HC_ROOT/config.yaml"
    printf '%s\n' "$TOKEN_VALUE" > "$HC_ROOT/secrets/gh-token"
    export STUB_LOG="$CASE/stub.log"
    : > "$STUB_LOG"
    export STUB_DIGEST_HEX="$NEW_HEX"
    export HC_POLL_INTERVAL=0.1
    export HC_HEALTH_TIMEOUT=1
    unset STUB_GH_FAIL STUB_CURL_FAIL STUB_BAD_HEX STUB_BAD_STATE STUB_BAD_AFTER_FIRST STUB_UP_FAIL_ON STUB_RUNNING STUB_BLANK_CALL
    export HC_MODULES="hue-service"
}

new_case_all() {
    new_case
    unset HC_MODULES
}

# run_deploy ARGS...: OUT is stdout and stderr together, RC the exit code.
run_deploy() {
    OUT=$(PATH="$BIN:$PATH" bash "$SCRIPT" "$@" 2>&1)
    RC=$?
}

# release_with_current VERSION HEX [MODULE...]: a release.json as a previous successful deploy would have left it,
# for hue-service alone unless modules are named.
release_with_current() {
    local version="$1" hex="$2" module images="{}"
    shift 2
    [ "$#" -gt 0 ] || set -- hue-service
    for module in "$@"; do
        images=$(jq -c --arg m "$module" --arg ref "ghcr.io/gregochr/home-control-$module@sha256:$hex" \
            '. + {($m): $ref}' <<< "$images")
    done
    jq -n --arg v "$version" --argjson images "$images" \
        '{current: {version: $v, deployedAt: "2026-12-01T00:00:00Z", images: $images}, previous: null}' \
        > "$HC_ROOT/release.json"
}

# up_lines: how many times the stub saw `compose up -d`; last_up: the final such line's arguments.
up_lines() { grep -c ' up -d' "$STUB_LOG"; }
last_up() { grep ' up -d' "$STUB_LOG" | tail -n 1 | sed 's/.* up -d//'; }

# --- happy path -------------------------------------------------------------

echo "happy path, all five modules (the default)"
new_case_all
release_with_current v0.9.0 "$OLD_HEX"
run_deploy v1.0.0
assert_eq "a healthy deploy exits 0" "0" "$RC"
assert_contains "it says the version is live" "$OUT" "v1.0.0 is live"
for module in $ALL_MODULES; do
    ref="ghcr.io/gregochr/home-control-$module@sha256:$NEW_HEX"
    assert_file_has "it verifies the attestation of $module's digest" "$STUB_LOG" \
        "gh attestation verify oci://$ref --repo gregochr/home-control --signer-workflow gregochr/home-control/.github/workflows/image.yml"
    assert_file_has "the override pins $module by digest" "$HC_ROOT/compose.images.yaml" "image: $ref"
    assert_eq "release.json current has $module's digest" "$ref" "$(jq -r --arg m "$module" '.current.images[$m]' "$HC_ROOT/release.json")"
done
assert_eq "release.json current holds exactly five images" "5" "$(jq '.current.images | length' "$HC_ROOT/release.json")"
assert_eq "the override holds exactly five images" "5" "$(grep -c 'image:' "$HC_ROOT/compose.images.yaml")"
assert_eq "the one up -d names all five modules" " $ALL_MODULES" "$(last_up)"
assert_file_lacks "the override has no tag" "$HC_ROOT/compose.images.yaml" ":v1.0.0"
assert_file_has "it brings the stack up" "$STUB_LOG" "up -d"
assert_eq "release.json current is the new version" "v1.0.0" "$(jq -r .current.version "$HC_ROOT/release.json")"
assert_eq "release.json previous is the old version" "v0.9.0" "$(jq -r .previous.version "$HC_ROOT/release.json")"
assert_file_has "it recorded the RestartCount" "$STUB_LOG" "docker inspect"
for port in 8781 8782 8783 8784 8785; do
    assert_file_has "it probed the liveness endpoint on $port" "$STUB_LOG" "http://127.0.0.1:$port/actuator/health/liveness"
done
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

# --- modules ----------------------------------------------------------------

echo "a subset of the modules (a staged first deploy)"
new_case
export HC_MODULES="hue-service sonos-service"
run_deploy v1.0.0
assert_eq "a staged deploy exits 0" "0" "$RC"
assert_eq "it brings up only the named modules" " hue-service sonos-service" "$(last_up)"
assert_file_has "it probed 8782" "$STUB_LOG" "http://127.0.0.1:8782/actuator/health/liveness"
assert_file_has "it probed 8781" "$STUB_LOG" "http://127.0.0.1:8781/actuator/health/liveness"
assert_file_lacks "it did not probe 8783" "$STUB_LOG" ":8783/"
assert_file_lacks "it looked nothing up for deck-adapter" "$STUB_LOG" "home-control-deck-adapter"
assert_eq "release.json holds the two images" "2" "$(jq '.current.images | length' "$HC_ROOT/release.json")"
assert_file_lacks "the override has no deck-adapter" "$HC_ROOT/compose.images.yaml" "deck-adapter"

echo "an unknown module fails before any lookup"
new_case
export HC_MODULES="hue-service bogus-service"
run_deploy v1.0.0
assert_eq "an unknown module exits non-zero" "1" "$RC"
assert_contains "it names the module" "$OUT" "no health port known for module 'bogus-service'"
assert_file_lacks "nothing was looked up" "$STUB_LOG" "imagetools"
assert_file_lacks "nothing was verified" "$STUB_LOG" "attestation"
assert_file_lacks "compose never ran" "$STUB_LOG" "docker compose"
assert_file_missing "no override is written" "$HC_ROOT/compose.images.yaml"
export HC_MODULES=" "
run_deploy v1.0.0
assert_eq "a blank module list exits non-zero" "1" "$RC"
assert_contains "it says so" "$OUT" "names no module"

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
assert_file_lacks "nothing is brought up" "$STUB_LOG" " up -d"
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

# --- rollback across an added module ------------------------------------------

echo "a release that adds modules rolls back without them"
new_case_all
release_with_current v0.9.0 "$OLD_HEX" hue-service
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="running starting 0"
run_deploy v1.0.0
assert_eq "the failed release exits non-zero" "1" "$RC"
assert_contains "it rolls back" "$OUT" "rolling back to v0.9.0"
assert_contains "it says what it removed" "$OUT" "removed sonos-service deck-adapter admin-app music-service: not in the previous release"
assert_contains "it says what it restored" "$OUT" "restoring hue-service"
assert_contains "the rollback is healthy" "$OUT" "rolled back to v0.9.0, which is healthy"
assert_file_has "the new modules' containers are removed" "$STUB_LOG" " rm -sf sonos-service deck-adapter admin-app music-service"
assert_eq "only the restored module is brought up" " hue-service" "$(last_up)"
assert_eq "up -d ran twice: the release and the rollback" "2" "$(up_lines)"
assert_file_has "the override restores hue-service's old digest" "$HC_ROOT/compose.images.yaml" "sha256:$OLD_HEX"
assert_file_lacks "the override has no sonos-service line" "$HC_ROOT/compose.images.yaml" "sonos-service"
assert_file_lacks "the override has no deck-adapter line" "$HC_ROOT/compose.images.yaml" "deck-adapter"
assert_file_lacks "the override has no admin-app line" "$HC_ROOT/compose.images.yaml" "admin-app"
assert_file_lacks "the override has no music-service line" "$HC_ROOT/compose.images.yaml" "music-service"
assert_eq "release.json still names the old release" "v0.9.0" "$(jq -r .current.version "$HC_ROOT/release.json")"

echo "a release adding admin-app to the three older modules fails health and rolls back without it"
new_case_all
release_with_current v0.9.0 "$OLD_HEX" sonos-service hue-service deck-adapter
export HC_MODULES="sonos-service hue-service deck-adapter admin-app"
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="running starting 0"
run_deploy v1.0.0
assert_eq "the failed release exits non-zero" "1" "$RC"
assert_contains "it rolls back" "$OUT" "rolling back to v0.9.0"
assert_contains "it says it removed admin-app alone" "$OUT" "removed admin-app: not in the previous release"
assert_contains "the rollback is healthy" "$OUT" "rolled back to v0.9.0, which is healthy"
assert_file_has "admin-app's container is removed" "$STUB_LOG" " rm -sf admin-app"
assert_eq "the three older modules are brought up again" " sonos-service hue-service deck-adapter" "$(last_up)"
assert_file_lacks "the override has no admin-app line" "$HC_ROOT/compose.images.yaml" "admin-app"
for module in sonos-service hue-service deck-adapter; do
    assert_file_has "the override restores $module" "$HC_ROOT/compose.images.yaml" "home-control-$module@sha256:$OLD_HEX"
done
assert_eq "release.json still names the old release" "v0.9.0" "$(jq -r .current.version "$HC_ROOT/release.json")"

echo "a release adding music-service to the four older modules fails health and rolls back without it"
new_case_all
release_with_current v0.9.0 "$OLD_HEX" sonos-service hue-service deck-adapter admin-app
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="running starting 0"
run_deploy v1.0.0
assert_eq "the failed release exits non-zero" "1" "$RC"
assert_contains "it says it removed music-service alone" "$OUT" "removed music-service: not in the previous release"
assert_contains "the rollback is healthy" "$OUT" "rolled back to v0.9.0, which is healthy"
assert_file_has "music-service's container is removed" "$STUB_LOG" " rm -sf music-service"
assert_eq "the four older modules are brought up again" " sonos-service hue-service deck-adapter admin-app" "$(last_up)"
assert_file_lacks "the override has no music-service line" "$HC_ROOT/compose.images.yaml" "music-service"

echo "a release of all five rolls back to all five"
new_case_all
release_with_current v0.9.0 "$OLD_HEX" "${ALL_MODULE_LIST[@]}"
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="running starting 0"
run_deploy v1.0.0
assert_eq "the failed release exits non-zero" "1" "$RC"
assert_contains "the rollback is healthy" "$OUT" "rolled back to v0.9.0, which is healthy"
assert_file_lacks "nothing is removed" "$STUB_LOG" " rm "
assert_not_contains "it says nothing was removed" "$OUT" "removed "
assert_eq "all five are brought up again" " $ALL_MODULES" "$(last_up)"
assert_eq "up -d ran twice" "2" "$(up_lines)"
for module in $ALL_MODULES; do
    assert_file_has "the override restores $module" "$HC_ROOT/compose.images.yaml" "home-control-$module@sha256:$OLD_HEX"
done
assert_file_lacks "the new digest is gone" "$HC_ROOT/compose.images.yaml" "sha256:$NEW_HEX"

echo "a previous release with none of the modules restores nothing"
new_case
release_with_current v0.9.0 "$OLD_HEX" sonos-service
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="running starting 0"
run_deploy v1.0.0
assert_eq "it exits non-zero" "1" "$RC"
assert_contains "it says nothing was restored" "$OUT" "nothing was restored"
assert_file_has "it removes the new module" "$STUB_LOG" " rm -sf hue-service"
assert_eq "no bare up -d follows the failure" "1" "$(up_lines)"

# --- the music folder ---------------------------------------------------------

# refused_for_the_folder DESCRIPTION: the last run stopped at the folder, before it changed or looked up anything.
refused_for_the_folder() {
    assert_eq "$1: exit status 1" "1" "$RC"
    assert_contains "$1: says what is missing" "$OUT" "$HC_ROOT/music is missing or not a folder"
    assert_contains "$1: says how to make it" "$OUT" "mkdir -m 0755 $HC_ROOT/music"
    assert_contains "$1: says nothing was changed" "$OUT" "nothing was changed"
    assert_file_missing "$1: no override is written" "$HC_ROOT/compose.images.yaml"
    assert_eq "$1: release.json is as it was" "$(cat "$CASE/release.before")" "$(cat "$HC_ROOT/release.json")"
    assert_file_lacks "$1: nothing was looked up" "$STUB_LOG" "imagetools"
    assert_file_lacks "$1: compose never ran" "$STUB_LOG" "docker compose"
}

echo "no music folder"
new_case_all
release_with_current v0.9.0 "$OLD_HEX" sonos-service hue-service deck-adapter admin-app
cp "$HC_ROOT/release.json" "$CASE/release.before"
rmdir "$HC_ROOT/music"
run_deploy v1.0.0
refused_for_the_folder "no music folder"
assert_file_missing "the script did not make the folder" "$HC_ROOT/music"

echo "a file where the music folder goes"
new_case_all
release_with_current v0.9.0 "$OLD_HEX"
cp "$HC_ROOT/release.json" "$CASE/release.before"
rmdir "$HC_ROOT/music"
echo "entries: {}" > "$HC_ROOT/music"
run_deploy v1.0.0
refused_for_the_folder "a file, not a folder"

echo "no music folder, but music-service is not being deployed"
new_case
export HC_MODULES="sonos-service hue-service deck-adapter admin-app"
rmdir "$HC_ROOT/music"
run_deploy v1.0.0
assert_eq "a deploy without music-service needs no folder" "0" "$RC"

echo "what is in the folder is not the deploy's business"
new_case_all
run_deploy v1.0.0
assert_eq "an empty folder, with no music.yaml, deploys" "0" "$RC"
new_case_all
printf ': not : yaml [\n' > "$HC_ROOT/music/music.yaml"
run_deploy v1.0.0
assert_eq "a wrong music.yaml deploys" "0" "$RC"
assert_eq "and is left as it was" ": not : yaml [" "$(cat "$HC_ROOT/music/music.yaml")"

# --- a subset deploy leaves the other modules alone ----------------------------

echo "a subset after a full deploy carries the other modules"
new_case
release_with_current v0.9.0 "$OLD_HEX" "${ALL_MODULE_LIST[@]}"
run_deploy v1.0.0
assert_eq "the subset deploy exits 0" "0" "$RC"
assert_eq "up -d names only the subset" " hue-service" "$(last_up)"
for module in sonos-service deck-adapter admin-app music-service; do
    assert_file_has "the override carries $module's old digest" "$HC_ROOT/compose.images.yaml" "home-control-$module@sha256:$OLD_HEX"
    assert_eq "release.json carries $module's old digest" "ghcr.io/gregochr/home-control-$module@sha256:$OLD_HEX" \
        "$(jq -r --arg m "$module" '.current.images[$m]' "$HC_ROOT/release.json")"
    assert_eq "release.json keeps $module's old tag" "v0.9.0" "$(jq -r --arg m "$module" '.current.versions[$m]' "$HC_ROOT/release.json")"
done
assert_file_has "the override has hue-service's new digest" "$HC_ROOT/compose.images.yaml" "home-control-hue-service@sha256:$NEW_HEX"
assert_eq "release.json holds all five images" "5" "$(jq '.current.images | length' "$HC_ROOT/release.json")"
assert_eq "hue-service is at the new tag" "v1.0.0" "$(jq -r '.current.versions["hue-service"]' "$HC_ROOT/release.json")"
assert_file_lacks "nothing was removed" "$STUB_LOG" " rm "
assert_file_lacks "the carried modules were not probed" "$STUB_LOG" ":8781/"

echo "a failing subset deploy leaves the carried modules alone"
new_case
release_with_current v0.9.0 "$OLD_HEX" "${ALL_MODULE_LIST[@]}"
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="running starting 0"
run_deploy v1.0.0
assert_eq "it exits non-zero" "1" "$RC"
assert_contains "the rollback is healthy" "$OUT" "rolled back to v0.9.0, which is healthy"
assert_file_lacks "no container is removed" "$STUB_LOG" " rm "
assert_eq "up -d ran for the release and the rollback" "2" "$(up_lines)"
assert_eq "neither touched the carried modules" " hue-service" "$(last_up)"
assert_file_lacks "no up -d names sonos-service" "$STUB_LOG" "up -d hue-service sonos-service"
for module in "${ALL_MODULE_LIST[@]}"; do
    assert_file_has "the override holds $module's old digest" "$HC_ROOT/compose.images.yaml" "home-control-$module@sha256:$OLD_HEX"
done
assert_eq "release.json still names the old release" "v0.9.0" "$(jq -r .current.version "$HC_ROOT/release.json")"

echo "a full deploy after a subset updates all five"
new_case
release_with_current v0.9.0 "$OLD_HEX" "${ALL_MODULE_LIST[@]}"
run_deploy v1.0.0
assert_eq "the subset deploy exits 0" "0" "$RC"
unset HC_MODULES
export STUB_DIGEST_HEX="cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"
run_deploy v1.0.1
assert_eq "the full deploy exits 0" "0" "$RC"
assert_eq "up -d names all five" " $ALL_MODULES" "$(last_up)"
for module in "${ALL_MODULE_LIST[@]}"; do
    assert_eq "$module is at the newest digest" "ghcr.io/gregochr/home-control-$module@sha256:$STUB_DIGEST_HEX" \
        "$(jq -r --arg m "$module" '.current.images[$m]' "$HC_ROOT/release.json")"
    assert_eq "$module is at the newest tag" "v1.0.1" "$(jq -r --arg m "$module" '.current.versions[$m]' "$HC_ROOT/release.json")"
done
assert_eq "previous is the subset release" "v1.0.0" "$(jq -r .previous.version "$HC_ROOT/release.json")"

echo "a running module that is in neither list stops the deploy"
new_case
release_with_current v0.9.0 "$OLD_HEX" hue-service
export STUB_RUNNING="sonos-service"
run_deploy v1.0.0
assert_eq "it exits non-zero" "1" "$RC"
assert_contains "it names the module" "$OUT" "unrecorded running module sonos-service"
assert_file_lacks "nothing was looked up" "$STUB_LOG" "imagetools"
assert_file_missing "no override is written" "$HC_ROOT/compose.images.yaml"

echo "a running music-service that is in neither list stops the deploy"
new_case
release_with_current v0.9.0 "$OLD_HEX" hue-service
export STUB_RUNNING="music-service"
run_deploy v1.0.0
assert_eq "it exits non-zero" "1" "$RC"
assert_contains "it names the module" "$OUT" "unrecorded running module music-service"
assert_file_lacks "nothing was looked up" "$STUB_LOG" "imagetools"

echo "a failed staged first deploy stops only its own modules"
new_case
export HC_MODULES="hue-service sonos-service"
export STUB_BAD_HEX="$NEW_HEX"
export STUB_BAD_STATE="exited unhealthy 0"
run_deploy v1.0.0
assert_eq "it exits non-zero" "1" "$RC"
assert_file_has "it stops the named modules" "$STUB_LOG" " stop hue-service sonos-service"
assert_eq "the stop names exactly those modules" " stop hue-service sonos-service" "$(grep ' stop ' "$STUB_LOG" | tail -n 1 | sed 's/.* stop/ stop/')"

echo "a tampered release.json is refused"
new_case
release_with_current v0.9.0 "$OLD_HEX"
jq '.current.images["hue-service"] = "evil.example/home-control-hue-service@sha256:'"$OLD_HEX"'"' "$HC_ROOT/release.json" > "$CASE/tampered" && mv "$CASE/tampered" "$HC_ROOT/release.json"
run_deploy v1.0.0
assert_eq "a foreign registry exits non-zero" "1" "$RC"
assert_contains "it names the module" "$OUT" "unexpected image for hue-service"
assert_file_lacks "nothing was looked up" "$STUB_LOG" "imagetools"
assert_file_missing "no override is written" "$HC_ROOT/compose.images.yaml"
release_with_current v0.9.0 "$OLD_HEX"
jq '.current.images["hue-service"] = "ghcr.io/gregochr/home-control-hue-service@sha256:abc"' "$HC_ROOT/release.json" > "$CASE/tampered" && mv "$CASE/tampered" "$HC_ROOT/release.json"
run_deploy v1.0.0
assert_eq "a short digest exits non-zero" "1" "$RC"
release_with_current v0.9.0 "$OLD_HEX"
jq '.current.images["hue-service"] = "ghcr.io/gregochr/home-control-sonos-service@sha256:'"$OLD_HEX"'"' "$HC_ROOT/release.json" > "$CASE/tampered" && mv "$CASE/tampered" "$HC_ROOT/release.json"
run_deploy v1.0.0
assert_eq "another module's image under this name exits non-zero" "1" "$RC"
release_with_current v0.9.0 "$OLD_HEX" "x; rm -rf /"
run_deploy v1.0.0
assert_eq "an unknown module in release.json exits non-zero" "1" "$RC"
assert_contains "it says no health port is known" "$OUT" "no health port known"

echo "an unreadable RestartCount"
new_case
export STUB_BLANK_CALL=2
export HC_HEALTH_TIMEOUT=30
run_deploy v1.0.0
assert_eq "a blank answer after the baseline is only not yet" "0" "$RC"
assert_not_contains "no shell error leaks" "$OUT" "integer expression"
assert_not_contains "it is not a restart" "$OUT" "restarted"
new_case
export STUB_BLANK_CALL=1
run_deploy v1.0.0
assert_eq "a blank baseline fails the deploy" "1" "$RC"
assert_contains "it says so" "$OUT" "cannot read the RestartCount of hue-service"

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
# Wait on a condition, not a delay: the stub creates this file once the first deploy is inside `up -d`. The wait is
# bounded (about 20 s): a first deploy that never gets there fails the test instead of hanging it.
waited=0
while [ ! -e "$STUB_UP_STARTED" ] && [ "$waited" -lt 200 ]; do
    sleep 0.1
    waited=$((waited + 1))
done
FIRST_STARTED=yes
if [ ! -e "$STUB_UP_STARTED" ]; then
    bad "the first deploy never reached compose up (see $CASE/first.out)"
    FIRST_STARTED=no
fi
override_before=$(cat "$HC_ROOT/compose.images.yaml")
lookups_before=$(grep -c imagetools "$STUB_LOG")
run_deploy v1.0.1
assert_eq "a second deploy exits non-zero" "1" "$RC"
assert_contains "it says another deploy is running" "$OUT" "another deploy is running"
assert_eq "it looked nothing up" "$lookups_before" "$(grep -c imagetools "$STUB_LOG")"
assert_eq "it left the override alone" "$override_before" "$(cat "$HC_ROOT/compose.images.yaml")"
assert_file_missing "it wrote no release.json" "$HC_ROOT/release.json"
if [ "$FIRST_STARTED" = yes ]; then
    echo go > "$STUB_UP_FIFO"
else
    kill "$FIRST" 2>/dev/null
fi
wait "$FIRST" 2>/dev/null
assert_eq "the first deploy still succeeds" "0" "$(cat "$CASE/first.rc")"
assert_eq "release.json is the first deploy's" "v1.0.0" "$(jq -r .current.version "$HC_ROOT/release.json")"
run_deploy v1.0.2
assert_eq "the lock is free once the first deploy has exited" "0" "$RC"
unset STUB_UP_FIFO STUB_UP_STARTED

echo "an inherited lock (the caller holds it and says so with HC_DEPLOY_LOCK_FD=9)"
new_case
OUT=$( (exec 9>"$HC_ROOT/deploy.lock"; flock -n 9; HC_DEPLOY_LOCK_FD=9 PATH="$BIN:$PATH" bash "$SCRIPT" v1.0.0) 2>&1)
RC=$?
assert_eq "a deploy under a lock its caller holds succeeds" "0" "$RC"
assert_contains "it says the lock was inherited" "$OUT" "inherited"
assert_not_contains "it did not wait on or fight for the lock" "$OUT" "another deploy is running"
assert_eq "release.json is written" "v1.0.0" "$(jq -r .current.version "$HC_ROOT/release.json")"

# Each refusal must stop before anything is looked up.
refused_lock() { # DESCRIPTION NEEDLE
    assert_eq "$1: refused" "1" "$RC"
    assert_contains "$1: says why" "$OUT" "$2"
    assert_file_missing "$1: no release.json" "$HC_ROOT/release.json"
    assert_file_lacks "$1: nothing was looked up" "$STUB_LOG" "imagetools"
}
new_case
OUT=$( (exec 9>"$HC_ROOT/deploy.lock"; HC_DEPLOY_LOCK_FD=9 PATH="$BIN:$PATH" bash "$SCRIPT" v1.0.0) 2>&1)
RC=$?
refused_lock "the marker with fd 9 open but no lock held" "HC_DEPLOY_LOCK_FD is set but"
new_case
OUT=$(HC_DEPLOY_LOCK_FD=9 PATH="$BIN:$PATH" bash "$SCRIPT" v1.0.0 2>&1)
RC=$?
refused_lock "the marker with no fd 9 at all" "HC_DEPLOY_LOCK_FD is set but"
new_case
OUT=$( (exec 9>"$HC_ROOT/elsewhere.lock"; flock -n 9; HC_DEPLOY_LOCK_FD=9 PATH="$BIN:$PATH" bash "$SCRIPT" v1.0.0) 2>&1)
RC=$?
refused_lock "the marker with fd 9 on some other file" "HC_DEPLOY_LOCK_FD is set but"
new_case
OUT=$( (exec 9>"$HC_ROOT/deploy.lock"; flock -n 9; HC_DEPLOY_LOCK_FD=3 PATH="$BIN:$PATH" bash "$SCRIPT" v1.0.0) 2>&1)
RC=$?
refused_lock "a marker other than 9" "must be 9"
# Someone else holds the lock; the caller only has fd 9 open on the file.
new_case
hold_lock "$HC_ROOT/deploy.lock"
OUT=$( (exec 9>"$HC_ROOT/deploy.lock"; HC_DEPLOY_LOCK_FD=9 PATH="$BIN:$PATH" bash "$SCRIPT" v1.0.0) 2>&1)
RC=$?
release_lock
refused_lock "the marker while another process holds the lock" "held by someone else"

echo "run directly, the lock is taken as before"
new_case
run_deploy v1.0.0
assert_eq "a direct deploy succeeds and takes its own lock" "0" "$RC"
assert_not_contains "a direct deploy does not claim an inherited lock" "$OUT" "inherited"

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

echo "a sha tag is a version"
new_case
run_deploy sha-abc1234
assert_eq "sha-abc1234 deploys" "0" "$RC"
assert_file_has "the lookup uses the sha tag" "$STUB_LOG" "imagetools inspect $IMAGE:sha-abc1234"
assert_file_has "the attestation is still verified" "$STUB_LOG" "gh attestation verify oci://$IMAGE@sha256:$NEW_HEX"
assert_eq "release.json records the sha tag" "sha-abc1234" "$(jq -r .current.version "$HC_ROOT/release.json")"

echo "tags that are not versions"
new_case
for bad in sha-ABC sha-ABC1234 sha-abc123 sha-abc12345 sha-abc123g sha- latest v1.2 "sha-abc1234; true"; do
    run_deploy "$bad"
    assert_eq "'$bad' is rejected with usage" "2" "$RC"
done
assert_file_lacks "nothing was looked up" "$STUB_LOG" "imagetools"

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
