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
# "log <body>", to sent ("ping-backup" and "log-backup <body>" for the backup's address). It answers as healthchecks.io does: status STUB_HTTP_STATUS (200) with body STUB_HTTP_BODY
# ("OK"), written as curl's -w asks, and under -f a 400 or more has no body and exits 22. STUB_PING_RC is a curl error
# instead (status 000). A send that does not arrive complains on stderr with the address, as nothing should ever pass
# that on. Otherwise a liveness probe (the status in down.<port>, else 200) or a Companion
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
        which=""
        [[ "$config" != */backup-* ]] || which="-backup"
        case "$config" in
            *'/log"') echo "log$which $body" >> "$STUB_DIR/sent" ;;
            *) echo "ping$which" >> "$STUB_DIR/sent" ;;
        esac
        status="${STUB_HTTP_STATUS:-200}"
        answer="${STUB_HTTP_BODY-OK}"
        rc=0
        if [ "${STUB_PING_RC:-0}" -ne 0 ]; then
            status=000 answer="" rc="$STUB_PING_RC"
        elif [ "$status" -ge 400 ] && [[ "$all" == *" -f "* ]]; then
            answer="" rc=22
        fi
        [ "$rc" -eq 0 ] || echo "curl: failed for $config" >&2
        # %b so that a test can give a body with a newline.
        printf '%b' "$answer"
        [[ "$all" != *'\n%{http_code}'* ]] || printf '\n%s' "$status"
        exit "$rc"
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

# docker: each file in containers/ is one line "service|oneoff|id|RestartCount|created". `compose ... ps -a -q` lists
# their ids; `inspect -f FORMAT ID...` prints their lines, and fails for an id it does not have, as docker does.
# STUB_DOCKER_FAIL=all fails every call, =inspect only the second.
cat > "$BIN/docker" <<'STUB'
#!/bin/bash
printf '%s\n' "$*" >> "$STUB_DIR/docker.args"
[ "${STUB_DOCKER_FAIL:-}" != all ] || exit 1
case "$1" in
    compose)
        for file in "$STUB_DIR"/containers/*; do
            [ ! -e "$file" ] || echo "${file##*/}"
        done ;;
    inspect)
        [ "${STUB_DOCKER_FAIL:-}" != inspect ] || exit 1
        shift 3
        rc=0
        for id in "$@"; do
            cat "$STUB_DIR/containers/$id" 2>/dev/null || rc=1
        done
        exit "$rc" ;;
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

APPS=(sonos-service hue-service deck-adapter admin-app music-service)

# new_case: a healthy world at T0.
new_case() {
    CASE=$(mktemp -d "$WORK/case.XXXXXX")
    export STUB_DIR="$CASE/stub"
    ROOT="$CASE/root"
    mkdir -p "$STUB_DIR/containers" "$ROOT/secrets" "$ROOT/state"
    unset STUB_PING_RC STUB_DOCKER_FAIL STUB_HTTP_STATUS STUB_HTTP_BODY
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

# container APP ID COUNT [CREATED] [ONEOFF]: one container; also_container adds one beside the app's others.
also_container() {
    printf '%s|%s|%s|%s|%s\n' "$1" "${5:-False}" "$2" "$3" "${4:-2026-12-01T00:00:00.5Z}" > "$STUB_DIR/containers/$2"
}
no_container() {
    local file
    for file in "$STUB_DIR"/containers/*; do
        [ ! -e "$file" ] || ! grep -q "^$1|" "$file" || rm "$file"
    done
}
container() {
    no_container "$1"
    also_container "$@"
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
    OUT=$(PATH="$BIN:$PATH" HC_ROOT="$ROOT" HC_STATE_DIR="$ROOT/state" HC_BACKUP_DIR="$ROOT/backup" \
        "$BASH" "$SCRIPT" 2>&1)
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
# bounds: the --max-time of each curl call, in order, "none" for a call without one.
bounds() {
    awk '{ b = "none"; for (i = 1; i < NF; i++) if ($i == "--max-time") b = $(i + 1); printf "%s ", b }' "$STUB_DIR/curl.args"
}
assert_eq "5 probes and 3 variables at 5 s, the ping at 10 s" "5 5 5 5 5 5 5 5 10 " "$(bounds)"
assert_eq "each docker call is bounded at 10 s" "10 docker 10 docker " \
    "$(awk '{ printf "%s %s ", $1, $2 }' "$STUB_DIR/timeout.args")"
assert_eq "docker is called twice for five apps" "2" "$(wc -l < "$STUB_DIR/docker.args" | tr -d ' ')"
assert_eq "one ps for the whole compose project" \
    "compose --project-directory $ROOT -f $ROOT/compose.yaml ps -a -q" "$(sed -n 1p "$STUB_DIR/docker.args")"
assert_contains "one inspect of all of them, by service label, id, count and time" "$(sed -n 2p "$STUB_DIR/docker.args")" \
    'inspect -f {{index .Config.Labels "com.docker.compose.service"}}|{{index .Config.Labels "com.docker.compose.oneoff"}}|{{.Id}}|{{.RestartCount}}|{{.Created}} idadmin iddeck idhue idmusic idsonos'
echo 000 > "$STUB_DIR/down.8782"
run
assert_eq "the /log post is bounded at 10 s too" "5 5 5 5 5 5 5 5 10 " "$(bounds)"

new_case
release hue-service
run
assert_eq "docker is called twice for one app" "2" "$(wc -l < "$STUB_DIR/docker.args" | tr -d ' ')"

new_case
printf 'services:\n' > "$ROOT/compose.images.yaml"
run
assert_contains "the override file is used when there is one" "$(cat "$STUB_DIR/docker.args")" \
    "-f $ROOT/compose.yaml -f $ROOT/compose.images.yaml ps -a -q"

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
for pair in sonos-service:8781 hue-service:8782 deck-adapter:8783 admin-app:8784 music-service:8785; do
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
no_container admin-app
run
passes "a release without admin-app does not check it"

new_case
release sonos-service hue-service deck-adapter admin-app
echo 000 > "$STUB_DIR/down.8785"
no_container music-service
run
passes "a release without music-service does not check it"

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

# Three restarts seen in the last hour: the first was counted from a sample that is by then over an hour old.
new_case
step 0 0
step 301 1
step 1801 2
passes "two restarts so far"
step 3601 3
fails "the restart after a sample that has just left the hour still counts" "restarts:hue-service"

# samples "SECONDS-AGO COUNT [ID]"...: the saved samples; then a run in which the container reads 3.
samples() {
    local one ago count id
    : > "$ROOT/state/watch.state"
    for one in "$@"; do
        read -r ago count id <<< "$one"
        echo "sample hue-service $((T0 - ago)) ${id:-idhue} $count" >> "$ROOT/state/watch.state"
    done
    container hue-service idhue 3
    run
}

new_case
samples "3900 0" "3600 3"
fails "an increase whose later sample is exactly an hour old counts" "restarts:hue-service"
new_case
samples "3900 0" "3601 3"
passes "an increase whose later sample is over an hour old does not"
new_case
samples "4200 0"
fails "a baseline 600 s older than the hour counts" "restarts:hue-service"
new_case
samples "4201 0"
passes "a baseline 601 s older than the hour does not"
assert_file_lacks "and it is dropped from the state" "$ROOT/state/watch.state" " $((T0 - 4201)) "
new_case
samples "3700 0 idold"
passes "a baseline from another container is not counted from"
assert_file_lacks "and it is dropped" "$ROOT/state/watch.state" "idold"
new_case
samples "3700 5"
fails "a count put back to 0 since the baseline counts from 0" "restarts:hue-service"
new_case
samples "4100 0" "4000 1" "3700 3" "300 3"
passes "only the newest sample before the hour is the baseline"
assert_eq "and only it is kept" "$((T0 - 3700)) $((T0 - 300)) $T0 " \
    "$(awk '$1 == "sample" && $2 == "hue-service" { printf "%s ", $3 }' "$ROOT/state/watch.state")"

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
fails "still three while the first sample is the baseline" "restarts:hue-service"
step 4501 3
fails "still failing when only one restart is left in the hour" "restarts:hue-service"
step 5699 3
fails "still failing just under 30 minutes after it last saw the rise" "restarts:hue-service"
step 5700 3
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
STUB_DOCKER_FAIL=all run
fails "docker not answering" "docker-unreadable"
assert_eq "docker is not asked again after a failure" "1" "$(wc -l < "$STUB_DIR/docker.args" | tr -d ' ')"
step 600 3
fails "a run docker missed keeps the history" "restarts:hue-service"
at 900
STUB_DOCKER_FAIL=all run
fails "a trip is held when docker cannot say" "restarts:hue-service docker-unreadable"

new_case
STUB_DOCKER_FAIL=inspect run
fails "an inspect that fails" "docker-unreadable"
new_case
also_container hue-service idodd "x"
run
fails "an inspect line that does not read" "docker-unreadable"
new_case
no_container deck-adapter
run
fails "a deployed app with no container" "no-container:deck-adapter"
new_case
rm "$STUB_DIR/containers"/*
run
fails "no container at all" \
    "no-container:admin-app no-container:deck-adapter no-container:hue-service no-container:music-service no-container:sonos-service"
assert_eq "and nothing to inspect" "1" "$(wc -l < "$STUB_DIR/docker.args" | tr -d ' ')"

# each app's sample is its own, and a container of a service that is not deployed is nobody's
new_case
container sonos-service idsonos 1
container hue-service idhue 2
container deck-adapter iddeck 3
container admin-app idadmin 4
container music-service idmusic 5
also_container hue-service-old idzzz 9 2027-01-01T00:00:00Z
run
for pair in sonos-service:idsonos:1 hue-service:idhue:2 deck-adapter:iddeck:3 admin-app:idadmin:4 music-service:idmusic:5; do
    IFS=: read -r app id count <<< "$pair"
    assert_eq "$app's sample is its own container's" "sample $app $T0 $id $count" \
        "$(grep "^sample $app " "$ROOT/state/watch.state")"
done

# two containers of one app: the one created last, whatever their ids; equal times, the higher id; never a `compose run`
new_case
container hue-service idzzz 1 2026-12-01T10:00:00Z
also_container hue-service idaaa 2 2026-12-01T11:00:00Z
also_container hue-service idrun 7 2026-12-01T12:00:00Z True
run
assert_eq "the container created last counts" "sample hue-service $T0 idaaa 2" \
    "$(grep '^sample hue-service ' "$ROOT/state/watch.state")"
new_case
container hue-service idaaa 1 2026-12-01T10:00:00Z
also_container hue-service idzzz 2 2026-12-01T10:00:00Z
run
assert_eq "created at the same time: the higher id" "sample hue-service $T0 idzzz 2" \
    "$(grep '^sample hue-service ' "$ROOT/state/watch.state")"

# --- a clock that was wrong ---------------------------------------------------

new_case
year=31536000
step $year 0
step $((year + 300)) 3
fails "tripped while the clock was a year ahead" "restarts:hue-service"
step 0 3
passes "the clock put right: the trip and the samples from ahead are gone"

new_case
printf 'trip hue-service %s\n' $((T0 + 1800)) > "$ROOT/state/watch.state"
run
fails "a saved trip that ends as far ahead as one can" "restarts:hue-service"
new_case
printf 'trip hue-service %s\n' $((T0 + 1801)) > "$ROOT/state/watch.state"
run
passes "a saved trip that ends further ahead than that is ignored"

# future_samples SECONDS: two samples three restarts apart, that far ahead of the clock.
future_samples() {
    printf 'sample hue-service %s idhue 0\nsample hue-service %s idhue 3\n' $((T0 + $1)) $((T0 + $1)) \
        > "$ROOT/state/watch.state"
    container hue-service idhue 3
    run
}
new_case
future_samples 3600
fails "samples an hour ahead still count" "restarts:hue-service"
new_case
future_samples 3601
passes "samples more than an hour ahead are dropped"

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
# answered OUTCOME DESCRIPTION: with the stub's answer set by the STUB_ variables in the environment, a ping and a /log
# post each say OUTCOME, exit 1 and never show the site's body.
answered() {
    local outcome="$1" description="$2" kind
    for kind in ping log; do
        new_case_keeping_answer
        [ "$kind" = ping ] || age hue_sync_ts 400
        run
        assert_eq "$description ($kind): exit status 1" "1" "$RC"
        assert_contains "$description ($kind): $outcome" "$OUT" "watch: services: $outcome"
        [ -z "${STUB_HTTP_BODY:-}" ] || assert_not_contains "$description ($kind): the body is not logged" "$OUT" "$STUB_HTTP_BODY"
        assert_eq "$description ($kind): sent once" "$kind" "$(cut -d' ' -f1 <<< "$SENT")"
    done
}
new_case_keeping_answer() {
    local s="${STUB_HTTP_STATUS-}" b="${STUB_HTTP_BODY-unset}" r="${STUB_PING_RC-}"
    new_case
    [ -z "$s" ] || export STUB_HTTP_STATUS="$s"
    [ "$b" = unset ] || export STUB_HTTP_BODY="$b"
    [ -z "$r" ] || export STUB_PING_RC="$r"
}
# with STATUS BODY OUTCOME DESCRIPTION
with() {
    export STUB_HTTP_STATUS="$1" STUB_HTTP_BODY="$2"
    answered "$3" "$4"
    unset STUB_HTTP_STATUS STUB_HTTP_BODY
}
with 200 "OK (not found)" "ping-refused" "an address the site does not know"
with 200 "OK (rate limited)" "ping-failed" "a ping the site ignored"
with 200 "OKAY" "ping-failed" "a 200 with another body"
with 200 "" "ping-failed" "a 200 with no body"
with 200 "<html>$CANARY</html>" "ping-failed" "a 200 page that holds the address"
with 201 "OK" "ping-failed" "another 2xx"
with 301 "OK" "ping-refused" "a redirect"
with 404 "not found" "ping-refused" "a 404"
with 429 "too many" "ping-refused" "another 4xx"
with 500 "oops" "ping-failed" "a 500"
with 503 "oops" "ping-failed" "a 503"
export STUB_PING_RC=6
answered "ping-failed (curl exit 6)" "a curl error"
export STUB_PING_RC=28
answered "ping-failed (curl exit 28)" "a send that times out"
unset STUB_PING_RC

new_case
STUB_HTTP_BODY='OK\n' run
passes "a body of OK with a newline"
new_case
age hue_sync_ts 400
run
fails "a /log post that arrives" "stale:hue_sync_ts"
assert_not_contains "and says nothing of the sending" "$OUT" "watch: services: ping-"
assert_contains "the failure's address ends in /log" "$(tail -n 1 "$STUB_DIR/curl.stdin")" "$CANARY/log\""

# --- the backup's check ------------------------------------------------------

# The backup's check has its own cases, each in its own directory, so they run beside the units' and are counted after.
backup_cases() {
    T_PASS=0
    T_FAIL=0
    echo "-- the backup's check"
    BACKUP_ADDRESS="https://ping.example.test/backup-$CANARY"
    HOURS36=129600
    DAYS8=734400   # 8 days 12 hours
    # mark NAME AGE: that marker holds a time AGE seconds ago (negative: ahead).
    mark() { echo $(($(cat "$STUB_DIR/now") - $2)) > "$ROOT/backup/$1"; }
    # backup_case: a healthy world with the backup's check set up, a fresh last backup and no off-box place.
    backup_case() {
        new_case
        mkdir -p "$ROOT/backup"
        printf '%s\n' "$BACKUP_ADDRESS" > "$ROOT/secrets/hc-ping-url-backup"
        chmod 0400 "$ROOT/secrets/hc-ping-url-backup"
        mark last-backup 3600
    }
    place() { printf '# the other machine\nCOPY_TO=nas:backups\n' > "$ROOT/backup.env"; }
    # backup_passes DESCRIPTION
    backup_passes() {
        assert_eq "$1: exit status 0" "0" "$RC"
        assert_eq "$1: both pinged" $'ping\nping-backup' "$SENT"
    }
    # backup_fails DESCRIPTION CODES: the services' ping still goes; the backup's check gets the codes only.
    backup_fails() {
        assert_eq "$1: exit status 1" "1" "$RC"
        assert_eq "$1: services pinged, the backup sends exactly these" $'ping\nlog-backup '"$2" "$SENT"
        assert_contains "$1: the journal has the codes" "$OUT" "watch: backup: FAILED $2"
    }

    backup_case
    run
    backup_passes "a fresh backup"
    assert_contains "it says the copy is not checked" "$OUT" "no off-box place is set in backup.env"
    assert_contains "the backup's address reaches curl on standard input" "$(cat "$STUB_DIR/curl.stdin")" \
        "url = \"$BACKUP_ADDRESS\""

    for name in last-backup last-copy; do
        limit=$HOURS36
        [ "$name" = last-backup ] || limit=$DAYS8
        for age in $((limit - 1)) 0 -60; do
            backup_case
            place
            mark last-copy 3600
            mark "$name" "$age"
            run
            backup_passes "$name $age s old"
        done
        for age in "$limit" $((limit + 1)); do
            backup_case
            place
            mark last-copy 3600
            mark "$name" "$age"
            run
            backup_fails "$name $age s old" "stale:$name"
        done
        backup_case
        place
        mark last-copy 3600
        mark "$name" -61
        run
        backup_fails "$name 61 s in the future" "future:$name"
        backup_case
        place
        mark last-copy 3600
        rm "${ROOT:?}/backup/${name:?}"
        run
        backup_fails "no $name marker" "stale:$name"
        bodies=("" "abc")
        [ "$name" != last-backup ] || bodies+=("12.5" "-5" "99999999999999999999" $'1800000000\n5')
        for body in "${bodies[@]}"; do
            backup_case
            place
            mark last-copy 3600
            printf '%s' "$body" > "$ROOT/backup/$name"
            run
            backup_fails "$name reading '$body'" "unreadable:$name"
        done
        backup_case
        place
        mark last-copy 3600
        rm "${ROOT:?}/backup/${name:?}"
        mkdir "$ROOT/backup/$name"
        run
        backup_fails "$name a directory" "unreadable:$name"
    done

    backup_case
    place
    run
    backup_fails "a place set and never copied" "stale:last-copy"
    mark last-backup $HOURS36
    run
    backup_fails "both overdue" "stale:last-backup stale:last-copy"

    # what counts as a place being set
    for content in "" "# COPY_TO=nas:x" $'\n  \n\t# x'; do
        backup_case
        printf '%s' "$content" > "$ROOT/backup.env"
        run
        backup_passes "backup.env '$content' sets nothing"
    done
    for content in "COPY_TO=nas:x" "copy_to=nas" "# c"$'\n'"COPY_TO=" "COPY_TO=nas:x # no newline"; do
        backup_case
        printf '%s' "$content" > "$ROOT/backup.env"
        run
        backup_fails "backup.env '$content' sets something" "stale:last-copy"
    done
    backup_case
    mkdir "$ROOT/backup.env"
    run
    backup_fails "a backup.env that is a directory" "stale:last-copy"
    backup_case
    ln -s "$ROOT/nowhere" "$ROOT/backup.env"
    run
    backup_fails "a backup.env that is a dangling link" "stale:last-copy"
    backup_case
    printf '# x\n' > "$ROOT/backup.env"
    chmod 0000 "$ROOT/backup.env"
    run
    if [ "$(id -u)" -ne 0 ]; then
        backup_fails "a backup.env it may not read" "stale:last-copy"
    else
        ok "a backup.env it may not read (skipped as root)"
    fi

    # each check goes its own way
    backup_case
    echo 000 > "$STUB_DIR/down.8782"
    run
    assert_eq "a dead service: the backup's ping still goes" $'log liveness:hue-service\nping-backup' "$SENT"
    assert_eq "a dead service: exit status 1" "1" "$RC"
    backup_case
    mark last-backup $HOURS36
    echo 000 > "$STUB_DIR/down.8782"
    run
    assert_eq "both checks failing: each gets its own codes" \
        $'log liveness:hue-service\nlog-backup stale:last-backup' "$SENT"

    backup_case
    rm "${ROOT:?}/secrets/hc-ping-url-backup"
    mark last-backup $HOURS36
    run
    passes "no backup address file: the services' check alone"
    assert_contains "no backup address file: says it is not set up" "$OUT" \
        "backup: not set up (there is no $ROOT/secrets/hc-ping-url-backup)"
    backup_case
    chmod 0440 "$ROOT/secrets/hc-ping-url-backup"
    run
    assert_eq "a group-readable backup address: fails the unit" "1" "$RC"
    assert_eq "a group-readable backup address: only the services pinged" "ping" "$SENT"
    backup_case
    rm "${ROOT:?}/secrets/hc-ping-url"
    run
    assert_eq "no services address: the backup is still pinged" "ping-backup" "$SENT"

    # every call at its bound still ends before the unit's start timeout
    backup_case
    run
    assert_eq "5 probes and 3 variables at 5 s, then two pings at 10 s" "5 5 5 5 5 5 5 5 10 10 " "$(bounds)"
    total=$(($(bounds | tr ' ' '+')0 + $(awk '{ s += $1 } END { print s }' "$STUB_DIR/timeout.args")))
    assert_eq "with every call at its bound a run takes 80 s" "80" "$total"
    limit=$(sed -n 's/^TimeoutStartSec=//p' "$UNITS/home-control-watch@.service")
    assert_eq "which the unit's start timeout allows" "yes" "$([ "$total" -lt "$limit" ] && echo yes || echo no)"
    echo "$T_PASS $T_FAIL" > "$WORK/backup.counts"
}
backup_cases > "$WORK/backup.log" 2>&1 &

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

wait
cat "$WORK/backup.log"
# A block that died counts as a failure.
if read -r passed failed < "$WORK/backup.counts"; then
    T_PASS=$((T_PASS + passed))
    T_FAIL=$((T_FAIL + failed))
else
    bad "the backup's cases did not finish"
fi

finish_tests
