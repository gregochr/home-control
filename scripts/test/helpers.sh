#!/bin/bash
# ============================================================================
# Sourced by scripts/test/*.test.sh: a few assertion helpers and nothing else.
#
# These tests exist because nothing else executes scripts/*.sh: CI lints them
# (ShellCheck) but until the post-deploy smoke and automatic rollback landed no
# test ran them, so a shell defect shipped straight to production. They run with
# stubs for docker, git, psql and friends on PATH, so they need no Docker, no
# network and no database. Run them all with scripts/test/run-all.sh.
# ============================================================================

T_PASS=0
T_FAIL=0

ok() {
    T_PASS=$((T_PASS + 1))
    printf '  ok   %s\n' "$1"
}

bad() {
    T_FAIL=$((T_FAIL + 1))
    printf '  FAIL %s\n' "$1"
}

# assert_eq DESCRIPTION EXPECTED ACTUAL
assert_eq() {
    if [ "$2" = "$3" ]; then
        ok "$1"
    else
        bad "$1 (expected '$2', got '$3')"
    fi
}

# assert_contains DESCRIPTION HAYSTACK NEEDLE (fixed string)
assert_contains() {
    if printf '%s' "$2" | grep -qF -- "$3"; then
        ok "$1"
    else
        bad "$1 (no '$3' in the output)"
    fi
}

# assert_not_contains DESCRIPTION HAYSTACK NEEDLE (fixed string)
assert_not_contains() {
    if printf '%s' "$2" | grep -qF -- "$3"; then
        bad "$1 ('$3' is present)"
    else
        ok "$1"
    fi
}

# assert_file_has DESCRIPTION FILE NEEDLE (fixed string)
assert_file_has() {
    if [ -f "$2" ] && grep -qF -- "$3" "$2"; then
        ok "$1"
    else
        bad "$1 (no '$3' in $2)"
    fi
}

# assert_file_lacks DESCRIPTION FILE NEEDLE: passes when the file is absent too
assert_file_lacks() {
    if [ -f "$2" ] && grep -qF -- "$3" "$2"; then
        bad "$1 ('$3' is in $2)"
    else
        ok "$1"
    fi
}

assert_file_exists() {
    if [ -e "$2" ]; then ok "$1"; else bad "$1 (missing $2)"; fi
}

assert_file_missing() {
    if [ -e "$2" ]; then bad "$1 ($2 exists)"; else ok "$1"; fi
}

# hold_lock LOCKFILE: a background process takes the flock on LOCKFILE (it waits for it, it does not give up) and writes
# a "ready" file once it holds it; this returns when that file exists, which is the only proof the lock is held. It
# gives up after about 20 s with a failed check and a message, never a hang. The holder keeps the lock until
# release_lock creates its "release" file (or it times out itself after about 60 s) and is then reaped.
# Nothing here takes the lock to see whether it is held.
hold_lock() {
    local lock="$1" tries=0
    HOLD_DIR=$(mktemp -d)
    (
        exec 9>"$lock"
        flock 9
        : > "$HOLD_DIR/ready"
        n=0
        while [ ! -e "$HOLD_DIR/release" ] && [ "$n" -lt 600 ]; do
            sleep 0.1
            n=$((n + 1))
        done
    ) &
    HOLD_PID=$!
    while [ ! -e "$HOLD_DIR/ready" ] && [ "$tries" -lt 200 ]; do
        sleep 0.1
        tries=$((tries + 1))
    done
    if [ ! -e "$HOLD_DIR/ready" ]; then
        bad "the lock holder never reported that it holds $lock"
        return 1
    fi
}

# release_lock: lets the holder go and reaps it.
release_lock() {
    : > "$HOLD_DIR/release"
    wait "$HOLD_PID" 2>/dev/null
    rm -rf "$HOLD_DIR"
}

finish_tests() {
    echo ""
    echo "$(basename "$0"): ${T_PASS} passed, ${T_FAIL} failed"
    [ "$T_FAIL" -eq 0 ]
}
