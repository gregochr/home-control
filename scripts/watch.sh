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
# The backup has a check of its own (docs/STEP-7.md section 3), so that an overdue backup cannot hide a dead service:
# scripts/backup.sh's markers must say that the last good backup is under 36 hours old, and, when backup.env sets a
# place off the box, that the last copy there is under 8 days 12 hours old. A missing, malformed or future marker
# fails. backup.env is only looked at for whether it sets anything: any line but a blank or a comment counts as a place
# being set (a wrong one then makes the copy fail, and its age alerts), as does a file that cannot be read.
#
# Each check has its own address file (secrets/hc-ping-url and secrets/hc-ping-url-backup).
#
# The ping address is a secret: it is read from a file that only its owner can read into a variable, and given to curl
# on standard input. It is never on a command line, in the output or in an error. With no address file the check is
# "not set up": nothing is sent, and the output says so. A badly formed, unreadable or group- or world-readable file
# fails the run. Only status 200 with the body OK is a ping that arrived: healthchecks.io answers 200 "OK (not found)"
# to an address it does not know and 200 "OK (rate limited)" to one it ignores
# (https://healthchecks.io/docs/http_api/). The body is never logged.
#
# Reason codes, the only thing ever sent besides the ping (module and variable names are from the lists here):
#   release-unreadable  unknown-app  liveness:<app>  restarts:<app>  no-container:<app>  docker-unreadable
#   state-unwritable  stale:<variable>  future:<variable>  unreadable:<variable>
#   stale:<marker>  future:<marker>  unreadable:<marker>   (the backup's check; marker: last-backup, last-copy)
# Of the sending itself the output says ping-refused (the site does not take the address: not found, or any 3xx or 4xx)
# or ping-failed (it was not reached, or its answer says the ping did not count).
#
# Exit status: 0 when every check passed and was pinged, or when nothing is set up to be sent; 1 otherwise.
#
# Each check is a function that appends to `codes`, and a `report` call with its own address file.
#
# Overridable for tests (scripts/test/watch.test.sh): HC_ROOT, HC_STATE_DIR, HC_COMPANION_URL, HC_BACKUP_DIR. Under
# systemd the state directory is STATE_DIRECTORY. curl, docker, jq, date and timeout are found on PATH.
# ============================================================================

set -euo pipefail

root="${HC_ROOT:-/opt/home-control}"
state_dir="${HC_STATE_DIR:-${STATE_DIRECTORY:-$root}}"
companion="${HC_COMPANION_URL:-http://127.0.0.1:8000}"
backup_dir="${HC_BACKUP_DIR:-/var/lib/home-control-backup}"

release_file="$root/release.json"
compose_file="$root/compose.yaml"
override_file="$root/compose.images.yaml"
state_file="$state_dir/watch.state"

window=3600      # an increase in a container's RestartCount counts while its later sample is this recent
baseline_slack=600   # how much older than that the one sample before it may be (two runs)
trip_rise=3      # restarts in the window that trip the check
trip_hold=1800   # how long a tripped check goes on failing
max_age=300      # how old a *_sync_ts may be
max_ahead=60     # and how far in the future
docker_patience=10
max_backup_age=129600   # 36 h: a good backup must be younger
max_copy_age=734400     # 8 days 12 h: so must the last copy off the box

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
        music-service) echo 8785 ;;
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

# The most each of the two docker calls may take, so that a slow docker cannot run the unit past its start timeout
# (90 s) before the reasons are sent. With every call at its bound: 5 probes x 5 s, 2 docker calls x 10 s, 3 variables
# x 5 s and 2 sends x 10 s are 80 s.
compose_args=()
containers=""
# One line for each container: service|oneoff|id|RestartCount|created.
container_format='{{index .Config.Labels "com.docker.compose.service"}}|{{index .Config.Labels "com.docker.compose.oneoff"}}|{{.Id}}|{{.RestartCount}}|{{.Created}}'
container_line='^[^|]*\|[^|]*\|[A-Za-z0-9]+\|[0-9]{1,9}\|[0-9TZ:.+-]+$'

# read_containers: sets `containers` to every container of the project, with one `compose ps` and one `inspect` for
# all the apps. 1 when docker could not say.
read_containers() {
    local ids line
    local -a list=()
    containers=""
    ids=$(timeout "$docker_patience" docker compose "${compose_args[@]}" ps -a -q 2>/dev/null) || return 1
    [ -n "$ids" ] || return 0
    while IFS= read -r line; do
        [[ "$line" =~ ^[A-Za-z0-9]+$ ]] || return 1
        list+=("$line")
    done <<< "$ids"
    containers=$(timeout "$docker_patience" docker inspect -f "$container_format" "${list[@]}" 2>/dev/null) || return 1
    while IFS= read -r line; do
        [[ "$line" =~ $container_line ]] || return 1
    done <<< "$containers"
}

# container_of APP: sets `container` and `restarts`. 1 when the app has no container. In the middle of a recreate an
# app can have two: the one created last counts, as it is the one that stays (equal times: the higher id). A container
# left by `compose run` never counts.
container_of() {
    local found
    found=$(awk -F'|' -v app="$1" '
        $1 == app && $2 != "True" && (id == "" || $5 "" > created || ($5 "" == created && $3 "" > id)) {
            id = $3 ""; count = $4; created = $5 ""
        }
        END { if (id != "") print id, count }' <<< "$containers")
    [ -n "$found" ] || return 1
    container=${found% *}
    restarts=${found#* }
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
    local app now docker_ok=1 samples last until rise new_state=""
    [ "${#apps[@]}" -gt 0 ] || return 0
    compose_args=(--project-directory "$root" -f "$compose_file")
    if [ -f "$override_file" ]; then
        compose_args+=(-f "$override_file")
    fi
    read_state
    read_containers || docker_ok=0
    for app in "${apps[@]}"; do
        now=$(now_seconds)
        # The samples of the last hour, after the newest one before it (the baseline): an increase counts when its
        # later sample is within the hour. A baseline more than two runs older than the hour is from before the watch
        # stopped running, and is dropped. A sample from more than an hour ahead is a clock that has since been put right.
        samples=$(awk -v app="$app" -v now="$now" -v window="$window" -v slack="$baseline_slack" '
            $1 == "sample" && $2 == app && $3 - now <= window {
                if (now - $3 <= window) kept = kept $0 "\n"
                else if (now - $3 <= window + slack && $3 + 0 >= newest) { newest = $3 + 0; baseline = $0 "\n" }
            }
            END { printf "%s%s", baseline, kept }' <<< "$state")
        until=$(awk -v app="$app" '$1 == "trip" && $2 == app { print $3 }' <<< "$state" | tail -n 1)
        # A trip that ends further ahead than one can be set was saved while the clock was wrong.
        if [ -n "$until" ] && [ "$until" -gt $((now + trip_hold)) ]; then
            until=""
        fi
        if [ "$docker_ok" -eq 1 ]; then
            if container_of "$app"; then
                # A new container starts afresh, so that a deploy is not a crash.
                last=$(awk 'END { print $4 }' <<< "$samples")
                [ -z "$last" ] || [ "$last" = "$container" ] || samples=""
                samples="${samples}${samples:+$'\n'}sample $app $now $container $restarts"
            else
                add_code "no-container:$app"
            fi
        fi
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
    [ "$docker_ok" -eq 1 ] || add_code docker-unreadable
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

# --- the backup --------------------------------------------------------------

# off_box_set: backup.env sets something, or cannot be read.
off_box_set() {
    local file="$root/backup.env" line
    [ -e "$file" ] || [ -L "$file" ] || return 1
    [ -f "$file" ] && [ -r "$file" ] || return 0
    while IFS= read -r line || [ -n "$line" ]; do
        [[ "$line" =~ ^[[:space:]]*(#.*)?$ ]] || return 0
    done < "$file"
    return 1
}

# check_mark NAME LIMIT: the time in that marker is less than LIMIT seconds ago, and not ahead of the clock. A marker
# that does not exist counts as too old.
check_mark() {
    local name="$1" limit="$2" file="$backup_dir/$1" value now
    if [ ! -e "$file" ] && [ ! -L "$file" ]; then
        add_code "stale:$name"
        return 0
    fi
    value=$(cat "$file" 2>/dev/null) || value=""
    if ! [[ "$value" =~ ^[0-9]{1,12}$ ]]; then
        add_code "unreadable:$name"
        return 0
    fi
    now=$(now_seconds)
    if [ $((now - 10#$value)) -ge "$limit" ]; then
        add_code "stale:$name"
    elif [ $((10#$value - now)) -gt "$max_ahead" ]; then
        add_code "future:$name"
    fi
}

check_backup() {
    check_mark last-backup "$max_backup_age"
    if off_box_set; then
        check_mark last-copy "$max_copy_age"
    else
        log "backup: no off-box place is set in backup.env: the copy's age is not checked"
    fi
}

# --- sending ----------------------------------------------------------------

# send ADDRESS [BODY]: the address goes to curl on standard input, so it is in no argument list, and curl's own
# messages are dropped, so it is in no log. Prints "ok", "ping-refused" or "ping-failed ...": never the site's answer.
send() {
    local address="$1" data=() answer status body rc=0
    [ "$#" -lt 2 ] || data=(--data-raw "$2")
    answer=$(printf 'url = "%s"\n' "$address" \
        | curl -q -f -K - -s --max-time 10 -w '\n%{http_code}' ${data[@]+"${data[@]}"} 2>/dev/null) || rc=$?
    status=${answer##*$'\n'}
    body=${answer%$'\n'*}
    body=${body%$'\n'}
    # 22 is curl -f's "the site answered 400 or more", which the status below sorts out.
    if [ "$rc" -ne 0 ] && [ "$rc" -ne 22 ]; then
        echo "ping-failed (curl exit $rc)"
        return 0
    fi
    case "$status" in
        200)
            case "$body" in
                OK) echo ok ;;
                "OK (not found)") echo ping-refused ;;
                *) echo "ping-failed (the answer does not say the ping counted)" ;;
            esac ;;
        [34][0-9][0-9]) echo ping-refused ;;
        *) echo "ping-failed (HTTP $status)" ;;
    esac
}

# report NAME ADDRESS-FILE CODES: says how the check NAME went and tells its healthchecks.io check. 0 only when it
# passed and was pinged, or when it is not set up.
report() {
    local name="$1" file="$2" failed="$3" address mode outcome dir="${2%/*}"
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
        outcome=$(send "$address/log" "$failed")
    else
        outcome=$(send "$address")
    fi
    [ "$outcome" = ok ] || log "$name: $outcome"
    [ -z "$failed" ] && [ "$outcome" = ok ]
}

# --- the run ----------------------------------------------------------------

status=0

codes=""
read_apps
check_liveness
check_restarts
check_freshness
report services "$root/secrets/hc-ping-url" "$codes" || status=1

codes=""
check_backup
report backup "$root/secrets/hc-ping-url-backup" "$codes" || status=1

exit "$status"
