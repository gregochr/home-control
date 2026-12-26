#!/bin/bash
# Tests scripts/watch.sh (docs/STEP-7.md sections 2 and 5) with fake curl, docker, timeout and clock (date) on PATH.
# jq, awk and stat are the real ones. Nothing here touches a network or a host: the "ping address" is a canary that
# must reach curl's standard input and nothing else.

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=/dev/null
. "$HERE/helpers.sh"
SCRIPT="$HERE/../watch.sh"
UNITS="$HERE/../systemd"

WORK=$(mktemp -d)
trap 'chmod -R u+rwx "$WORK" 2>/dev/null; rm -rf "$WORK"' EXIT

CANARY="canary-4f1d9c2e"
ADDRESS="https://ping.example.test/$CANARY"
T0=1800000000

# --- stubs ------------------------------------------------------------------

BIN="$WORK/bin"
mkdir -p "$BIN"

# curl: every argument list goes to curl.args. With -K - (a send) standard input goes to curl.stdin and "ping", or
# "log <body>", to sent; STUB_PING_RC is its exit status, and a failing one complains on stderr with the address, as
# nothing should ever pass that on. Otherwise a liveness probe (the status in down.<port>, else 200) or a Companion
# variable (var.<name>; absent is a 404).
cat > "$BIN/curl" <<'STUB'
#!/bin/bash
printf '%s\n' "$*" >> "$STUB_DIR/curl.args"
all="$*"
url="${*: -1}"
case "$all" in
    *"-K -"*)
        config=$(cat)
        printf '%s\n' "$config" >> "$STUB_DIR/curl.stdin"
        body=""
        while [ "$#" -gt 0 ]; do
            [ "$1" != --data-raw ] || body="$2"
            shift
        done
        case "$config" in
            *'/log"') echo "log $body" >> "$STUB_DIR/sent" ;;
            *) echo "ping" >> "$STUB_DIR/sent" ;;
        esac
        if [ "${STUB_PING_RC:-0}" -ne 0 ]; then
            echo "curl: failed for $config" >&2
            echo "$config"
            exit "$STUB_PING_RC"
        fi
        ;;
    *:8000/api/custom-variable/*)
        name="${url#*custom-variable/}"
        name="${name%/value}"
        [ -f "$STUB_DIR/var.$name" ] || exit 22
        cat "$STUB_DIR/var.$name"
        ;;
    *actuator/health/liveness)
        port="${url#*127.0.0.1:}"
        port="${port%%/*}"
        if [ -f "$STUB_DIR/down.$port" ]; then
            status=$(cat "$STUB_DIR/down.$port")
        else
            status=200
        fi
        printf '%s' "$status"
        [ "$status" != 000 ] || exit 7
        ;;
esac
exit 0
STUB

# docker: `compose ... ps -a -q APP` prints id.APP (nothing when there is none), `inspect ... ID` prints count.ID.
cat > "$BIN/docker" <<'STUB'
#!/bin/bash
printf '%s\n' "$*" >> "$STUB_DIR/docker.args"
[ -z "${STUB_DOCKER_FAIL:-}" ] || exit 1
last="${*: -1}"
case "$1" in
    compose) cat "$STUB_DIR/id.$last" 2>/dev/null || true ;;
    inspect) cat "$STUB_DIR/count.$last" 2>/dev/null || exit 1 ;;
esac
STUB

cat > "$BIN/timeout" <<'STUB'
#!/bin/bash
printf '%s\n' "$*" >> "$STUB_DIR/timeout.args"
shift
exec "$@"
STUB

cat > "$BIN/date" <<'STUB'
#!/bin/bash
cat "$STUB_DIR/now"
STUB
chmod +x "$BIN"/curl "$BIN"/docker "$BIN"/timeout "$BIN"/date

# --- harness ----------------------------------------------------------------

APPS=(sonos-service hue-service deck-adapter admin-app)

# new_case: a healthy world at T0.
new_case() {
    CASE=$(mktemp -d "$WORK/case.XXXXXX")
    export STUB_DIR="$CASE/stub"
    ROOT="$CASE/root"
    mkdir -p "$STUB_DIR" "$ROOT/secrets" "$ROOT/state"
    unset STUB_PING_RC STUB_DOCKER_FAIL
    printf 'services:\n' > "$ROOT/compose.yaml"
    release "${APPS[@]}"
    local app
    for app in "${APPS[@]}"; do
        container "$app" "id${app%%-*}" 0
    done
    at 0
    printf '%s\n' "$ADDRESS" > "$ROOT/secrets/hc-ping-url"
    chmod 0400 "$ROOT/secrets/hc-ping-url"
}

# release APP...: release.json with those apps.
release() {
    local images="{}" app
    for app in "$@"; do
        images=$(jq -c --arg a "$app" '. + {($a): "img"}' <<< "$images")
    done
    jq -n --argjson i "$images" '{current: {version: "v1.0.0", images: $i}}' > "$ROOT/release.json"
}

# container APP ID COUNT
container() {
    printf '%s\n' "$2" > "$STUB_DIR/id.$1"
    printf '%s\n' "$3" > "$STUB_DIR/count.$2"
}

# at SECONDS: the clock reads T0 + SECONDS, and the three variables are 10 s old.
at() {
    echo $((T0 + $1)) > "$STUB_DIR/now"
    local name
    for name in deck_sync_ts sonos_sync_ts hue_sync_ts; do
        echo $((T0 + $1 - 10)) > "$STUB_DIR/var.$name"
    done
}

# var NAME VALUE: the raw body of that variable.
var() { printf '%s' "$2" > "$STUB_DIR/var.$1"; }

# age NAME SECONDS: the variable is SECONDS old (negative: in the future).
age() { var "$1" $(($(cat "$STUB_DIR/now") - $2)); }

# run: runs the script. OUT, RC, SENT (what was sent this time). The canary must be in no argument list, output or
# file the script writes, whatever happened.
run() {
    rm -f "$STUB_DIR/sent" "$STUB_DIR/curl.args" "$STUB_DIR/docker.args" "$STUB_DIR/timeout.args"
    OUT=$(PATH="$BIN:$PATH" HC_ROOT="$ROOT" HC_STATE_DIR="$ROOT/state" "$BASH" "$SCRIPT" 2>&1)
    RC=$?
    SENT=$(cat "$STUB_DIR/sent" 2>/dev/null || true)
    if [ -n "${HC_TEST_VERBOSE:-}" ]; then printf '%s\n' "$OUT" | sed 's/^/    | /'; fi
    if grep -qF "$CANARY" <<< "$OUT" || grep -rqF "$CANARY" "$STUB_DIR/curl.args" "$STUB_DIR/docker.args" \
            "$STUB_DIR/timeout.args" "$ROOT/state" 2>/dev/null; then
        bad "the ping address leaked into the output, an argument list or the state"
    fi
}

# passes DESCRIPTION: the last run pinged, and only pinged.
passes() {
    assert_eq "$1: exit status 0" "0" "$RC"
    assert_eq "$1: pinged" "ping" "$SENT"
}

# fails DESCRIPTION CODES: the last run sent no ping, only the codes, exactly.
fails() {
    assert_eq "$1: exit status 1" "1" "$RC"
    assert_eq "$1: no ping, and exactly these codes to /log" "log $2" "$SENT"
    assert_contains "$1: the journal has the codes" "$OUT" "watch: services: FAILED $2"
}

# --- all well ---------------------------------------------------------------

echo "-- all well"
new_case
run
passes "a healthy box"
assert_contains "it says every check passed" "$OUT" "watch: services: every check passed"
assert_eq "the address reaches curl on standard input" "url = \"$ADDRESS\"" "$(cat "$STUB_DIR/curl.stdin")"
assert_contains "the send reads no curlrc and takes its config from stdin" "$(cat "$STUB_DIR/curl.args")" "-q -f -K -"
assert_eq "every curl call is bounded" "0" "$(grep -cv -- '--max-time' "$STUB_DIR/curl.args")"
assert_eq "the liveness probes are bounded at 5 s" "4" "$(grep -c -- '--max-time 5 .*actuator' "$STUB_DIR/curl.args")"
assert_eq "every docker call goes through timeout" "$(wc -l < "$STUB_DIR/docker.args" | tr -d ' ')" \
    "$(grep -c '^10 docker ' "$STUB_DIR/timeout.args")"
assert_contains "containers are found through the compose project" "$(cat "$STUB_DIR/docker.args")" \
    "compose --project-directory $ROOT -f $ROOT/compose.yaml ps -a -q hue-service"

new_case
printf 'services:\n' > "$ROOT/compose.images.yaml"
run
assert_contains "the override file is used when there is one" "$(cat "$STUB_DIR/docker.args")" \
    "-f $ROOT/compose.yaml -f $ROOT/compose.images.yaml ps -a -q hue-service"

new_case
rm "$ROOT/secrets/hc-ping-url"
printf '%s/\n' "$ADDRESS" > "$ROOT/secrets/hc-ping-url"
chmod 0600 "$ROOT/secrets/hc-ping-url"
run
passes "an address with a trailing slash, mode 0600"
assert_eq "the trailing slash is dropped" "url = \"$ADDRESS\"" "$(tail -n 1 "$STUB_DIR/curl.stdin")"

new_case
OUT=$(PATH="$BIN:$PATH" HC_ROOT="$ROOT" STATE_DIRECTORY="$ROOT/state" "$BASH" "$SCRIPT" 2>&1)
assert_file_exists "systemd's STATE_DIRECTORY holds the state" "$ROOT/state/watch.state"

# --- liveness ---------------------------------------------------------------

echo "-- liveness"
for pair in sonos-service:8781 hue-service:8782 deck-adapter:8783 admin-app:8784; do
    new_case
    echo 000 > "$STUB_DIR/down.${pair#*:}"
    run
    fails "${pair%:*} not answering" "liveness:${pair%:*}"
done
new_case
echo 503 > "$STUB_DIR/down.8782"
run
fails "a 503" "liveness:hue-service"
new_case
echo 204 > "$STUB_DIR/down.8782"
run
fails "a 2xx that is not 200" "liveness:hue-service"

new_case
release sonos-service hue-service deck-adapter
echo 000 > "$STUB_DIR/down.8784"
rm "$STUB_DIR/id.admin-app"
run
passes "a release without admin-app does not check it"

new_case
rm "$ROOT/release.json"
run
fails "no release.json" "release-unreadable"
new_case
echo 'not json' > "$ROOT/release.json"
run
fails "a release.json that is not JSON" "release-unreadable"
new_case
echo '{"current":{"images":{}}}' > "$ROOT/release.json"
run
fails "a release.json with no app" "release-unreadable"
new_case
release "${APPS[@]}" "mystery-$CANARY"
run
fails "an app this script does not know (its name is not sent)" "unknown-app"

# --- freshness --------------------------------------------------------------

echo "-- freshness"
for name in deck_sync_ts sonos_sync_ts hue_sync_ts; do
    new_case
    age "$name" 301
    run
    fails "$name 301 s old" "stale:$name"
    new_case
    age "$name" -61
    run
    fails "$name 61 s in the future" "future:$name"
done
for seconds in 299 300 -59 -60; do
    new_case
    age hue_sync_ts "$seconds"
    run
    passes "a variable $seconds s old"
done
for body in "" "abc" "12.5" "-5" '"1800000000"' "99999999999999999999"; do
    new_case
    var sonos_sync_ts "$body"
    run
    fails "a variable reading '$body'" "unreadable:sonos_sync_ts"
done
new_case
rm "$STUB_DIR/var.deck_sync_ts"
run
fails "a variable Companion does not have" "unreadable:deck_sync_ts"
new_case
var deck_sync_ts 08
run
fails "a leading zero is not read as octal" "stale:deck_sync_ts"

new_case
echo 000 > "$STUB_DIR/down.8781"
age hue_sync_ts 400
run
fails "two checks failing together" "liveness:sonos-service stale:hue_sync_ts"

# --- restarts ---------------------------------------------------------------

echo "-- restarts"
# step SECONDS COUNT [ID]: hue-service's container reads COUNT at that time, and the watch runs.
step() {
    at "$1"
    container hue-service "${3:-idhue}" "$2"
    run
}

new_case
step 0 0
step 300 1
step 600 2
passes "two restarts in the hour"
step 900 3
fails "three restarts in the hour" "restarts:hue-service"

new_case
step 0 4
step 300 4
passes "a high count that does not rise"

new_case
step 0 0
step 3600 3
fails "a sample exactly an hour old still counts" "restarts:hue-service"
new_case
step 0 0
step 3601 3
passes "a sample over an hour old does not count"
assert_file_lacks "and it is dropped from the state" "$ROOT/state/watch.state" "sample hue-service $T0 "

new_case
step 0 0
step 300 5 idnew
passes "a new container is not a crash, whatever its count"
step 600 7 idnew
passes "the new container's two restarts"
step 900 8 idnew
fails "the new container's third restart" "restarts:hue-service"

new_case
step 0 5
step 300 0
passes "a count put back to 0 is not a restart"
step 600 3
fails "the same id going 5, 0, 3" "restarts:hue-service"

new_case
step 0 5
step 300 2
passes "5 then 2 is two restarts since 0"
step 600 3
fails "the same id going 5, 2, 3 is three" "restarts:hue-service"

new_case
step 0 0
step 900 1
step 2400 2
step 3300 3
fails "restarts spread over 55 minutes" "restarts:hue-service"
step 3900 3
fails "still failing after the first restart left the window" "restarts:hue-service"
step 4500 3
fails "still failing 20 minutes on" "restarts:hue-service"
step 5099 3
fails "still failing just under 30 minutes on" "restarts:hue-service"
step 5100 3
passes "30 minutes after it last saw the rise"

new_case
step 0 0
step 300 3
step 600 0 idnew
fails "a tripped check goes on failing when the container is replaced" "restarts:hue-service"
step 2100 0 idnew
passes "until its 30 minutes are over"

new_case
step 0 0
at 300
STUB_DOCKER_FAIL=1 run
fails "docker not answering" "docker-unreadable"
assert_eq "docker is not asked again after a failure" "1" "$(wc -l < "$STUB_DIR/docker.args" | tr -d ' ')"
step 600 3
fails "a run docker missed keeps the history" "restarts:hue-service"

new_case
rm "$STUB_DIR/count.idhue"
run
fails "a container that cannot be inspected" "docker-unreadable"
new_case
rm "$STUB_DIR/id.deck-adapter"
run
fails "a deployed app with no container" "no-container:deck-adapter"

new_case
printf 'sample hue-service %s idhue 0\nrubbish\n' "$T0" > "$ROOT/state/watch.state"
step 300 3
passes "a broken state file starts the history again"
assert_contains "and says so" "$OUT" "the state file $ROOT/state/watch.state was unreadable and is replaced"
assert_file_lacks "the broken lines are gone" "$ROOT/state/watch.state" "rubbish"
assert_file_has "the new sample is kept" "$ROOT/state/watch.state" "sample hue-service $((T0 + 300)) idhue 3"
step 600 3
assert_not_contains "a good state file is not reported" "$OUT" "was unreadable"

new_case
printf 'sample hue-service %s idhue 0\n' "$T0" > "$ROOT/state/watch.state"
chmod 0000 "$ROOT/state/watch.state"
step 300 3
if [ "$(id -u)" -ne 0 ]; then
    passes "a state file it may not read is replaced"
    assert_contains "and says so (mode)" "$OUT" "was unreadable and is replaced"
else
    ok "a state file it may not read (skipped as root)"
fi

new_case
mkdir "$ROOT/state/watch.state"
run
fails "a state file that cannot be written" "state-unwritable"

# --- the address file --------------------------------------------------------

echo "-- the address file"
new_case
rm "$ROOT/secrets/hc-ping-url"
run
assert_eq "no address file: exit status 0" "0" "$RC"
assert_eq "no address file: nothing is sent" "" "$SENT"
assert_contains "no address file: says it is not set up" "$OUT" "services: not set up (there is no $ROOT/secrets/hc-ping-url)"
echo 000 > "$STUB_DIR/down.8782"
run
assert_eq "no address file, a check failing: exit status 0" "0" "$RC"
assert_eq "no address file, a check failing: nothing is sent" "" "$SENT"

# refused_file DESCRIPTION NEEDLE: the last run failed the unit and sent nothing.
refused_file() {
    assert_eq "$1: fails the unit" "1" "$RC"
    assert_eq "$1: nothing is sent" "" "$SENT"
    assert_contains "$1: says why" "$OUT" "$2"
}

for mode in 0440 0404 0640 0444; do
    new_case
    chmod "$mode" "$ROOT/secrets/hc-ping-url"
    run
    refused_file "mode $mode" "must be readable by its owner only"
done

# bad_content DESCRIPTION PRINTF-FORMAT
bad_content() {
    new_case
    rm "$ROOT/secrets/hc-ping-url"
    # shellcheck disable=SC2059
    printf "$2" > "$ROOT/secrets/hc-ping-url"
    chmod 0400 "$ROOT/secrets/hc-ping-url"
    run
    refused_file "$1" "does not hold one https ping address"
}
bad_content "an empty file" ""
bad_content "http" "http://ping.example.test/$CANARY\n"
bad_content "no path" "https://ping.example.test\n"
bad_content "two lines" "$ADDRESS\nurl = \"https://elsewhere.example.test/x\"\n"
bad_content "a quote" "$ADDRESS\"\n"
bad_content "a space" "$ADDRESS output=/tmp/x\n"
bad_content "a carriage return" "$ADDRESS\r\n"

new_case
rm "$ROOT/secrets/hc-ping-url"
mkdir "$ROOT/secrets/hc-ping-url"
run
refused_file "a directory" "cannot be read"
new_case
rm "$ROOT/secrets/hc-ping-url"
ln -s "$ROOT/nowhere" "$ROOT/secrets/hc-ping-url"
run
refused_file "a dangling link" "cannot be read"
new_case
chmod 0000 "$ROOT/secrets/hc-ping-url"
run
if [ "$(id -u)" -ne 0 ]; then
    refused_file "a file its own user may not read" "cannot be read"
else
    ok "a file its own user may not read (skipped as root)"
fi
new_case
chmod 0000 "$ROOT/secrets"
run
chmod 0700 "$ROOT/secrets"
if [ "$(id -u)" -ne 0 ]; then
    refused_file "a secrets folder that cannot be searched is not 'not set up'" "cannot be read"
else
    ok "a secrets folder that cannot be searched (skipped as root)"
fi

# --- sending -----------------------------------------------------------------

echo "-- sending"
new_case
STUB_PING_RC=22 run
assert_eq "a refused ping: exit status 1" "1" "$RC"
assert_contains "a refused ping is named" "$OUT" "services: ping-refused"
new_case
STUB_PING_RC=6 run
assert_eq "an unsent ping: exit status 1" "1" "$RC"
assert_contains "an unsent ping is named" "$OUT" "services: ping-failed (curl exit 6)"
new_case
age hue_sync_ts 400
STUB_PING_RC=22 run
fails "a refused /log post" "stale:hue_sync_ts"
assert_contains "a refused /log post is named" "$OUT" "services: ping-refused"
new_case
age hue_sync_ts 400
STUB_PING_RC=7 run
assert_contains "an unsent /log post is named" "$OUT" "services: ping-failed (curl exit 7)"
assert_contains "the failure's address ends in /log" "$(tail -n 1 "$STUB_DIR/curl.stdin")" "$CANARY/log\""

# --- the units ----------------------------------------------------------------

echo "-- the units"
service="$UNITS/home-control-watch@.service"
timer="$UNITS/home-control-watch@.timer"
assert_file_has "the service runs as the instance's user" "$service" "User=%i"
assert_file_has "the service runs the installed script" "$service" "ExecStart=/opt/home-control/watch.sh"
assert_file_has "the service is a oneshot, so runs never overlap" "$service" "Type=oneshot"
assert_file_has "the service is bounded" "$service" "TimeoutStartSec=90"
assert_file_has "the service has a state directory" "$service" "StateDirectory=home-control-watch"
assert_file_has "the timer runs every 5 minutes" "$timer" "OnCalendar=*:0/5"
assert_file_has "the timer is punctual" "$timer" "AccuracySec=10s"
assert_file_has "the timer can be enabled" "$timer" "WantedBy=timers.target"

finish_tests
