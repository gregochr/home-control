#!/bin/bash
# Tests scripts/ci-openapi-diff.sh against a throwaway origin and clone, with a stubbed openapi-diff.

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=/dev/null
. "$HERE/helpers.sh"
SCRIPT="$HERE/../ci-openapi-diff.sh"

ROOT=$(mktemp -d)
trap 'rm -rf "$ROOT"' EXIT

# The stub mimics the tool: it logs its arguments and exits 1 only when asked to fail on incompatible changes
# and the head spec says "breaking" while the baseline spec does not (so a test shows which baseline was used).
cat > "$ROOT/stub.sh" <<'STUB'
#!/bin/bash
echo "$*" >> "$STUB_LOG"
if [[ "$*" == *--fail-on-incompatible* ]] && grep -q breaking "$2" && ! grep -q breaking "$1"; then
    echo "incompatible change in $2"
    exit 1
fi
exit 0
STUB
chmod +x "$ROOT/stub.sh"
export STUB_LOG="$ROOT/stub.log"
export OPENAPI_DIFF_CMD="$ROOT/stub.sh"

CLONE="$ROOT/clone"
g() {
    git -C "$CLONE" -c user.email=t@example.com -c user.name=t -c commit.gpgsign=false -c tag.gpgsign=false "$@"
}

# setup: an origin whose main holds a/openapi.json and b/openapi.json, and a clone on a PR branch.
setup() {
    rm -rf "$ROOT/origin" "$CLONE"
    : > "$STUB_LOG"
    git init -q --bare -b main "$ROOT/origin"
    git init -q -b main "$CLONE"
    g remote add origin "$ROOT/origin"
    mkdir -p "$CLONE/a" "$CLONE/b"
    echo '{"v":1}' > "$CLONE/a/openapi.json"
    echo '{"v":1}' > "$CLONE/b/openapi.json"
    g add -A
    g commit -q -m base
    g push -q origin main
    g checkout -q -b pr
}

# release TAG: publishes a tag on the current commit to the origin only, as a real release would be.
release() {
    g tag "$1"
    g push -q origin "$1"
    g tag -d "$1" > /dev/null
}

commit_change() {
    g add -A
    g commit -q -m change
}

# check: runs the script in the clone; sets OUT and RC.
check() {
    OUT=$(cd "$CLONE" && bash "$SCRIPT" main 2>&1)
    RC=$?
}

echo "no release tag: advisory, and a breaking change passes"
setup
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "exits 0" 0 "$RC"
assert_contains "notice says enforcement starts at the first release" "$OUT" "::notice::No v* release yet"
assert_file_has "diffs a against main" "$STUB_LOG" "/a.json "
assert_file_has "diffs b against main" "$STUB_LOG" "/b.json "
assert_file_lacks "no spec is diffed with --fail-on-incompatible" "$STUB_LOG" "--fail-on-incompatible"

echo "no release tag: a deleted spec is advisory"
setup
g rm -q b/openapi.json
commit_change
check
assert_eq "exits 0" 0 "$RC"
assert_contains "a warning names the spec and the base" "$OUT" "::warning::b/openapi.json exists in main but this change deletes it."
assert_not_contains "no error" "$OUT" "::error::"

echo "no release tag: a new spec has nothing to compare"
setup
mkdir "$CLONE/c"
echo '{"v":1}' > "$CLONE/c/openapi.json"
commit_change
check
assert_eq "exits 0" 0 "$RC"
assert_contains "says there is nothing to compare" "$OUT" "main has no c/openapi.json: nothing to compare"
assert_file_lacks "c is not diffed" "$STUB_LOG" "/c.json"

echo "release tag: a breaking change fails"
setup
release v1.0.0
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "exits 1" 1 "$RC"
assert_not_contains "no advisory notice" "$OUT" "::notice::"
assert_file_has "diffs with --fail-on-incompatible" "$STUB_LOG" "--fail-on-incompatible"

echo "v0.x release: a breaking change is advisory, against that tag"
setup
release v0.3.0
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "exits 0" 0 "$RC"
assert_contains "notice says v0.x may break and enforcement starts at v1.0.0" "$OUT" "::notice::The newest release is v0.3.0, and v0.x releases may break the API"
assert_contains "notice names v1.0.0" "$OUT" "enforced from v1.0.0"
assert_file_has "a is diffed" "$STUB_LOG" "/a.json "
assert_file_has "b is diffed" "$STUB_LOG" "/b.json "
assert_file_lacks "no spec is diffed with --fail-on-incompatible" "$STUB_LOG" "--fail-on-incompatible"

echo "v0.x release: the baseline is the v0.x tag, not the base branch"
setup
release v0.3.0
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
g push -q origin pr:main
check
assert_eq "exits 0" 0 "$RC"
assert_contains "the notice names the tag" "$OUT" "change log against v0.3.0"
assert_not_contains "the base branch is not the baseline" "$OUT" "against main"

echo "release v1.0.0: a breaking change fails"
setup
release v1.0.0
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "exits 1" 1 "$RC"
assert_not_contains "no advisory notice" "$OUT" "::notice::"

echo "release v1.2.3: a breaking change fails"
setup
release v1.2.3
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "exits 1" 1 "$RC"
assert_file_has "strict diff" "$STUB_LOG" "--fail-on-incompatible"

echo "v0.9.9 and a v1.0.0-rc1 prerelease: advisory, the prerelease is ignored"
setup
release v0.9.9
echo '{"v":2}' > "$CLONE/a/openapi.json"
commit_change
release v1.0.0-rc1
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "exits 0" 0 "$RC"
assert_contains "advisory notice for v0.9.9" "$OUT" "::notice::The newest release is v0.9.9"
assert_file_lacks "no strict diff" "$STUB_LOG" "--fail-on-incompatible"

echo "v0.x release: a deleted spec is advisory"
setup
release v0.3.0
g rm -q b/openapi.json
commit_change
check
assert_eq "exits 0" 0 "$RC"
assert_contains "the notice says a deleted spec is included" "$OUT" "a deleted spec included"
assert_contains "a warning names the spec" "$OUT" "::warning::b/openapi.json exists in release v0.3.0 but this change deletes it."
assert_not_contains "no error" "$OUT" "::error::"

echo "v1 release: a deleted spec fails"
setup
release v1.0.0
g rm -q b/openapi.json
commit_change
check
assert_eq "exits 1" 1 "$RC"
assert_contains "names the spec and the release" "$OUT" "::error::b/openapi.json exists in release v1.0.0 but this change deletes it."

echo "release tag: a non-breaking change passes"
setup
release v1.0.0
echo '{"v":2}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "exits 0" 0 "$RC"
assert_file_has "a is diffed strictly" "$STUB_LOG" "a/openapi.json --fail-on-incompatible"
assert_file_has "b is diffed strictly" "$STUB_LOG" "b/openapi.json --fail-on-incompatible"

echo "release tag: the baseline is the release, not the base branch"
setup
release v1.0.0
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
g push -q origin pr:main
check
assert_eq "a breaking change fails even though main already has it" 1 "$RC"

echo "release tag: the newest tag in version order wins"
setup
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
release v1.9.0
echo '{"v":2}' > "$CLONE/a/openapi.json"
commit_change
release v1.10.0
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "v1.10.0 (clean) is the baseline, not v1.9.0 (already breaking)" 1 "$RC"

echo "release tag: a prerelease tag is never the baseline"
setup
release v1.0.0
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
release v1.1.0-rc1
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "v1.0.0 is the baseline (v1.1.0-rc1 already differs)" 1 "$RC"
assert_not_contains "it is a release, not advisory" "$OUT" "::notice::"
assert_file_has "strict diff" "$STUB_LOG" "--fail-on-incompatible"

echo "only a prerelease tag: no release, so advisory"
setup
release v1.0.0-rc1
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
check
assert_eq "exits 0" 0 "$RC"
assert_contains "advisory notice" "$OUT" "::notice::No v* release yet"
assert_file_lacks "no strict diff" "$STUB_LOG" "--fail-on-incompatible"

echo "ls-remote fails: the check fails rather than dropping to advisory"
setup
echo '{"breaking":true}' > "$CLONE/a/openapi.json"
commit_change
mkdir "$ROOT/fakebin"
REAL_GIT="$(command -v git)"
cat > "$ROOT/fakebin/git" <<GITSTUB
#!/bin/bash
if [ "\${1:-}" = "ls-remote" ]; then
    echo "fatal: unable to access origin" >&2
    exit 1
fi
exec "$REAL_GIT" "\$@"
GITSTUB
chmod +x "$ROOT/fakebin/git"
OUT=$(cd "$CLONE" && PATH="$ROOT/fakebin:$PATH" bash "$SCRIPT" main 2>&1)
RC=$?
rm -rf "$ROOT/fakebin"
assert_eq "exits 1" 1 "$RC"
assert_contains "the ls-remote error is shown" "$OUT" "unable to access origin"
assert_not_contains "no advisory notice" "$OUT" "::notice::"
assert_file_lacks "nothing was diffed" "$STUB_LOG" "openapi.json"

echo "release tag: a spec deleted since the release fails"
setup
release v1.0.0
g rm -q a/openapi.json
commit_change
check
assert_eq "exits 1" 1 "$RC"
assert_contains "names the spec and the release" "$OUT" "::error::a/openapi.json exists in release v1.0.0 but this change deletes it."

echo "release tag: a new spec passes with a message"
setup
release v1.0.0
mkdir "$CLONE/c"
echo '{"v":1}' > "$CLONE/c/openapi.json"
commit_change
check
assert_eq "exits 0" 0 "$RC"
assert_contains "says there is nothing to compare" "$OUT" "release v1.0.0 has no c/openapi.json: nothing to compare"

finish_tests
