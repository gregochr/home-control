#!/bin/bash
# ============================================================================
# scripts/deploy.sh vX.Y.Z: deploy a released set of images to this host (docs/PLAN.md section 9, STEP-3 3d).
#
# The owner runs it over Tailscale SSH, as the deploy user, never as root. It:
#   1. looks up the digest of each image tagged vX.Y.Z in GHCR (the tag is only used to find the digest);
#   2. verifies each image's build attestation with `gh attestation verify`, pinned to this repository and to the
#      publish workflow, and stops before touching anything if one fails;
#   3. writes the digests (never tags) into the compose override file;
#   4. runs `docker compose up -d`, records each container's RestartCount, and polls for up to 180 s;
#   5. on failure, redeploys the previous release from release.json (or, with none, stops the containers);
#   6. on success, records the release in release.json (current and previous).
# A lock directory stops two deploys overlapping.
#
# It runs no sudo. What needs root is done once, by the owner, and is listed in docs/SETUP.md; where this script
# can tell that one of those steps is missing, it says which.
#
# The GitHub token (a fine-grained token with no permissions, enough to read a public repository's attestations) is
# read from a file into a shell variable and handed to the one `gh` call that needs it. It is never exported, put
# on a command line or printed.
#
# Overridable for tests (scripts/test/deploy.test.sh): HC_ROOT, HC_REPO, HC_REGISTRY, HC_MODULES, HC_WORKFLOW,
# HC_GH_TOKEN_FILE, HC_HEALTH_TIMEOUT, HC_POLL_INTERVAL. gh, docker, curl and jq are found on PATH.
# ============================================================================

set -euo pipefail

# A token in the caller's environment must not reach docker or curl, or stand in for the token file.
unset GH_TOKEN GITHUB_TOKEN GH_ENTERPRISE_TOKEN

root="${HC_ROOT:-/opt/home-control}"
repo="${HC_REPO:-gregochr/home-control}"
registry="${HC_REGISTRY:-ghcr.io/gregochr}"
modules="${HC_MODULES:-hue-service}"
workflow="${HC_WORKFLOW:-image.yml}"
token_file="${HC_GH_TOKEN_FILE:-$root/secrets/gh-token}"
health_timeout="${HC_HEALTH_TIMEOUT:-180}"
poll_interval="${HC_POLL_INTERVAL:-5}"

compose_file="$root/compose.yaml"
override_file="$root/compose.images.yaml"
release_file="$root/release.json"
lock_dir="$root/deploy.lock"

log() { printf 'deploy: %s\n' "$*"; }
fail() { printf 'deploy: ERROR: %s\n' "$*" >&2; exit 1; }

usage() {
    printf 'usage: %s vX.Y.Z\n' "${0##*/}" >&2
    exit 2
}

# The port each service's liveness endpoint listens on (host networking publishes it on the loopback address too).
port_for() {
    case "$1" in
        hue-service) echo 8782 ;;
        *) fail "no health port known for module '$1'" ;;
    esac
}

compose() {
    docker compose --project-directory "$root" -f "$compose_file" -f "$override_file" "$@"
}

# --- arguments --------------------------------------------------------------

[ "$#" -eq 1 ] || usage
version="$1"
if ! [[ "$version" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    printf 'deploy: ERROR: "%s" is not a version like v1.2.3\n' "$version" >&2
    usage
fi

# --- preconditions ----------------------------------------------------------

for tool in gh docker curl jq; do
    command -v "$tool" >/dev/null 2>&1 || fail "$tool is not installed. Needs root, the owner's step: apt install $tool"
done
[ -f "$compose_file" ] || fail "$compose_file is missing: copy compose.yaml from the tagged release (docs/SETUP.md)"
[ -r "$root/config.yaml" ] || fail "$root/config.yaml is missing or unreadable (docs/SETUP.md, 'config.yaml')"
if [ ! -f "$token_file" ] || [ ! -r "$token_file" ]; then
    fail "$token_file is missing or unreadable (docs/SETUP.md, 'The gh token')"
fi
if ! docker info >/dev/null 2>&1; then
    fail "docker is not usable by this user. Needs root, the owner's step: sudo usermod -aG docker \$USER, then log in again"
fi

# --- lock -------------------------------------------------------------------

lock_held=false
trap 'if [ "$lock_held" = true ]; then rm -rf "$lock_dir"; fi' EXIT

if ! mkdir "$lock_dir" 2>/dev/null; then
    holder=$(cat "$lock_dir/pid" 2>/dev/null || true)
    if [ -n "$holder" ] && kill -0 "$holder" 2>/dev/null; then
        fail "another deploy is running (pid $holder, lock $lock_dir)"
    fi
    log "removing a stale lock left by pid ${holder:-unknown}"
    rm -rf "$lock_dir"
    mkdir "$lock_dir" 2>/dev/null || fail "could not take the lock $lock_dir"
fi
lock_held=true
echo "$$" > "$lock_dir/pid"

# --- look up and verify -----------------------------------------------------

token=$(<"$token_file")
[ -n "$token" ] || fail "$token_file is empty"

# new_images: one "module=image@digest" line per module.
new_images=""
for module in $modules; do
    image="$registry/home-control-$module"
    digest=$(docker buildx imagetools inspect "$image:$version" --format '{{.Manifest.Digest}}' 2>/dev/null) \
        || fail "could not look up $image:$version (is the tag published, and the package public?)"
    [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || fail "unexpected digest for $image:$version"
    log "$module $version is $digest"

    if ! output=$(GH_TOKEN="$token" gh attestation verify "oci://$image@$digest" \
            --repo "$repo" --signer-workflow "$repo/.github/workflows/$workflow" 2>&1); then
        printf '%s\n' "$output" >&2
        fail "attestation check failed for $module: nothing was changed"
    fi
    log "$module attestation verified"
    new_images="${new_images}${module}=${image}@${digest}"$'\n'
done
token=""

# --- helpers that change things ---------------------------------------------

# write_override LINES: atomically replaces the compose override with one image per "module=reference" line.
write_override() {
    local tmp="$override_file.tmp.$$" line
    {
        echo "# Written by scripts/deploy.sh. Do not edit."
        echo "services:"
        while IFS= read -r line; do
            [ -n "$line" ] || continue
            printf '  %s:\n    image: %s\n' "${line%%=*}" "${line#*=}"
        done <<< "$1"
    } > "$tmp"
    mv "$tmp" "$override_file"
}

container_of() { compose ps -q "$1" 2>/dev/null | head -n 1; }

# inspect_of CONTAINER: "<status> <health> <restart count>", health being "none" without a healthcheck.
inspect_of() {
    docker inspect -f '{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}} {{.RestartCount}}' "$1"
}

# wait_healthy MODULES: 0 once every container is running, healthy and answering on its liveness port. Anything that
# is final (exited, restarting, unhealthy, a RestartCount above the one recorded at the start) fails at once; anything
# else is retried until health_timeout seconds have passed.
wait_healthy() {
    local mods="$1" start="$SECONDS" module container status health restarts base all_ok
    local baselines=""
    for module in $mods; do
        container=$(container_of "$module")
        [ -n "$container" ] || { log "no container for $module"; return 1; }
        read -r _ _ restarts <<< "$(inspect_of "$container")"
        baselines="${baselines}${module} ${restarts}"$'\n'
        log "$module container $container, RestartCount $restarts"
    done
    while :; do
        all_ok=true
        for module in $mods; do
            container=$(container_of "$module")
            [ -n "$container" ] || { log "$module has no container"; return 1; }
            read -r status health restarts <<< "$(inspect_of "$container")"
            base=$(printf '%s' "$baselines" | awk -v m="$module" '$1 == m {print $2}')
            if [ "$status" = exited ] || [ "$status" = restarting ] || [ "$status" = dead ] || [ "$health" = unhealthy ]; then
                log "$module is $status, health $health"
                return 1
            fi
            if [ "$restarts" -gt "$base" ]; then
                log "$module restarted ($base -> $restarts)"
                return 1
            fi
            if [ "$status" != running ] || [ "$health" != healthy ]; then
                all_ok=false
            elif ! curl -fsS --max-time 3 "http://127.0.0.1:$(port_for "$module")/actuator/health/liveness" >/dev/null 2>&1; then
                all_ok=false
            fi
        done
        if [ "$all_ok" = true ]; then
            return 0
        fi
        if [ $((SECONDS - start)) -ge "$health_timeout" ]; then
            log "not healthy after ${health_timeout}s"
            return 1
        fi
        sleep "$poll_interval"
    done
}

# --- deploy -----------------------------------------------------------------

previous_images=""
previous_version=""
old_current="null"
if [ -f "$release_file" ]; then
    jq -e . "$release_file" >/dev/null 2>&1 || fail "$release_file is not valid JSON"
    previous_images=$(jq -r '.current.images // {} | to_entries[] | "\(.key)=\(.value)"' "$release_file")
    previous_version=$(jq -r '.current.version // ""' "$release_file")
    old_current=$(jq -c '.current // null' "$release_file")
fi

log "deploying $version"
write_override "$new_images"
if ! compose up -d; then
    log "docker compose up -d failed"
elif wait_healthy "$modules"; then
    images_json=$(printf '%s' "$new_images" | jq -R -s 'split("\n") | map(select(length > 0) | split("=") | {(.[0]): .[1]}) | add')
    tmp="$release_file.tmp.$$"
    jq -n --arg v "$version" --arg at "$(date -u +%Y-%m-%dT%H:%M:%SZ)" --argjson images "$images_json" \
        --argjson old "$old_current" \
        '{current: {version: $v, deployedAt: $at, images: $images}, previous: $old}' > "$tmp"
    mv "$tmp" "$release_file"
    log "$version is live"
    exit 0
fi

# --- roll back --------------------------------------------------------------

log "$version FAILED"
if [ -n "$previous_images" ]; then
    log "rolling back to ${previous_version:-the previous release} from $release_file"
    write_override "$previous_images"
    if compose up -d && wait_healthy "$modules"; then
        fail "$version failed to start healthy; rolled back to ${previous_version:-the previous release}, which is healthy"
    fi
    fail "$version failed and the rollback to ${previous_version:-the previous release} is not healthy either: fix this by hand"
fi
log "no previous release in $release_file: stopping the new containers"
compose stop || true
fail "$version failed to start healthy and there was nothing to roll back to; the containers are stopped"
