#!/bin/bash
# Tests scripts/backup.sh (docs/STEP-7.md sections 3 and 5) with fake curl, rsync, date, sleep, sync, timeout, and
# thin wrappers round flock, tar, cp, mv and rm, on PATH. jq, gzip and the real tar, cp, mv, rm and flock do the work.
# Nothing here touches a network or a host: every name is made up, and secret-looking canaries must reach neither the
# archive nor the output.

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=/dev/null
. "$HERE/helpers.sh"
SCRIPT="$HERE/../backup.sh"
UNITS="$HERE/../systemd"

WORK=$(mktemp -d)
trap 'chmod -R u+rwx "${WORK:?}" 2>/dev/null; rm -rf "${WORK:?}"' EXIT

if ! command -v flock >/dev/null 2>&1; then
    echo "flock is required to run this test (Ubuntu: util-linux; macOS: brew install flock)"
    exit 1
fi

# Canaries: the place off the box, a password inside the export, a secret file.
FAR="canary-user@canary-host.example.test:canary/dir"
PASSWORD="canary-password-91ac"
SECRET="canary-secret-5be2"
T0=1800000000

# --- stubs ------------------------------------------------------------------

BIN="$WORK/bin"
mkdir -p "$BIN"

# curl: every argument list goes to curl.args. The export: fails (curl 7) while the clock is before up-at, or with
# STUB_EXPORT_RC; else writes export.gz to the -o file. The adapter's variables: variables.json, or a failure (22)
# when there is none.
cat > "$BIN/curl" <<'STUB'
#!/bin/bash
printf '%s\n' "$*" >> "$STUB_DIR/curl.args"
url="${*: -1}"
# probe WHAT: whether a deploy could take its lock now.
probe() {
    [ -e "$STUB_LOCK" ] || return 0
    if "$STUB_FLOCK" -n -x "$STUB_LOCK" true; then echo "$1 free"; else echo "$1 held"; fi >> "$STUB_DIR/probes"
}
case "$url" in
    *:8000/int/export/full*)
        probe export
        cat "$STUB_DIR/now" >> "$STUB_DIR/export.tries"
        # A try that takes STUB_TRY_SECONDS moves the clock on.
        echo $(($(cat "$STUB_DIR/now") + ${STUB_TRY_SECONDS:-0})) > "$STUB_DIR/now"
        if [ -f "$STUB_DIR/up-at" ] && [ "$(cat "$STUB_DIR/now")" -lt "$(cat "$STUB_DIR/up-at")" ]; then exit 7; fi
        [ -z "${STUB_EXPORT_RC:-}" ] || { echo "curl: failed" >&2; exit "$STUB_EXPORT_RC"; }
        while [ "$#" -gt 0 ]; do
            [ "$1" != -o ] || cp "$STUB_DIR/export.gz" "$2"
            shift
        done ;;
    *:8783/v1/variables)
        [ -f "$STUB_DIR/variables.json" ] || exit 22
        cat "$STUB_DIR/variables.json" ;;
    *) exit 3 ;;
esac
STUB

# date: the clock in the file now, and the day in the file today.
cat > "$BIN/date" <<'STUB'
#!/bin/bash
case "${1:-}" in
    +%s) cat "$STUB_DIR/now" ;;
    +%Y-%m-%d) cat "$STUB_DIR/today" ;;
    *) exit 1 ;;
esac
STUB

# sleep: moves the clock on instead of waiting.
cat > "$BIN/sleep" <<'STUB'
#!/bin/bash
echo "$1" >> "$STUB_DIR/sleeps"
echo $(($(cat "$STUB_DIR/now") + $1)) > "$STUB_DIR/now"
STUB

cat > "$BIN/sync" <<'STUB'
#!/bin/bash
[ -z "${STUB_SYNC_FAIL:-}" ] || exit 1
STUB

cat > "$BIN/timeout" <<'STUB'
#!/bin/bash
printf '%s\n' "$*" >> "$STUB_DIR/timeout.args"
shift
exec "$@"
STUB

# rsync: logs its arguments one a line and "copies" each file into far/. With STUB_RSYNC_RC it copies only the first
# (a partial copy), complains with the destination, as nothing should ever pass that on, and exits with that status.
cat > "$BIN/rsync" <<'STUB'
#!/bin/bash
printf '%s\n' "$@" > "$STUB_DIR/rsync.args"
files=()
seen=0
for arg in "$@"; do
    if [ "$seen" -eq 1 ]; then files+=("$arg"); fi
    [ "$arg" != -- ] || seen=1
done
dest="${files[${#files[@]}-1]}"
unset "files[${#files[@]}-1]"
if [ -n "${STUB_RSYNC_RC:-}" ]; then
    cp "${files[0]}" "$STUB_DIR/far/"
    echo "rsync: connection to $dest closed" >&2
    exit "$STUB_RSYNC_RC"
fi
cp "${files[@]}" "$STUB_DIR/far/"
STUB

# flock: the real one, its arguments logged. STUB_FLOCK_NOWAIT turns the waits into none. A wait for the deploy lock
# makes the file "waiting", for a test's deploy to see.
REAL_FLOCK=$(command -v flock)
cat > "$BIN/flock" <<STUB
#!/bin/bash
printf '%s\n' "\$*" >> "\$STUB_DIR/flock.args"
[[ "\$*" != *" -s 7" ]] || : > "\$STUB_DIR/waiting"
if [ -n "\${STUB_FLOCK_NOWAIT:-}" ] && [ "\$1" = -w ]; then shift 2; set -- -n "\$@"; fi
exec "$REAL_FLOCK" "\$@"
STUB

# tar, cp, mv, rm: the real ones, except that STUB_FAIL="tool:pattern" makes that tool fail when an argument matches
# the pattern (a full disk, a failed rename).
for tool in tar cp mv rm; do
    real=$(command -v "$tool")
    cat > "$BIN/$tool" <<STUB
#!/bin/bash
# The copies of the three files and the archive note whether a deploy could take its lock. STUB_LOCK_APPEARS makes the
# lock during a copy, as a deploy starting then would.
if [ "$tool" = cp ] && [[ "\${1:-}" == "\$HC_ROOT/"* ]] && [ -n "\${STUB_LOCK_APPEARS:-}" ]; then : > "\$STUB_LOCK"; fi
if { [ "$tool" = cp ] && [[ "\${1:-}" == "\$HC_ROOT/"* ]]; } || { [ "$tool" = tar ] && [ "\${1:-}" = -czf ]; }; then
    if [ -e "\$STUB_LOCK" ]; then
        if "\$STUB_FLOCK" -n -x "\$STUB_LOCK" true; then state=free; else state=held; fi
        echo "$tool \$state" >> "\$STUB_DIR/probes"
    fi
fi
if [[ "\${STUB_FAIL:-}" == "$tool:"* ]]; then
    for arg in "\$@"; do
        case "\$arg" in
            \${STUB_FAIL#*:}) echo "$tool: injected failure" >&2; exit 1 ;;
        esac
    done
fi
exec "$real" "\$@"
STUB
done
chmod +x "$BIN"/*

# --- harness ----------------------------------------------------------------

export STUB_FLOCK="$REAL_FLOCK"
# deploy.sh's own writer of the override, so that the check is tried on the form it really writes.
eval "$(sed -n '/^write_override() {/,/^}/p' "$HERE/../deploy.sh")"
# image MODULE DIGIT: a made-up image line, "module=reference".
image() { printf '%s=registry.example.test/%s@sha256:%s' "$1" "$1" "$(printf '%064d' "$2")"; }
# override LINE...: compose.images.yaml holds them. release LINE...: release.json does.
override() { override_file="$ROOT/compose.images.yaml" write_override "$(printf '%s\n' "$@")"; }
release() {
    printf '%s\n' "$@" | jq -R -s '{current: {version: "v1.0.0",
        images: ([split("\n")[] | select(length > 0) | split("=") | {(.[0]): .[1]}] | add)}, previous: null}' \
        > "$ROOT/release.json"
}

# An export with names that are not the example house's.
export_json() {
    jq -nc --arg p "$PASSWORD" '{version: 12, type: "full", companionBuild: "5.1.3+1234-made-up",
        pages: {"1": {name: "PAGE"}}, instances: {"connection-made-up": {secret: $p}},
        custom_variables: ({deck_sync_ts: {}, deck_last_error: {}, hue_link: {}, sonos_link: {}, hue_sync_ts: {},
            sonos_sync_ts: {}, sonos_room_pantry_volume: {}})}'
}
# give_export JSON: what Companion answers, gzipped.
give_export() { printf '%s' "$1" | gzip -c > "$STUB_DIR/export.gz"; }
# give_names NAME...: what the adapter answers.
give_names() {
    printf '%s\n' "$@" | jq -R -s '{variables: [split("\n")[] | select(length > 0) | {name: ., status: "ok"}]}' \
        > "$STUB_DIR/variables.json"
}

new_case() {
    CASE=$(mktemp -d "$WORK/case.XXXXXX")
    export STUB_DIR="$CASE/stub"
    ROOT="$CASE/root"
    BASE="$CASE/backup"
    STORE="$BASE/backups"
    mkdir -p "$STUB_DIR/far" "$ROOT/secrets"
    unset STUB_LOCK_APPEARS STUB_TRY_SECONDS STUB_EXPORT_RC STUB_RSYNC_RC STUB_FAIL STUB_SYNC_FAIL STUB_FLOCK_NOWAIT
    echo "$T0" > "$STUB_DIR/now"
    echo 2027-01-13 > "$STUB_DIR/today"   # a Wednesday
    echo "made-up config" > "$ROOT/config.yaml"
    export STUB_LOCK="$ROOT/deploy.lock" HC_ROOT="$ROOT"
    override "$(image hue-service 1)" "$(image deck-adapter 1)"
    release "$(image hue-service 1)" "$(image deck-adapter 1)"
    echo "$SECRET" > "$ROOT/secrets/hue.app-key"
    echo "$SECRET" > "$ROOT/secrets/gh-token"
    give_export "$(export_json)"
    give_names deck_sync_ts sonos_room_pantry_volume
}

# run [--copy]: OUT, RC. No canary may be in the output.
run() {
    rm -f "${STUB_DIR:?}/probes" "${STUB_DIR:?}/curl.args" "${STUB_DIR:?}/export.tries" "${STUB_DIR:?}/sleeps" \
        "${STUB_DIR:?}/rsync.args" "${STUB_DIR:?}/flock.args" "${STUB_DIR:?}/timeout.args"
    OUT=$(PATH="$BIN:$PATH" HC_ROOT="$ROOT" HC_BACKUP_DIR="$BASE" "$BASH" "$SCRIPT" "$@" 2>&1)
    RC=$?
    if [ -n "${HC_TEST_VERBOSE:-}" ]; then printf '%s\n' "$OUT" | sed 's/^/    | /'; fi
    local canary
    for canary in "$PASSWORD" "$SECRET" canary-host canary-user canary/dir pantry PAGE connection-made-up; do
        if grep -qF -- "$canary" <<< "$OUT"; then bad "'$canary' is in the output"; fi
    done
}

# names_in DIR: everything in it, on one line.
names_in() { (cd "$1" 2>/dev/null && find . -mindepth 1 -maxdepth 1 | sed 's|^\./||' | LC_ALL=C sort | tr '\n' ' ' | sed 's/ $//'); }
listing() { names_in "$STORE"; }
far_listing() { names_in "$STUB_DIR/far"; }
mark() { cat "$BASE/$1" 2>/dev/null || echo none; }
mode_of() { stat -c %a "$1" 2>/dev/null || stat -f %Lp "$1"; }
TONIGHT="home-control-2027-01-13.tar.gz"
EARLIER="home-control-2027-01-12.tar.gz"

# earlier: yesterday's backup and marker.
earlier() {
    mkdir -p "$STORE"
    echo "yesterday" > "$STORE/$EARLIER"
    echo $((T0 - 86400)) > "$BASE/last-backup"
}

# untouched DESCRIPTION: the run failed and left yesterday's backup, its marker and nothing else.
untouched() {
    assert_eq "$1: exit status 1" "1" "$RC"
    assert_eq "$1: only the earlier backup is there" "$EARLIER" "$(listing)"
    assert_eq "$1: the earlier backup is as it was" "yesterday" "$(cat "$STORE/$EARLIER")"
    assert_eq "$1: the marker is as it was" "$((T0 - 86400))" "$(mark last-backup)"
}

# --- a good backup ------------------------------------------------------------

echo "-- a good backup"
new_case
earlier
run
assert_eq "exit status 0" "0" "$RC"
assert_eq "tonight's backup is beside the earlier one, and no leftovers" "$EARLIER $TONIGHT" "$(listing)"
assert_eq "the marker holds the time" "$T0" "$(mark last-backup)"
assert_eq "the archive is 0600" "600" "$(mode_of "$STORE/$TONIGHT")"
assert_eq "the directory of backups is 0700" "700" "$(mode_of "$STORE")"
assert_eq "exactly these five files are in it" \
    "companion-version.txt compose.images.yaml config.yaml home-control.companionconfig release.json" \
    "$(tar -tzf "$STORE/$TONIGHT" | LC_ALL=C sort | tr '\n' ' ' | sed 's/ $//')"
mkdir "$CASE/open"
tar -xzf "$STORE/$TONIGHT" -C "$CASE/open"
assert_eq "the export is kept as Companion gave it" "" \
    "$(cmp "$STUB_DIR/export.gz" "$CASE/open/home-control.companionconfig" 2>&1)"
assert_eq "Companion's version is noted" "5.1.3+1234-made-up" "$(cat "$CASE/open/companion-version.txt")"
assert_eq "config.yaml is the host's" "made-up config" "$(cat "$CASE/open/config.yaml")"
assert_not_contains "nothing from secrets/ is in the archive" "$(cat "$CASE/open"/*)" "$SECRET"
assert_contains "the export is asked for with a 60 s bound" "$(cat "$STUB_DIR/curl.args")" \
    "-q -fsS --max-time 60 -o $STORE/.tmp.backup."
assert_contains "from Companion's full export" "$(cat "$STUB_DIR/curl.args")" \
    "http://127.0.0.1:8000/int/export/full?format=json-gz"
assert_contains "the adapter is asked with a 10 s bound" "$(cat "$STUB_DIR/curl.args")" \
    "-q -fsS --max-time 10 http://127.0.0.1:8783/v1/variables"
assert_eq "the run lock is not waited for, the store's for 120 s" "-n 8 -w 120 9" \
    "$(tr '\n' ' ' < "$STUB_DIR/flock.args" | sed 's/ $//')"
run
assert_eq "a second run the same day replaces that day's" "$EARLIER $TONIGHT" "$(listing)"

# STATE_DIRECTORY, as systemd gives it
new_case
OUT=$(PATH="$BIN:$PATH" HC_ROOT="$ROOT" STATE_DIRECTORY="$BASE" "$BASH" "$SCRIPT" 2>&1)
assert_file_exists "systemd's STATE_DIRECTORY holds the backups" "$STORE/$TONIGHT"

# --- the owner's music list -------------------------------------------------

echo "-- the music list"
# members: the names in tonight's archive, on one line.
members() { tar -tzf "$STORE/$TONIGHT" | LC_ALL=C sort | tr '\n' ' ' | sed 's/ $//'; }
FIVE="companion-version.txt compose.images.yaml config.yaml home-control.companionconfig release.json"
SIX="companion-version.txt compose.images.yaml config.yaml home-control.companionconfig music.yaml release.json"

new_case
mkdir "$ROOT/music"
printf 'entries:\n  canary-entry: {name: canary-name}\n' > "$ROOT/music/music.yaml"
: > "$ROOT/deploy.lock"
run
assert_eq "with a list: exit status 0" "0" "$RC"
assert_eq "with a list: it is in the archive, by its bare name" "$SIX" "$(members)"
mkdir "$CASE/open"
tar -xzf "$STORE/$TONIGHT" -C "$CASE/open"
assert_eq "with a list: as it is on the host" "" "$(cmp "$ROOT/music/music.yaml" "$CASE/open/music.yaml" 2>&1)"
assert_not_contains "with a list: nothing of it is in the output" "$OUT" "canary-entry"
assert_eq "with a list: copied under the deploy lock too" \
    "export free cp held cp held cp held cp held tar free" "$(tr '\n' ' ' < "$STUB_DIR/probes" | sed 's/ $//')"

new_case
mkdir "$ROOT/music"
printf ': not : yaml [\n' > "$ROOT/music/music.yaml"
run
assert_eq "a wrong list is backed up as it is" "0 $SIX" "$RC $(members)"

new_case
run
assert_eq "no music folder: a backup without it" "0 $FIVE" "$RC $(members)"
new_case
mkdir "$ROOT/music"
echo "another file" > "$ROOT/music/notes.txt"
run
assert_eq "no music.yaml: nothing else of the folder is taken" "0 $FIVE" "$RC $(members)"

new_case
earlier
mkdir "$ROOT/music"
ln -s ../secrets/gh-token "$ROOT/music/music.yaml"
run
untouched "a list that is a link"
assert_contains "a list that is a link: says so" "$OUT" "music.yaml is a link, not a file or unreadable"

new_case
earlier
mkdir "$ROOT/music"
ln -s nowhere "$ROOT/music/music.yaml"
run
untouched "a list that is a dangling link"

new_case
earlier
mkdir -p "$ROOT/music/music.yaml"
run
untouched "a folder where the list goes"

# Root reads and enters anything, so these two cannot be made to fail as root.
if [ "$(id -u)" -ne 0 ]; then
    new_case
    earlier
    mkdir "$ROOT/music"
    echo "entries: {}" > "$ROOT/music/music.yaml"
    chmod 000 "$ROOT/music/music.yaml"
    run
    untouched "a list that cannot be read"

    new_case
    earlier
    mkdir "$ROOT/music"
    echo "entries: {}" > "$ROOT/music/music.yaml"
    chmod 600 "$ROOT/music"
    run
    chmod 700 "$ROOT/music"
    untouched "a music folder that cannot be entered"
    assert_contains "a music folder that cannot be entered: says so" "$OUT" "the music folder cannot be entered"
fi

new_case
earlier
mkdir "$ROOT/music"
echo "entries: {}" > "$ROOT/music/music.yaml"
export 'STUB_FAIL=cp:*/music.yaml'
run
untouched "a list that cannot be copied"
assert_contains "a list that cannot be copied: says so" "$OUT" "cannot copy music.yaml"

# --- the check of the export --------------------------------------------------

echo "-- the export"
# rejects DESCRIPTION MESSAGE JSON
rejects() {
    new_case
    earlier
    give_export "$3"
    run
    untouched "$1"
    assert_contains "$1: says why" "$OUT" "$2"
}
good=$(export_json)
rejects "a wrong type" "type is not 'full'" "$(jq -c '.type = "page"' <<< "$good")"
rejects "no page" "has no page" "$(jq -c '.pages = {}' <<< "$good")"
rejects "pages missing" "has no page" "$(jq -c 'del(.pages)' <<< "$good")"
rejects "no connection" "has no connection" "$(jq -c '.instances = {}' <<< "$good")"
rejects "a variable the deck uses is missing" "lacks 1 of the deck's variables" \
    "$(jq -c 'del(.custom_variables.sonos_room_pantry_volume)' <<< "$good")"
rejects "no variables at all" "lacks 2 of the deck's variables" "$(jq -c 'del(.custom_variables)' <<< "$good")"
rejects "a truncated JSON" "does not parse" "${good:0:40}"
rejects "an empty export" "does not parse" ""
rejects "two documents" "does not parse" "$good $good"
rejects "not an object" "does not parse" "[1]"

new_case
earlier
head -c 30 "$STUB_DIR/export.gz" > "$STUB_DIR/cut"
cp "$STUB_DIR/cut" "$STUB_DIR/export.gz"
run
untouched "a truncated gzip"
assert_contains "a truncated gzip: says why" "$OUT" "does not unzip"
new_case
earlier
printf '%s' "$good" > "$STUB_DIR/export.gz"
run
untouched "an export that is not gzipped"

new_case
give_export "$(jq -c 'del(.companionBuild)' <<< "$good")"
run
assert_eq "no version: still a backup" "0" "$RC"
assert_eq "no version: noted as unknown" "unknown" "$(tar -xzOf "$STORE/$TONIGHT" companion-version.txt)"
assert_contains "no version: says so" "$OUT" "does not say which Companion"
new_case
give_export "$(jq -c '.companionBuild = "not a version; rm"' <<< "$good")"
run
assert_eq "an odd version is not copied" "unknown" "$(tar -xzOf "$STORE/$TONIGHT" companion-version.txt)"

# the adapter's names
new_case
give_names deck_sync_ts not_in_companion
earlier
run
untouched "a name the adapter uses and Companion has not"
new_case
rm "${STUB_DIR:?}/variables.json"
give_export "$(jq -c 'del(.custom_variables.sonos_room_pantry_volume)' <<< "$good")"
run
assert_eq "the adapter silent: the fixed names do" "0" "$RC"
assert_contains "the adapter silent: says so" "$OUT" "only the fixed names are checked"
for name in deck_sync_ts deck_last_error hue_link sonos_link hue_sync_ts sonos_sync_ts; do
    new_case
    rm "${STUB_DIR:?}/variables.json"
    earlier
    give_export "$(jq -c --arg n "$name" 'del(.custom_variables[$n])' <<< "$good")"
    run
    untouched "the adapter silent and $name missing"
done
for answer in 'not json' '{"variables":[]}' '{"variables":[{"name":"Bad Name"}]}'; do
    new_case
    printf '%s' "$answer" > "$STUB_DIR/variables.json"
    run
    assert_eq "an adapter answering '$answer': the fixed names do" "0" "$RC"
    assert_contains "an adapter answering '$answer': says so" "$OUT" "only the fixed names are checked"
done

# --- Companion slow to start --------------------------------------------------

echo "-- Companion slow to start"
new_case
echo $((T0 + 290)) > "$STUB_DIR/up-at"
run
assert_eq "up after 290 s: a backup" "0" "$RC"
assert_eq "tried every 15 s" "21" "$(wc -l < "$STUB_DIR/export.tries" | tr -d ' ')"
assert_eq "the marker is the time it was done" "$((T0 + 300))" "$(mark last-backup)"
new_case
echo $((T0 + 300)) > "$STUB_DIR/up-at"
run
assert_eq "up at 300 s exactly: the last try gets it" "0" "$RC"
new_case
earlier
echo $((T0 + 301)) > "$STUB_DIR/up-at"
run
untouched "not up after 300 s"
assert_contains "says how long it waited" "$OUT" "did not give its export within 300 s"
assert_eq "no try starts after 300 s" "$((T0 + 300))" "$(tail -n 1 "$STUB_DIR/export.tries")"
new_case
earlier
echo 7 > "$STUB_DIR/now"
echo 1000000 > "$STUB_DIR/up-at"
run
assert_eq "the sleeps add up to 300 s" "300" "$(awk '{ s += $1 } END { print s }' "$STUB_DIR/sleeps")"

new_case
echo 1000000000000 > "$STUB_DIR/up-at"
export STUB_TRY_SECONDS=7
run
assert_eq "with tries that take 7 s, the last one still starts at 300 s" "$((T0 + 300))" \
    "$(tail -n 1 "$STUB_DIR/export.tries")"

# --- every step that can fail --------------------------------------------------

echo "-- failures"
# fails_with DESCRIPTION NEEDLE VAR=VALUE
fails_with() {
    new_case
    earlier
    export "${3?}"
    run
    untouched "$1"
    assert_contains "$1: says why" "$OUT" "$2"
}
fails_with "curl failing" "did not give its export" STUB_EXPORT_RC=22
fails_with "a full disk at the archive" "cannot write the archive" 'STUB_FAIL=tar:-czf'
fails_with "an archive that cannot be read back" "cannot be read back" 'STUB_FAIL=tar:-tzf'
fails_with "a full disk at a copy" "cannot copy config.yaml" 'STUB_FAIL=cp:*/config.yaml'
fails_with "a flush that fails" "cannot flush" STUB_SYNC_FAIL=1
fails_with "a failed rename" "cannot put the backup in place" 'STUB_FAIL=mv:*/home-control-2027-01-13.tar.gz'

new_case
earlier
mkdir "$STORE/$TONIGHT"
run
assert_eq "a directory where the backup goes: exit status 1" "1" "$RC"
assert_eq "a directory where the backup goes: the marker is as it was" "$((T0 - 86400))" "$(mark last-backup)"

new_case
earlier
export 'STUB_FAIL=mv:*/last-backup'
run
assert_eq "a marker that cannot be written: exit status 1" "1" "$RC"
assert_eq "a marker that cannot be written: it is as it was" "$((T0 - 86400))" "$(mark last-backup)"
assert_eq "a marker that cannot be written: both backups are there" "$EARLIER $TONIGHT" "$(listing)"

for file in config.yaml release.json compose.images.yaml; do
    new_case
    earlier
    rm "${ROOT:?}/${file:?}"
    run
    untouched "$file missing"
    assert_contains "$file missing: says so" "$OUT" "$file is missing"
    assert_file_missing "$file missing: Companion is not even asked" "$STUB_DIR/curl.args"
    new_case
    earlier
    rm "${ROOT:?}/${file:?}"
    ln -s secrets/gh-token "$ROOT/$file"
    run
    untouched "$file a link"
done

new_case
earlier
mkdir -p "$STORE/.tmp.backup.killed/files"
echo "half" > "$STORE/.tmp.backup.killed/archive.tar.gz"
run
assert_eq "what a killed run left is removed" "$EARLIER $TONIGHT" "$(listing)"

new_case
earlier
hold_lock "$BASE/backup.lock"
mkdir -p "$STORE/.tmp.backup.live"
run
release_lock
assert_eq "another backup running: exit status 1" "1" "$RC"
assert_contains "another backup running: says so" "$OUT" "another backup is running"
assert_file_exists "another backup running: its temporary directory is left" "$STORE/.tmp.backup.live"
assert_file_missing "another backup running: no backup is made" "$STORE/$TONIGHT"

new_case
earlier
hold_lock "$BASE/store.lock"
export STUB_FLOCK_NOWAIT=1
run
release_lock
untouched "the store held by a copy for too long"
assert_contains "the store held: says so" "$OUT" "still being copied after 120 s"

# --- a deploy at the same time --------------------------------------------------

echo "-- a deploy at the same time"
new_case
earlier
: > "$ROOT/deploy.lock"
run
assert_eq "no deploy running: a backup" "0" "$RC"
assert_eq "the deploy lock is waited for 60 s, shared" "-n 8 -w 60 -s 7 -w 120 9" \
    "$(tr '\n' ' ' < "$STUB_DIR/flock.args" | sed 's/ $//')"
assert_eq "the lock is held for the three copies, and free for the download and the archive" \
    "export free cp held cp held cp held tar free" "$(tr '\n' ' ' < "$STUB_DIR/probes" | sed 's/ $//')"

new_case
earlier
hold_lock "$ROOT/deploy.lock"
export STUB_FLOCK_NOWAIT=1
run
release_lock
untouched "a deploy holding the lock throughout"
assert_contains "a deploy holding the lock: says so" "$OUT" "a deploy is still running after 60 s"

# A deploy that is half way: the new override, the old release.json. It finishes once the backup waits for its lock.
new_case
(
    exec 9>"$ROOT/deploy.lock"
    "$REAL_FLOCK" 9
    override "$(image hue-service 2)" "$(image deck-adapter 2)"
    : > "$STUB_DIR/deploying"
    n=0
    while [ ! -e "$STUB_DIR/waiting" ] && [ "$n" -lt 100 ]; do
        sleep 0.1
        n=$((n + 1))
    done
    release "$(image hue-service 2)" "$(image deck-adapter 2)"
) &
deploy_pid=$!
n=0
while [ ! -e "$STUB_DIR/deploying" ] && [ "$n" -lt 100 ]; do
    sleep 0.1
    n=$((n + 1))
done
run
wait "$deploy_pid"
assert_eq "a deploy that finishes while the backup waits: exit status 0" "0" "$RC"
for file in release.json compose.images.yaml; do
    assert_eq "it is archived whole: $file is the new one" "$(cat "$ROOT/$file")" \
        "$(tar -xzOf "$STORE/$TONIGHT" "$file" 2>/dev/null)"
done

# the lock file: missing, appearing, read-only, unreadable
new_case
run
assert_eq "no lock file: a backup" "0" "$RC"
assert_file_missing "no lock file: none is made" "$ROOT/deploy.lock"
assert_eq "no lock file: nothing is waited for on it" "-n 8 -w 120 9" \
    "$(tr '\n' ' ' < "$STUB_DIR/flock.args" | sed 's/ $//')"
new_case
earlier
export STUB_LOCK_APPEARS=1
run
untouched "a deploy that starts during the copies, the first ever"
assert_contains "a first deploy starting: says so" "$OUT" "a deploy started while the files were being copied"
new_case
echo "kept" > "$ROOT/deploy.lock"
chmod 0400 "$ROOT/deploy.lock"
run
assert_eq "a read-only lock file: a backup" "0" "$RC"
assert_eq "a read-only lock file: it is as it was" "kept" "$(cat "$ROOT/deploy.lock")"
new_case
echo "kept" > "$ROOT/deploy.lock"
run
assert_eq "the lock file is never written" "kept" "$(cat "$ROOT/deploy.lock")"
new_case
earlier
: > "$ROOT/deploy.lock"
chmod 0000 "$ROOT/deploy.lock"
run
if [ "$(id -u)" -ne 0 ]; then
    untouched "a lock file that cannot be read"
    assert_contains "a lock file that cannot be read: says so" "$OUT" "cannot open deploy.lock"
else
    ok "a lock file that cannot be read (skipped as root)"
fi

# release.json and the override must be of one release
# mixed DESCRIPTION: the last run failed for it.
mixed() {
    untouched "$1"
    assert_contains "$1: says why" "$OUT" "not of one completed release"
}
new_case
earlier
override "$(image hue-service 2)" "$(image deck-adapter 1)"
run
mixed "a deploy killed with one image changed"
new_case
earlier
override "$(image hue-service 1)" "$(image deck-adapter 1)" "$(image admin-app 1)"
run
mixed "a deploy killed after adding a module"
new_case
earlier
override "$(image hue-service 1)"
run
mixed "an override without a module of the release"
for content in '{"current":{}}' '{"current":{"images":{}}}' 'not json'; do
    new_case
    earlier
    echo "$content" > "$ROOT/release.json"
    run
    untouched "a release.json of '$content'"
    assert_contains "a release.json of '$content': says so" "$OUT" "release.json names no images"
done
# as deploy.sh leaves them after a deploy of some modules, or a rollback: in another order, at different versions
new_case
override "$(image sonos-service 3)" "$(image deck-adapter 1)" "$(image hue-service 2)"
release "$(image hue-service 2)" "$(image sonos-service 3)" "$(image deck-adapter 1)"
run
assert_eq "modules at different versions, in another order: a backup" "0" "$RC"

# --- keeping ------------------------------------------------------------------

echo "-- keeping"
# have DATE...: empty backups of those days.
have() {
    local day
    mkdir -p "$STORE"
    for day in "$@"; do : > "$STORE/home-control-$day.tar.gz"; done
}
# have_days MONTH COUNT: MONTH-01 to MONTH-COUNT (macOS's bash 3.2 does not zero-pad {01..12}).
have_days() {
    local n=1
    while [ "$n" -le "$2" ]; do
        have "$1-$(printf '%02d' "$n")"
        n=$((n + 1))
    done
}
# 2027-01-13 is a Wednesday; the Sundays before it: 01-10 01-03 and 2026-12-27 -20 -13 -06, 11-29 -22 -15.
new_case
have_days 2027-01 12
have 2026-12-31 2026-12-30 2026-12-29 2026-12-27 2026-12-20 2026-12-13 2026-12-06 \
    2026-11-29 2026-11-22 2026-11-15 2026-11-14
mkdir "$STORE/home-control-2026-01-02.tar.gz"
echo "linked" > "$CASE/elsewhere"
ln -s "$CASE/elsewhere" "$STORE/home-control-2026-01-03.tar.gz"
others=(notes.txt home-control-2026-01-04.tar.gz.part home-control-20260104.tar.gz xhome-control-2026-01-04.tar.gz
    home-control-2025-manual.tar.gz home-control-2025-01-01-kept.tar.gz)
for name in "${others[@]}"; do
    : > "$STORE/$name"
done
run
assert_eq "exit status 0" "0" "$RC"
kept=$(listing)
# Newest 14: tonight, 01-01..01-12, 12-31. Sundays, newest 8: 01-10 01-03 12-27 12-20 12-13 12-06 11-29 11-22.
assert_contains "the 14th night is kept" "$kept" "home-control-2026-12-31.tar.gz"
assert_not_contains "the 15th, a Wednesday, goes" "$kept" "home-control-2026-12-30.tar.gz"
assert_not_contains "the 16th goes" "$kept" "home-control-2026-12-29.tar.gz"
for day in 2026-12-27 2026-12-20 2026-12-13 2026-12-06 2026-11-29 2026-11-22; do
    assert_contains "the Sunday $day is kept" "$kept" "home-control-$day.tar.gz"
done
assert_not_contains "the 9th Sunday goes" "$kept" "home-control-2026-11-15.tar.gz"
assert_not_contains "an old Saturday goes" "$kept" "home-control-2026-11-14.tar.gz"
for name in "${others[@]}" home-control-2026-01-02.tar.gz home-control-2026-01-03.tar.gz; do
    assert_file_exists "$name is not this script's and is spared" "$STORE/$name"
done

new_case
have_days 2027-02 14
run
assert_file_exists "tonight's is kept even with 14 dated later" "$STORE/$TONIGHT"

# nothing is deleted until tonight's is in place
new_case
have_days 2026-10 20
export 'STUB_FAIL=mv:*/home-control-2027-01-13.tar.gz'
run
assert_eq "a failed run deletes nothing" "20" "$(find "$STORE" -name 'home-control-*' | wc -l | tr -d ' ')"
new_case
have_days 2026-10 20
export 'STUB_FAIL=mv:*/last-backup'
run
assert_eq "a failed marker deletes nothing either" "21" "$(find "$STORE" -name 'home-control-*' | wc -l | tr -d ' ')"
new_case
have_days 2026-10 20
export 'STUB_FAIL=rm:*/home-control-*'
run
assert_eq "a failed delete fails the run" "1" "$RC"
assert_eq "a failed delete: tonight's marker stands" "$T0" "$(mark last-backup)"

# --- the copy -----------------------------------------------------------------

echo "-- the copy"
# set_place: backup.env names the far place.
set_place() { printf '# the other machine\n\nCOPY_TO=%s\n' "$FAR" > "$ROOT/backup.env"; }
copy_case() {
    new_case
    earlier
    have 2027-01-13
    echo "$T0" > "$BASE/last-backup"
    echo $((T0 + 100)) > "$STUB_DIR/now"
    set_place
}

copy_case
: > "$STORE/notes.txt"
: > "$STORE/home-control-2025-manual.tar.gz"
ln -s "$ROOT/secrets/gh-token" "$STORE/home-control-2026-05-05.tar.gz"
run --copy
assert_eq "copy: exit status 0" "0" "$RC"
assert_eq "copy: the backups and nothing else arrive" "$EARLIER $TONIGHT" "$(far_listing)"
assert_eq "copy: the marker holds the time" "$((T0 + 100))" "$(mark last-copy)"
assert_eq "copy: what was copied is noted" "$T0" "$(mark last-copy.of)"
SSH="ssh -o BatchMode=yes -o ConnectTimeout=15 -o StrictHostKeyChecking=yes -o ServerAliveInterval=15"
assert_eq "copy: exactly these arguments" "-a --timeout=60 -e $SSH -- $STORE/$EARLIER $STORE/$TONIGHT $FAR/" \
    "$(tr '\n' ' ' < "$STUB_DIR/rsync.args" | sed 's/ $//')"
assert_file_lacks "copy: nothing is ever deleted on the far side" "$STUB_DIR/rsync.args" "--delete"
assert_eq "copy: rsync is stopped after 480 s" "480 rsync" "$(awk '{ print $1, $2 }' "$STUB_DIR/timeout.args")"
assert_eq "copy: the store is locked without waiting" "-n 9" "$(cat "$STUB_DIR/flock.args")"
assert_file_missing "copy: Companion is not asked" "$STUB_DIR/curl.args"

run --copy
assert_eq "already copied: exit status 0" "0" "$RC"
assert_file_missing "already copied: rsync is not run" "$STUB_DIR/rsync.args"
assert_contains "already copied: says so" "$OUT" "already been copied"
echo $((T0 + 200)) > "$BASE/last-backup"
run --copy
assert_file_exists "a newer backup: copied again" "$STUB_DIR/rsync.args"
assert_eq "a newer backup: noted" "$((T0 + 200))" "$(mark last-copy.of)"
rm "${BASE:?}/last-copy"
run --copy
assert_file_exists "no last-copy marker: copied again" "$STUB_DIR/rsync.args"

# failed and partial copies
for rc in 255 23 24 30 124; do
    copy_case
    echo 5 > "$BASE/last-copy"
    echo 4 > "$BASE/last-copy.of"
    export STUB_RSYNC_RC=$rc
    run --copy
    assert_eq "rsync exit $rc: fails" "1" "$RC"
    assert_eq "rsync exit $rc: the markers do not move" "5 4" "$(mark last-copy) $(mark last-copy.of)"
    assert_contains "rsync exit $rc: says the code" "$OUT" "rsync exit $rc"
    assert_eq "rsync exit $rc: the backups are all here" "$EARLIER $TONIGHT" "$(listing)"
done
copy_case
echo 5 > "$BASE/last-copy"
export 'STUB_FAIL=mv:*/last-copy'
run --copy
assert_eq "a copy marker that cannot be written: exit status 1" "1" "$RC"
assert_eq "a copy marker that cannot be written: it is as it was" "5" "$(mark last-copy)"

# nothing to send: never an empty rsync
new_case
set_place
run --copy
assert_eq "no backup yet: exit status 0" "0" "$RC"
assert_file_missing "no backup yet: rsync is not run" "$STUB_DIR/rsync.args"
assert_contains "no backup yet: says so" "$OUT" "no backup to copy yet"
assert_eq "no backup yet: no marker" "none" "$(mark last-copy)"

# while a backup holds the store
copy_case
hold_lock "$BASE/store.lock"
run --copy
release_lock
assert_eq "the store busy: exit status 0" "0" "$RC"
assert_file_missing "the store busy: rsync is not run" "$STUB_DIR/rsync.args"
assert_eq "the store busy: no marker" "none" "$(mark last-copy)"

# no place set
for content in none "" "# COPY_TO=a@b:c" $'\n   \n  # x'; do
    copy_case
    if [ "$content" = none ]; then rm "${ROOT:?}/backup.env"; else printf '%s' "$content" > "$ROOT/backup.env"; fi
    run --copy
    assert_eq "no place ('$content'): exit status 0" "0" "$RC"
    assert_file_missing "no place ('$content'): rsync is not run" "$STUB_DIR/rsync.args"
    assert_contains "no place ('$content'): says so" "$OUT" "no off-box place is set"
done

# backup.env is data, and strictly
for content in "COPY_TO=" "COPY_TO=\"$FAR\"" "COPY_TO=$FAR # note" "COPY_TO= $FAR" "copy_to=$FAR" \
        "COPY_TO=$FAR"$'\n'"COPY_TO=$FAR" "COPY_TO=$FAR"$'\n'"OTHER=1" "COPY_TO=/only/a/path" \
        "COPY_TO=host::module" "COPY_TO=-oProxyCommand=x:y" "COPY_TO=a@-host:y" "COPY_TO=host:-x" \
        "COPY_TO=host:\$(touch $WORK/pwned)" "touch $WORK/pwned" "COPY_TO=$FAR"$'\r'; do
    copy_case
    printf '%s\n' "$content" > "$ROOT/backup.env"
    run --copy
    assert_eq "backup.env '$content': exit status 1" "1" "$RC"
    assert_file_missing "backup.env '$content': rsync is not run" "$STUB_DIR/rsync.args"
done
assert_file_missing "nothing in backup.env was run" "$WORK/pwned"
for content in "COPY_TO=nas:backups" "COPY_TO=u.ser@nas.example.test:/srv/b_1/" "COPY_TO=nas:.hidden"; do
    copy_case
    printf '%s' "$content" > "$ROOT/backup.env"
    run --copy
    assert_eq "backup.env '$content' without a newline: copied" "0" "$RC"
done
copy_case
rm "${ROOT:?}/backup.env"
mkdir "$ROOT/backup.env"
run --copy
assert_eq "a backup.env that cannot be read: exit status 1" "1" "$RC"

new_case
run --frobnicate
assert_eq "an unknown argument: usage, exit status 2" "2" "$RC"
assert_file_missing "and nothing is done" "$BASE"

# --- the units ----------------------------------------------------------------

echo "-- the units"
for unit in backup backup-copy; do
    service="$UNITS/home-control-$unit@.service"
    timer="$UNITS/home-control-$unit@.timer"
    assert_file_has "$unit: runs as the instance's user" "$service" "User=%i"
    assert_file_has "$unit: a oneshot, so runs never overlap" "$service" "Type=oneshot"
    assert_file_has "$unit: bounded" "$service" "TimeoutStartSec=10min"
    assert_file_has "$unit: its directory" "$service" "StateDirectory=home-control-backup"
    assert_file_has "$unit: private" "$service" "StateDirectoryMode=0700"
    assert_file_has "$unit: umask" "$service" "UMask=0077"
    assert_file_has "$unit: the timer can be enabled" "$timer" "WantedBy=timers.target"
done
assert_file_has "the backup runs the script" "$UNITS/home-control-backup@.service" \
    "ExecStart=/opt/home-control/backup.sh"
assert_file_has "the copy runs it with --copy" "$UNITS/home-control-backup-copy@.service" \
    "ExecStart=/opt/home-control/backup.sh --copy"
assert_file_has "the backup is retried" "$UNITS/home-control-backup@.service" "Restart=on-failure"
assert_file_has "15 minutes apart" "$UNITS/home-control-backup@.service" "RestartSec=15min"
assert_file_has "three starts" "$UNITS/home-control-backup@.service" "StartLimitBurst=3"
assert_file_has "within 3 h" "$UNITS/home-control-backup@.service" "StartLimitIntervalSec=3h"
assert_file_has "nightly at 02:30" "$UNITS/home-control-backup@.timer" "OnCalendar=*-*-* 02:30:00"
assert_file_has "a missed night is caught up" "$UNITS/home-control-backup@.timer" "Persistent=true"
assert_file_has "the copy every 4 hours" "$UNITS/home-control-backup-copy@.timer" "OnCalendar=*-*-* 03/4:00:00"

finish_tests
