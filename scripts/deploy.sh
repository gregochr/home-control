#!/bin/bash
# ============================================================================
# scripts/deploy.sh <tag>: deploy a released set of images to this host (docs/PLAN.md section 9, STEP-3 3d).
#
# The owner runs it over Tailscale SSH, as the deploy user, never as root. It:
#   1. looks up the digest of each image tagged <tag> in GHCR (the tag is only used to find the digest). <tag> is
#      vX.Y.Z (a release) or sha-<7 lowercase hex digits> (the immutable tag every main commit's Image workflow
#      publishes). The attestation check in step 2 runs on the digest either way;
#   2. verifies each image's build attestation with `gh attestation verify`, pinned to this repository and to the
#      publish workflow, and stops before touching anything if one fails;
#   3. writes the digests (never tags) into the compose override file;
#   4. runs `docker compose up -d <modules>`, records each container's RestartCount, and polls for up to 180 s;
#   5. on failure, redeploys the previous release from release.json: the modules that release had are restored, the
#      modules that are new in this one are stopped and removed (they have no previous image), and only the
#      restored ones are waited for. With no release.json it stops the containers;
#   6. on success, records the release in release.json (current and previous).
# An flock on $HC_ROOT/deploy.lock, held for the life of the process, stops two deploys overlapping.
#
# It runs no sudo. What needs root is done once, by the owner, and is listed in docs/SETUP.md; where this script
# can tell that one of those steps is missing, it says which.
#
# The GitHub token (a fine-grained token with no permissions, enough to read a public repository's attestations) is
# read from a file into a shell variable and handed to the one `gh` call that needs it. It is never exported, put
# on a command line or printed.
#
# Deploying music-service needs the folder $HC_ROOT/music, which holds the owner's list (docs/SETUP.md). Without it
# the script stops before changing anything: left to `up -d`, the whole release would roll back. A missing or wrong
# music.yaml in it is the service's to report, not the deploy's, and it is never looked at here.
#
# HC_MODULES (space-separated, default all five) may also be used on a first deploy to stage it, for example
# HC_MODULES="hue-service sonos-service" ./deploy.sh sha-1234567 before the deck's config exists (docs/FIRST-DEPLOY.md).
# An unknown module fails at once. A subset deploy leaves the other modules running and records them unchanged in
# release.json (their digests and tags), so a later rollback never removes a healthy container it did not deploy.
#
# A v* tag push rebuilds and re-pushes sha-<7> for the same commit, so a sha- tag does not always map to one digest
# over time. Both builds are attested; prefer the digest recorded in release.json to the tag when comparing releases.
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
modules="${HC_MODULES:-sonos-service hue-service deck-adapter admin-app music-service}"
workflow="${HC_WORKFLOW:-image.yml}"
token_file="${HC_GH_TOKEN_FILE:-$root/secrets/gh-token}"
health_timeout="${HC_HEALTH_TIMEOUT:-180}"
poll_interval="${HC_POLL_INTERVAL:-5}"

compose_file="$root/compose.yaml"
override_file="$root/compose.images.yaml"
release_file="$root/release.json"
lock_file="$root/deploy.lock"

log() { printf 'deploy: %s\n' "$*"; }
fail() { printf 'deploy: ERROR: %s\n' "$*" >&2; exit 1; }

usage() {
    printf 'usage: %s vX.Y.Z | sha-<7 hex digits>\n' "${0##*/}" >&2
    exit 2
}

# The port each service's liveness endpoint listens on (host networking publishes it on the loopback address too).
port_for() {
    case "$1" in
        sonos-service) echo 8781 ;;
        hue-service) echo 8782 ;;
        deck-adapter) echo 8783 ;;
        admin-app) echo 8784 ;;
        music-service) echo 8785 ;;
        *) fail "no health port known for module '$1'" ;;
    esac
}

compose() {
    docker compose --project-directory "$root" -f "$compose_file" -f "$override_file" "$@"
}

# --- arguments --------------------------------------------------------------

[ "$#" -eq 1 ] || usage
version="$1"
if ! [[ "$version" =~ ^(v[0-9]+\.[0-9]+\.[0-9]+|sha-[0-9a-f]{7})$ ]]; then
    printf 'deploy: ERROR: "%s" is not a version like v1.2.3 or a tag like sha-1234567 (7 lowercase hex digits)\n' "$version" >&2
    usage
fi

# Every module must be one this script knows, checked before anything is looked up. port_for is called outside a
# command substitution so that its `fail` ends the script rather than a subshell.
read -ra module_list <<< "$modules"
[ "${#module_list[@]}" -gt 0 ] || fail "HC_MODULES names no module"
for module in "${module_list[@]}"; do
    port_for "$module" >/dev/null
done

# --- preconditions ----------------------------------------------------------

for tool in gh docker curl jq flock; do
    command -v "$tool" >/dev/null 2>&1 || fail "$tool is not installed. Needs root, the owner's step: apt install $tool (flock is in util-linux, normally already present)"
done
[ -f "$compose_file" ] || fail "$compose_file is missing: copy compose.yaml from the tagged release (docs/SETUP.md)"
[ -r "$root/config.yaml" ] || fail "$root/config.yaml is missing or unreadable (docs/SETUP.md, 'config.yaml')"
if [[ " ${module_list[*]} " == *" music-service "* ]] && [ ! -d "$root/music" ]; then
    fail "$root/music is missing or not a folder, and music-service mounts it: nothing was changed. Make it, then run this again: mkdir -m 0755 $root/music (docs/SETUP.md, 'The music list')"
fi
if [ ! -f "$token_file" ] || [ ! -r "$token_file" ]; then
    fail "$token_file is missing or unreadable (docs/SETUP.md, 'The gh token')"
fi
if ! docker info >/dev/null 2>&1; then
    fail "docker is not usable by this user. Needs root, the owner's step: sudo usermod -aG docker \$USER, then log in again"
fi

# --- lock -------------------------------------------------------------------

# The kernel drops the lock when this process exits, however it exits, so nothing can be left stale.
# scripts/release.sh's host-side step takes this same lock before it replaces compose.yaml and deploy.sh, and holds it
# across this run: it leaves the lock open on file descriptor 9 and sets HC_DEPLOY_LOCK_FD=9. The lock is then
# inherited, and it is verified, never trusted: fd 9 must be this lock file (checked where /proc exists), somebody
# must hold the lock (a fresh open of the file cannot take it), and this very descriptor must be the holder (flock on it succeeds). Anything else
# is refused. Run directly, with no HC_DEPLOY_LOCK_FD, the lock is taken here as always.
if [ -n "${HC_DEPLOY_LOCK_FD:-}" ]; then
    [ "$HC_DEPLOY_LOCK_FD" = 9 ] || fail "HC_DEPLOY_LOCK_FD must be 9, not '$HC_DEPLOY_LOCK_FD'"
    # /proc exists on the host (Linux); where it does not (a developer's Mac running the tests), the two flock checks
    # below still hold.
    if [ -d /proc/self/fd ] && ! [ /proc/self/fd/9 -ef "$lock_file" ]; then
        fail "HC_DEPLOY_LOCK_FD is set but file descriptor 9 is not $lock_file"
    fi
    if (flock -n 8) 8>"$lock_file"; then
        fail "HC_DEPLOY_LOCK_FD is set but nobody holds the deploy lock $lock_file"
    fi
    flock -n 9 || fail "HC_DEPLOY_LOCK_FD is set but the deploy lock $lock_file is held by someone else"
    unset HC_DEPLOY_LOCK_FD
    log "the deploy lock is held by the caller (release.sh): inherited"
else
    exec 9>"$lock_file"
    flock -n 9 || fail "another deploy is running (lock $lock_file)"
fi

# --- the previous release, and what is running ------------------------------

# previous_images: one "module=image@digest" line per module of the last successful release, checked against the
# registry and the module's name before anything is written from it.
all_modules=(sonos-service hue-service deck-adapter admin-app music-service)
previous_images=""
previous_version=""
old_current="null"
previous_versions="{}"
if [ -f "$release_file" ]; then
    jq -e . "$release_file" >/dev/null 2>&1 || fail "$release_file is not valid JSON"
    previous_images=$(jq -r '.current.images // {} | to_entries[] | "\(.key)=\(.value)"' "$release_file")
    previous_version=$(jq -r '.current.version // ""' "$release_file")
    previous_versions=$(jq -c '.current.versions // {}' "$release_file")
    old_current=$(jq -c '.current // null' "$release_file")
    while IFS= read -r line; do
        [ -n "$line" ] || continue
        module="${line%%=*}"
        reference="${line#*=}"
        port_for "$module" >/dev/null
        [[ "$reference" == "$registry/home-control-$module@sha256:"* ]] \
            && [[ "${reference##*@sha256:}" =~ ^[0-9a-f]{64}$ ]] \
            || fail "$release_file holds an unexpected image for $module: it must be $registry/home-control-$module@sha256:<64 hex digits>"
    done <<< "$previous_images"
fi

# A compose container of a module that is neither being deployed nor recorded in the previous release would be
# orphaned by this deploy's override and removed by a later rollback, so stop before changing anything.
for module in "${all_modules[@]}"; do
    if [[ " ${module_list[*]} " == *" $module "* ]] || grep -q "^${module}=" <<< "$previous_images"; then
        continue
    fi
    running=$(docker compose --project-directory "$root" -f "$compose_file" ps -q "$module" 2>/dev/null | head -n 1 || true)
    [ -z "$running" ] || fail "unrecorded running module $module: it runs but is in neither this deploy nor $release_file; nothing was changed"
done

# --- look up and verify -----------------------------------------------------

token=$(<"$token_file")
[ -n "$token" ] || fail "$token_file is empty"

# new_images: one "module=image@digest" line per module.
new_images=""
for module in "${module_list[@]}"; do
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
        [[ "$restarts" =~ ^[0-9]+$ ]] || { log "cannot read the RestartCount of $module"; return 1; }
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
            # An unreadable RestartCount is "not yet", never a number to compare.
            if ! [[ "$restarts" =~ ^[0-9]+$ ]]; then
                all_ok=false
                continue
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

# full_images: what the override and release.json hold: this deploy's modules, plus every module of the previous
# release that this deploy leaves alone, carried unchanged. versions_lines: the tag each module is at.
full_images="$new_images"
versions_lines=""
for module in "${module_list[@]}"; do
    versions_lines="${versions_lines}${module}=${version}"$'\n'
done
while IFS= read -r line; do
    [ -n "$line" ] || continue
    module="${line%%=*}"
    if [[ " ${module_list[*]} " != *" $module "* ]]; then
        full_images="${full_images}${line}"$'\n'
        tag=$(jq -r --arg m "$module" --arg fallback "$previous_version" '.[$m] // $fallback' <<< "$previous_versions")
        versions_lines="${versions_lines}${module}=${tag:-unknown}"$'\n'
    fi
done <<< "$previous_images"

log "deploying $version"
write_override "$full_images"
if ! compose up -d "${module_list[@]}"; then
    log "docker compose up -d failed"
elif wait_healthy "${module_list[*]}"; then
    images_json=$(printf '%s' "$full_images" | jq -R -s 'split("\n") | map(select(length > 0) | split("=") | {(.[0]): .[1]}) | add')
    versions_json=$(printf '%s' "$versions_lines" | jq -R -s 'split("\n") | map(select(length > 0) | split("=") | {(.[0]): .[1]}) | add')
    tmp="$release_file.tmp.$$"
    jq -n --arg v "$version" --arg at "$(date -u +%Y-%m-%dT%H:%M:%SZ)" --argjson images "$images_json" \
        --argjson versions "$versions_json" --argjson old "$old_current" \
        '{current: {version: $v, deployedAt: $at, images: $images, versions: $versions}, previous: $old}' > "$tmp"
    mv "$tmp" "$release_file"
    log "$version is live"
    exit 0
fi

# --- roll back --------------------------------------------------------------

log "$version FAILED"
if [ -n "$previous_images" ]; then
    log "rolling back to ${previous_version:-the previous release} from $release_file"
    # A module with no image in the previous release (new in this one) cannot be restored: its override line would
    # fall back to the unpullable set-by-deploy-sh tag. Remove its container instead, and bring up only the rest.
    restored=()
    removed=()
    for module in "${module_list[@]}"; do
        if grep -q "^${module}=" <<< "$previous_images"; then
            restored+=("$module")
        else
            removed+=("$module")
        fi
    done
    write_override "$previous_images"
    if [ "${#removed[@]}" -gt 0 ]; then
        compose rm -sf "${removed[@]}" || true
        log "removed ${removed[*]}: not in the previous release"
    fi
    if [ "${#restored[@]}" -eq 0 ]; then
        fail "$version failed, and the previous release had none of ${module_list[*]}: they are removed and nothing was restored"
    fi
    log "restoring ${restored[*]}"
    if compose up -d "${restored[@]}" && wait_healthy "${restored[*]}"; then
        fail "$version failed to start healthy; rolled back to ${previous_version:-the previous release}, which is healthy"
    fi
    fail "$version failed and the rollback to ${previous_version:-the previous release} is not healthy either: fix this by hand"
fi
log "no previous release in $release_file: stopping the new containers"
compose stop "${module_list[@]}" || true
fail "$version failed to start healthy and there was nothing to roll back to; the containers are stopped"
