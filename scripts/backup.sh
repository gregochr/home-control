#!/bin/bash
# ============================================================================
# scripts/backup.sh [--copy]: the nightly backup (docs/STEP-7.md section 3). Systemd timers run it on the host as the
# deploy user (scripts/systemd/home-control-backup@ and home-control-backup-copy@). It runs no sudo.
#
# With no argument it makes a backup: Companion's own full export, config.yaml, release.json, compose.images.yaml, the
# owner's music/music.yaml if there is one and a note of Companion's version, in one home-control-YYYY-MM-DD.tar.gz.
# Never anything from secrets/: the files are named one by one. With no music.yaml the backup is made without it, and
# one that is there but is a link, not a regular file or unreadable fails the run, as the other files do. What the list
# says is not checked. The export is checked before it counts. The archive is built in a temporary directory beside the backups,
# renamed into place, then the time goes in the last-backup marker, and only then are old backups deleted: 14 nights
# and 8 Sundays are kept, and only files of the exact name above are ever touched.
#
# The files are copied while holding scripts/deploy.sh's lock, $root/deploy.lock, and the images in release.json
# must then be those in compose.images.yaml: a deploy replaces the override first and release.json only when it has
# succeeded, so a backup in between, or after a deploy that was killed there, would hold half of each.
#
# With --copy it copies the backups off the box with rsync over SSH, to the place named by the one line
# COPY_TO=[user@]host:path of /opt/home-control/backup.env (read as data, never sourced). It does nothing once the
# latest backup has gone, never deletes anything on the far side, and writes the last-copy marker only when rsync said
# all of it arrived. With no place (no file, or only blank and comment lines) it says so and does nothing.
#
# The backups and markers live in /var/lib/home-control-backup (the units' StateDirectory, 0700): backups/ holds the
# archives, last-backup and last-copy hold a time in epoch seconds, which scripts/watch.sh reads. This script never
# judges their age. The export holds connection passwords and the files hold names of the house, so nothing of their
# content, no address and no host name is ever logged: the messages of curl, jq, tar and rsync are dropped.
#
# How long a run can wait, inside the units' TimeoutStartSec=10min (600 s):
#   backup: Companion up to 300 s (a try starts no later than that) plus that try's 60 s, the adapter 10 s, the
#           deploy lock up to 60 s, and the lock on the store up to 120 s: 550 s.
#   copy:   rsync is stopped after 480 s (it does not wait for the lock).
# A failed backup is retried twice, 15 minutes apart: see the unit's start limit.
#
# Exit status: 0 done or nothing to do, 1 failed, 2 bad usage.
#
# Overridable for tests (scripts/test/backup.test.sh): HC_ROOT, HC_BACKUP_DIR, HC_COMPANION_URL, HC_ADAPTER_URL. Under
# systemd the backup directory is STATE_DIRECTORY. curl, jq, gzip, tar, rsync, ssh, date, sleep, sync, flock and
# timeout are found on PATH.
# ============================================================================

set -euo pipefail
umask 077

root="${HC_ROOT:-/opt/home-control}"
base="${HC_BACKUP_DIR:-${STATE_DIRECTORY:-/var/lib/home-control-backup}}"
companion="${HC_COMPANION_URL:-http://127.0.0.1:8000}"
adapter="${HC_ADAPTER_URL:-http://127.0.0.1:8783}"
store="$base/backups"
backup_mark="$base/last-backup"
copy_mark="$base/last-copy"
copied_of="$base/last-copy.of"
env_file="$root/backup.env"
deploy_lock="$root/deploy.lock"

companion_wait=300   # how long to wait for Companion to answer
companion_poll=15
store_wait=120       # how long a backup waits for a copy to finish with the store
deploy_wait=60       # how long a backup waits for a deploy to finish
copy_limit=480       # how long rsync may take in all
keep_nights=14
keep_sundays=8
name_pattern='^home-control-([0-9]{4}-[0-9]{2}-[0-9]{2})\.tar\.gz$'
# Names that must be among Companion's custom variables when the adapter cannot say which the deck uses.
fixed_names=(deck_sync_ts deck_last_error hue_link sonos_link hue_sync_ts sonos_sync_ts)
inputs=(config.yaml release.json compose.images.yaml)
music_dir="$root/music"
music_list="music.yaml"   # in music_dir; taken if there is one

mode=backup
work=""
log() { printf 'backup: %s\n' "$*"; }
fail() { log "ERROR: $*"; exit 1; }
cleanup() { [ -z "$work" ] || rm -rf "$work"; }
trap cleanup EXIT

case "$#:${1:-}" in
    0:) ;;
    1:--copy) mode=copy ;;
    *) printf 'usage: %s [--copy]\n' "${0##*/}" >&2; exit 2 ;;
esac

now_seconds() {
    local t
    t=$(date +%s)
    [[ "$t" =~ ^[0-9]+$ ]] || fail "cannot read the clock"
    printf '%s\n' "$t"
}

# read_mark FILE: the time a marker holds, or nothing.
read_mark() {
    local value
    value=$(cat "$1" 2>/dev/null) || value=""
    if [[ "$value" =~ ^[0-9]{1,12}$ ]]; then printf '%s\n' "$value"; fi
}

# write_mark FILE VALUE: whole or not at all.
write_mark() {
    local tmp="$1.tmp"
    [ ! -d "$1" ] || return 1
    printf '%s\n' "$2" > "$tmp" || return 1
    mv -f "$tmp" "$1" || { rm -f "$tmp"; return 1; }
}

# backups: the names of the backups, oldest first. Only regular files of the exact name are backups.
backups() {
    local path name
    for path in "$store"/home-control-*.tar.gz; do
        name="${path##*/}"
        if [[ "$name" =~ $name_pattern ]] && [ -f "$path" ] && [ ! -L "$path" ]; then
            printf '%s\n' "$name"
        fi
    done
}

# --- the copy off the box ---------------------------------------------------

# read_destination: sets `destination` from backup.env, empty when no place is set.
read_destination() {
    local line set=0
    destination=""
    [ -e "$env_file" ] || [ -L "$env_file" ] || return 0
    if [ ! -f "$env_file" ] || [ ! -r "$env_file" ]; then
        fail "backup.env cannot be read"
    fi
    while IFS= read -r line || [ -n "$line" ]; do
        [[ "$line" =~ ^[[:space:]]*(#.*)?$ ]] && continue
        if [ "$set" -eq 0 ] \
            && [[ "$line" =~ ^COPY_TO=(([A-Za-z0-9_][A-Za-z0-9._-]*@)?[A-Za-z0-9][A-Za-z0-9._-]*:[A-Za-z0-9._/][A-Za-z0-9._/-]*)$ ]]; then
            destination="${BASH_REMATCH[1]}"
            set=1
        else
            fail "backup.env must hold one line COPY_TO=[user@]host:path and nothing else but comments"
        fi
    done < "$env_file"
}

run_copy() {
    local of name rc=0 now
    local files=()
    log() { printf 'backup copy: %s\n' "$*"; }
    read_destination
    if [ -z "$destination" ]; then
        log "no off-box place is set in backup.env: nothing is copied, and the watch does not check the copy"
        return 0
    fi
    mkdir -p "$store"
    exec 9>"$base/store.lock"
    if ! flock -n 9; then
        log "a backup or another copy is using the backups: the next run copies them"
        return 0
    fi
    of=$(read_mark "$backup_mark")
    if [ -n "$of" ] && [ "$of" = "$(read_mark "$copied_of")" ] && [ -n "$(read_mark "$copy_mark")" ]; then
        log "the latest backup has already been copied"
        return 0
    fi
    while IFS= read -r name; do
        [ -z "$name" ] || files+=("$store/$name")
    done <<< "$(backups)"
    if [ "${#files[@]}" -eq 0 ]; then
        log "there is no backup to copy yet"
        return 0
    fi
    # No --delete: the far side only ever gains files.
    timeout "$copy_limit" rsync -a --timeout=60 \
        -e "ssh -o BatchMode=yes -o ConnectTimeout=15 -o StrictHostKeyChecking=yes -o ServerAliveInterval=15" \
        -- "${files[@]}" "${destination%/}/" >/dev/null 2>&1 || rc=$?
    [ "$rc" -eq 0 ] || fail "the copy failed (rsync exit $rc): the last-copy marker is not moved"
    now=$(now_seconds)
    write_mark "$copy_mark" "$now" || fail "cannot write the last-copy marker"
    write_mark "$copied_of" "$of" || fail "cannot write the record of what was copied"
    log "${#files[@]} backup(s) are off the box"
}

# --- the backup -------------------------------------------------------------

# download FILE: Companion's full export. A run that catches up at boot may start before Companion does.
download() {
    local file="$1" start now left
    start=$(now_seconds)
    while ! curl -q -fsS --max-time 60 -o "$file" "$companion/int/export/full?format=json-gz" 2>/dev/null; do
        now=$(now_seconds)
        left=$((start + companion_wait - now))
        [ "$left" -gt 0 ] || fail "Companion did not give its export within ${companion_wait} s"
        [ "$left" -le "$companion_poll" ] || left=$companion_poll
        sleep "$left"
    done
}

# deck_names FILE: writes the variables the deck uses, one a line, from the adapter; else the fixed names.
deck_names() {
    local file="$1" answer names="" name
    if answer=$(curl -q -fsS --max-time 10 "$adapter/v1/variables" 2>/dev/null); then
        names=$(jq -r '.variables[].name' <<< "$answer" 2>/dev/null) || names=""
    fi
    while IFS= read -r name; do
        [[ "$name" =~ ^[a-z0-9_]{1,64}$ ]] || { names=""; break; }
    done <<< "$names"
    if [ -z "$names" ]; then
        log "the deck adapter did not say which variables it uses: only the fixed names are checked"
        names=$(printf '%s\n' "${fixed_names[@]}")
    fi
    printf '%s\n' "$names" > "$file"
}

# check_export FILE: the export unzips, parses, is a full export with a page and a connection, and has the deck's
# variables. Sets `companion_version`.
check_export() {
    local file="$1" json="$work/export.json" wanted="$work/names" missing
    gzip -dc "$file" > "$json" 2>/dev/null || fail "the export does not unzip"
    jq -es 'length == 1 and (.[0] | type == "object")' "$json" >/dev/null 2>&1 || fail "the export does not parse"
    jq -e '.type == "full"' "$json" >/dev/null 2>&1 || fail "the export's type is not 'full'"
    jq -e '.pages | type == "object" and length > 0' "$json" >/dev/null 2>&1 || fail "the export has no page"
    jq -e '.instances | type == "object" and length > 0' "$json" >/dev/null 2>&1 \
        || fail "the export has no connection"
    deck_names "$wanted"
    missing=$(jq -r --rawfile wanted "$wanted" '(.custom_variables | if type == "object" then . else {} end) as $have
        | [$wanted | split("\n")[] | select(length > 0) | select(. as $name | $have | has($name) | not)] | length' \
        "$json" 2>/dev/null) || fail "the export's variables cannot be read"
    [ "$missing" = 0 ] || fail "the export lacks $missing of the deck's variables"
    companion_version=$(jq -r '.companionBuild | if type == "string" then . else "" end' "$json")
    if ! [[ "$companion_version" =~ ^[A-Za-z0-9._+-]{1,100}$ ]]; then
        log "the export does not say which Companion made it"
        companion_version=unknown
    fi
}

# sunday DATE: DATE (YYYY-MM-DD) is a Sunday (Sakamoto's method).
sunday() {
    local y=$((10#${1:0:4})) m=$((10#${1:5:2})) d=$((10#${1:8:2}))
    local offsets=(0 3 2 5 0 3 5 1 4 6 2 4)
    [ "$m" -ge 3 ] || y=$((y - 1))
    [ $(((y + y / 4 - y / 100 + y / 400 + offsets[m - 1] + d) % 7)) -eq 0 ]
}

# prune TONIGHT: keeps the newest $keep_nights backups and the newest $keep_sundays of those made on a Sunday, and
# always tonight's, whatever its date (a clock that was wrong).
prune() {
    local tonight="$1" name index=0 sundays=0 keep
    while IFS= read -r name; do
        [[ "$name" =~ $name_pattern ]] || continue
        index=$((index + 1))
        keep=0
        [ "$index" -gt "$keep_nights" ] || keep=1
        if sunday "${BASH_REMATCH[1]}"; then
            sundays=$((sundays + 1))
            [ "$sundays" -gt "$keep_sundays" ] || keep=1
        fi
        [[ "$keep" -eq 1 || "$name" = "$tonight" ]] || rm -f "${store:?}/$name" || fail "cannot delete an old backup"
    done <<< "$(backups | sort -r)"
}

# copy_music DIR: copies the owner's list, if there is one. A folder that cannot be entered would look like having no
# list, so it fails.
copy_music() {
    local dir="$1" file="$music_dir/$music_list"
    if [ -d "$music_dir" ] && [ ! -x "$music_dir" ]; then
        fail "the music folder cannot be entered"
    fi
    if [ ! -e "$file" ] && [ ! -L "$file" ]; then
        return 0
    fi
    if [ -L "$file" ] || [ ! -f "$file" ] || [ ! -r "$file" ]; then
        fail "$music_list is a link, not a file or unreadable"
    fi
    cp "$file" "$dir/$music_list" || fail "cannot copy $music_list"
}

# copy_inputs DIR: copies the files with no deploy running. The lock is held for the copies and nothing else: a
# deploy does not wait for it but refuses at once, so it is never held during the download, the checks, tar or a wait.
# It is opened for reading only (the unit cannot write there) and is never made or removed. deploy.sh makes it before
# it writes anything and nothing removes it, so with no lock file no deploy has ever run; one that appears during the
# copies means that one started.
copy_inputs() {
    local dir="$1" file locked=0
    if [ -e "$deploy_lock" ]; then
        [ -r "$deploy_lock" ] || fail "cannot open deploy.lock"
        exec 7<"$deploy_lock"
        flock -w "$deploy_wait" -s 7 || fail "a deploy is still running after ${deploy_wait} s"
        locked=1
    fi
    for file in "${inputs[@]}"; do
        cp "$root/$file" "$dir/$file" || fail "cannot copy $file"
    done
    copy_music "$dir"
    if [ "$locked" -eq 1 ]; then
        exec 7<&-
    elif [ -e "$deploy_lock" ]; then
        fail "a deploy started while the files were being copied"
    fi
}

# check_release DIR: the copies are of one completed release: release.json's images and the override's, as
# scripts/deploy.sh writes both from one list (also after a rollback and a deploy of only some modules).
check_release() {
    local dir="$1" recorded running
    recorded=$(jq -r '.current.images | to_entries[] | "\(.key)=\(.value)"' "$dir/release.json" 2>/dev/null \
        | LC_ALL=C sort) || recorded=""
    [ -n "$recorded" ] || fail "release.json names no images"
    running=$(awk '/^  [a-z-]+:$/ { module = substr($1, 1, length($1) - 1) }
        /^    image: / { print module "=" $2 }' "$dir/compose.images.yaml" | LC_ALL=C sort)
    [ "$running" = "$recorded" ] \
        || fail "release.json and compose.images.yaml are not of one completed release: deploy again"
}

run_backup() {
    local file archive name day now
    mkdir -p "$store" || fail "cannot make the backup directory"
    chmod 0700 "$store" || fail "cannot make the backup directory private"
    exec 8>"$base/backup.lock"
    flock -n 8 || fail "another backup is running"
    # What a killed run left. Nothing else makes these, and only one backup runs at a time.
    rm -rf "${store:?}"/.tmp.backup.*
    for file in "${inputs[@]}"; do
        if [ -L "$root/$file" ] || [ ! -f "$root/$file" ] || [ ! -r "$root/$file" ]; then
            fail "$file is missing, a link or unreadable"
        fi
    done
    work=$(mktemp -d "$store/.tmp.backup.XXXXXX") || fail "cannot make a temporary directory"
    mkdir "$work/files"
    download "$work/files/home-control.companionconfig"
    check_export "$work/files/home-control.companionconfig"
    copy_inputs "$work/files"
    check_release "$work/files"
    printf '%s\n' "$companion_version" > "$work/files/companion-version.txt" || fail "cannot note the version"
    archive="$work/archive.tar.gz"
    local members=(home-control.companionconfig "${inputs[@]}" companion-version.txt)
    [ ! -f "$work/files/$music_list" ] || members+=("$music_list")
    tar -czf "$archive" -C "$work/files" -- "${members[@]}" 2>/dev/null \
        || fail "cannot write the archive (is the disk full?)"
    tar -tzf "$archive" >/dev/null 2>&1 || fail "the archive cannot be read back"
    sync "$archive" || fail "cannot flush the archive to disk"

    exec 9>"$base/store.lock"
    flock -w "$store_wait" 9 || fail "the backups are still being copied after ${store_wait} s"
    day=$(date +%Y-%m-%d)
    name="home-control-$day.tar.gz"
    [[ "$name" =~ $name_pattern ]] || fail "cannot read the date"
    [ ! -d "$store/$name" ] || fail "cannot put the backup in place"
    mv -f "$archive" "$store/$name" || fail "cannot put the backup in place"
    now=$(now_seconds)
    write_mark "$backup_mark" "$now" || fail "cannot write the last-backup marker"
    log "tonight's backup is in place"
    prune "$name"
}

if [ "$mode" = copy ]; then
    run_copy
else
    run_backup
fi
