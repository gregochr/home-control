#!/bin/bash
# ============================================================================
# scripts/watch.sh: the dead man's switch (docs/STEP-7.md section 2). A systemd timer runs it on the host every 5
# minutes, as the deploy user (scripts/systemd/home-control-watch@.service). It checks that:
#   1. each app in release.json answers 200 on its loopback liveness port within 5 s;
#   2. no app's container has restarted 3 or more times in the last hour (and, once one has, it goes on failing for 30
#      minutes, so that the window cannot move on before healthchecks.io's grace runs out). The samples are kept in
#      a state file;
#   3. deck_sync_ts, sonos_sync_ts and hue_sync_ts, read back from Companion, are whole numbers no more than 300 s
#      old and no more than 60 s in the future.
# If every check passes it pings its healthchecks.io check; if not it sends the reason codes to the check's /log
# address, which is not a ping, and healthchecks.io alerts when the pings have stopped. It runs no sudo.
#
# The ping address is a secret: it is read from a file that only its owner can read into a variable, and given to curl
# on standard input. It is never on a command line, in the output or in an error. With no address file the check is
# "not set up": nothing is sent, and the output says so. A badly formed, unreadable or group- or world-readable file
# fails the run.
#
# Reason codes, the only thing ever sent besides the ping (module and variable names are from the lists here):
#   release-unreadable  unknown-app  liveness:<app>  restarts:<app>  no-container:<app>  docker-unreadable
#   state-unwritable  stale:<variable>  future:<variable>  unreadable:<variable>
# Of the sending itself the output says ping-refused (the site refused the address) or ping-failed.
#
# Exit status: 0 when every check passed and was pinged, or when nothing is set up to be sent; 1 otherwise.
#
# A second check (the backup's, step 7.2) is another function that appends to `codes`, and another `report` call with
# its own address file.
#
# Overridable for tests (scripts/test/watch.test.sh): HC_ROOT, HC_STATE_DIR, HC_COMPANION_URL. Under systemd the
# state directory is STATE_DIRECTORY. curl, docker, jq, date and timeout are found on PATH.
# ============================================================================

set -euo pipefail

root="${HC_ROOT:-/opt/home-control}"
state_dir="${HC_STATE_DIR:-${STATE_DIRECTORY:-$root}}"
companion="${HC_COMPANION_URL:-http://127.0.0.1:8000}"

release_file="$root/release.json"
compose_file="$root/compose.yaml"
override_file="$root/compose.images.yaml"
state_file="$state_dir/watch.state"

window=3600      # how long a sample of a container's RestartCount counts
trip_rise=3      # restarts in the window that trip the check
trip_hold=1800   # how long a tripped check goes on failing
max_age=300      # how old a *_sync_ts may be
max_ahead=60     # and how far in the future
docker_patience=10

codes=""
log() { printf 'watch: %s\n' "$*"; }
add_code() { codes="${codes:+$codes }$1"; }

now_seconds() {
    local t
    t=$(date +%s)
    [[ "$t" =~ ^[0-9]+$ ]] || { log "cannot read the clock"; exit 1; }
    printf '%s\n' "$t"
}

# port_for APP: the loopback port of the app's liveness endpoint (as scripts/deploy.sh), or nothing.
port_for() {
    case "$1" in
        sonos-service) echo 8781 ;;
        hue-service) echo 8782 ;;
        deck-adapter) echo 8783 ;;
        admin-app) echo 8784 ;;
        *) return 1 ;;
    esac
}

# --- the apps ---------------------------------------------------------------

# The apps are those of the release on the host, so that a redeploy of a release without one does not fail for ever.
apps=()
read_apps() {
    local names name
    if ! names=$(jq -r '.current.images | keys[]' "$release_file" 2>/dev/null) || [ -z "$names" ]; then
        add_code release-unreadable
        return 0
    fi
    while IFS= read -r name; do
        if port_for "$name" >/dev/null; then
            apps+=("$name")
        else
            add_code unknown-app
        fi
    done <<< "$names"
}

check_liveness() {
    local app status
    for app in ${apps[@]+"${apps[@]}"}; do
        status=$(curl -q -s --max-time 5 -o /dev/null -w '%{http_code}' \
            "http://127.0.0.1:$(port_for "$app")/actuator/health/liveness" 2>/dev/null) || status=000
        [ "$status" = 200 ] || add_code "liveness:$app"
    done
}

# --- restarts ---------------------------------------------------------------

compose_args=()
docker_dead=0

# container_of APP: sets `container` and `restarts`. 0 when read, 1 when the app has no container, 2 when docker could
# not say. Every call is bounded, and after one failure docker is not asked again, so a hung daemon cannot run the
# unit past its start timeout before the reasons are sent.
container_of() {
    local ids
    container=""
    restarts=""
    [ "$docker_dead" -eq 0 ] || return 2
    ids=$(timeout "$docker_patience" docker compose "${compose_args[@]}" ps -a -q "$1" 2>/dev/null) || { docker_dead=1; return 2; }
    container=${ids%%$'\n'*}
    [ -n "$container" ] || return 1
    restarts=$(timeout "$docker_patience" docker inspect -f '{{.RestartCount}}' "$container" 2>/dev/null) || { docker_dead=1; return 2; }
    [[ "$container" =~ ^[A-Za-z0-9]+$ && "$restarts" =~ ^[0-9]{1,9}$ ]] || { docker_dead=1; return 2; }
    return 0
}

# The state file holds "sample <app> <time> <container id> <RestartCount>" and "trip <app> <until>" lines. A file that
# cannot be read, or holds anything else, is thrown away and replaced, and the output says so.
read_state() {
    local line bad=0
    state=""
    [ -e "$state_file" ] || return 0
    if [ ! -f "$state_file" ] || [ ! -r "$state_file" ]; then
        bad=1
    else
        while IFS= read -r line || [ -n "$line" ]; do
            if [[ "$line" =~ ^sample\ [a-z-]+\ [0-9]{1,12}\ [A-Za-z0-9]+\ [0-9]{1,9}$ \
                || "$line" =~ ^trip\ [a-z-]+\ [0-9]{1,12}$ ]]; then
                state="${state}${line}"$'\n'
            else
                bad=1
            fi
        done < "$state_file"
    fi
    if [ "$bad" -eq 1 ]; then
        state=""
        log "the state file $state_file was unreadable and is replaced: the restart history starts again"
    fi
}

write_state() {
    local tmp="$state_file.tmp.$$"
    if [ -d "$state_file" ] || ! { printf '%s' "$1" > "$tmp"; } 2>/dev/null || ! mv -f "$tmp" "$state_file" 2>/dev/null; then
        rm -f "$tmp" 2>/dev/null || true
        add_code state-unwritable
    fi
}

check_restarts() {
    local app now read_rc samples last until rise new_state=""
    [ "${#apps[@]}" -gt 0 ] || return 0
    compose_args=(--project-directory "$root" -f "$compose_file")
    if [ -f "$override_file" ]; then
        compose_args+=(-f "$override_file")
    fi
    read_state
    for app in "${apps[@]}"; do
        now=$(now_seconds)
        # The samples of the last hour. One from more than an hour ahead is a clock that has since been put right.
        samples=$(awk -v app="$app" -v now="$now" -v window="$window" \
            '$1 == "sample" && $2 == app && now - $3 <= window && $3 - now <= window' <<< "$state")
        until=$(awk -v app="$app" '$1 == "trip" && $2 == app { print $3 }' <<< "$state" | tail -n 1)
        read_rc=0
        container_of "$app" || read_rc=$?
        case "$read_rc" in
            0)
                # A new container starts afresh, so that a deploy is not a crash.
                last=$(awk 'END { print $4 }' <<< "$samples")
                [ -z "$last" ] || [ "$last" = "$container" ] || samples=""
                samples="${samples}${samples:+$'\n'}sample $app $now $container $restarts"
                ;;
            1) add_code "no-container:$app" ;;
            *) ;;
        esac
        # The sum of the increases between consecutive samples. A lower count is a count that started again from 0
        # (docker compose restart does that under the same id).
        rise=$(awk 'NF { if (seen) sum += ($5 >= prev ? $5 - prev : $5); prev = $5; seen = 1 } END { print sum + 0 }' <<< "$samples")
        if [ "$rise" -ge "$trip_rise" ]; then
            until=$((now + trip_hold))
        fi
        if [ -n "$until" ] && [ "$now" -lt "$until" ]; then
            add_code "restarts:$app"
            new_state="${new_state}trip $app $until"$'\n'
        fi
        [ -z "$samples" ] || new_state="${new_state}${samples}"$'\n'
    done
    [ "$docker_dead" -eq 0 ] || add_code docker-unreadable
    write_state "$new_state"
}

# --- freshness --------------------------------------------------------------

# A device that is off does not fail this: its service's stream is still fresh.
check_freshness() {
    local name value now
    for name in deck_sync_ts sonos_sync_ts hue_sync_ts; do
        value=$(curl -q -fsS --max-time 5 "$companion/api/custom-variable/$name/value" 2>/dev/null) || value=""
        if ! [[ "$value" =~ ^[0-9]{1,12}$ ]]; then
            add_code "unreadable:$name"
            continue
        fi
        now=$(now_seconds)
        if [ $((now - 10#$value)) -gt "$max_age" ]; then
            add_code "stale:$name"
        elif [ $((10#$value - now)) -gt "$max_ahead" ]; then
            add_code "future:$name"
        fi
    done
}

# --- sending ----------------------------------------------------------------

# send ADDRESS [BODY]: the address goes to curl on standard input, so it is in no argument list, and curl's own
# messages are dropped, so it is in no log. Returns curl's exit status.
send() {
    local address="$1" data=()
    [ "$#" -lt 2 ] || data=(--data-raw "$2")
    printf 'url = "%s"\n' "$address" \
        | curl -q -f -K - -s --max-time 10 -o /dev/null ${data[@]+"${data[@]}"} >/dev/null 2>&1
}

# report NAME ADDRESS-FILE CODES: says how the check NAME went and tells its healthchecks.io check. 0 only when it
# passed and was pinged, or when it is not set up.
report() {
    local name="$1" file="$2" failed="$3" address mode rc=0 dir="${2%/*}"
    if [ -n "$failed" ]; then
        log "$name: FAILED $failed"
    else
        log "$name: every check passed"
    fi
    if [ ! -e "$file" ] && [ ! -L "$file" ] && { [ ! -d "$dir" ] || [ -x "$dir" ]; }; then
        log "$name: not set up (there is no $file): nothing is sent"
        return 0
    fi
    if [ ! -f "$file" ] || [ ! -r "$file" ]; then
        log "$name: ERROR: $file cannot be read: nothing is sent"
        return 1
    fi
    mode=$(stat -L -c %a "$file" 2>/dev/null || stat -L -f %Lp "$file")
    if ! [[ "$mode" =~ ^[0-7]+$ ]] || (( 8#$mode & 8#077 )); then
        log "$name: ERROR: $file must be readable by its owner only (chmod 0400): nothing is sent"
        return 1
    fi
    address=$(<"$file")
    address=${address%/}
    if ! [[ "$address" =~ ^https://[A-Za-z0-9.-]+(:[0-9]+)?(/[A-Za-z0-9_-]+)+$ ]]; then
        log "$name: ERROR: $file does not hold one https ping address: nothing is sent"
        return 1
    fi
    if [ -n "$failed" ]; then
        send "$address/log" "$failed" || rc=$?
    else
        send "$address" || rc=$?
    fi
    case "$rc" in
        0) ;;
        22) log "$name: ping-refused" ;;
        *) log "$name: ping-failed (curl exit $rc)" ;;
    esac
    [ -z "$failed" ] && [ "$rc" -eq 0 ]
}

# --- the run ----------------------------------------------------------------

status=0

codes=""
read_apps
check_liveness
check_restarts
check_freshness
report services "$root/secrets/hc-ping-url" "$codes" || status=1

exit "$status"
