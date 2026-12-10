#!/bin/bash
# Tests scripts/release.sh with stub gh, ssh, docker and osascript on PATH. git is the real one, working in a throwaway
# clone of a throwaway bare "origin", so the tags, the fetch, ahead/behind and the push are the real thing. Nothing
# here touches GitHub, GHCR, Docker, a host or the network.

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=/dev/null
. "$HERE/helpers.sh"
SCRIPT="$HERE/../release.sh"

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

export GIT_CONFIG_GLOBAL=/dev/null
export GIT_CONFIG_SYSTEM=/dev/null
export GIT_TERMINAL_PROMPT=0
export GIT_AUTHOR_NAME=tester GIT_AUTHOR_EMAIL=tester@example.test
export GIT_COMMITTER_NAME=tester GIT_COMMITTER_EMAIL=tester@example.test
export HC_POLL_INTERVAL=0
export HC_RUN_WAIT_TRIES=2
unset HC_MODULES HC_DEPLOY_HOST

# --- stubs ------------------------------------------------------------------

BIN="$WORK/bin"
mkdir -p "$BIN"

# gh: run list for a commit reads commit-runs.N (N = the call number, the last file repeats); run list for a tag
# prints one run on the origin's main commit; run watch exits STUB_WATCH_RC (the tag run, id 777: STUB_TAG_WATCH_RC);
# run view prints tag-run-view.json; release create keeps its notes file.
cat > "$BIN/gh" <<'STUB'
#!/bin/bash
echo "gh $*" >> "$STUB_LOG"
case "$1 $2" in
    "run list")
        case "$*" in
            *--commit*)
                n=$(( $(cat "$STUB_DIR/commit-calls" 2>/dev/null || echo 0) + 1 ))
                echo "$n" > "$STUB_DIR/commit-calls"
                f="$STUB_DIR/commit-runs.$n"
                [ -f "$f" ] || f=$(ls "$STUB_DIR"/commit-runs.* | sort | tail -n 1)
                cat "$f"
                ;;
            *--branch*)
                printf '[{"databaseId":777,"headSha":"%s"}]\n' "$(git -C "$STUB_ORIGIN" rev-parse main)"
                ;;
        esac
        ;;
    "run watch")
        if [ "$3" = "777" ]; then exit "${STUB_TAG_WATCH_RC:-0}"; fi
        exit "${STUB_WATCH_RC:-0}"
        ;;
    "run view")
        case "$*" in
            *--jq*) echo "https://example.test/run/777" ;;
            *) cat "$STUB_DIR/tag-run-view.json" ;;
        esac
        ;;
    "release create")
        while [ "$#" -gt 0 ]; do
            if [ "$1" = "--notes-file" ]; then cp "$2" "$STUB_DIR/release-notes.md"; fi
            shift
        done
        exit "${STUB_RELEASE_RC:-0}"
        ;;
esac
exit 0
STUB

# ssh: one numbered file of stdin per call; the deploy call (its payload runs ./deploy.sh) exits STUB_DEPLOY_RC, the
# call after it STUB_AFTER_RC.
cat > "$BIN/ssh" <<'STUB'
#!/bin/bash
n=$(( $(cat "$STUB_DIR/ssh-calls" 2>/dev/null || echo 0) + 1 ))
echo "$n" > "$STUB_DIR/ssh-calls"
echo "ssh $*" >> "$STUB_LOG"
cat > "$STUB_DIR/ssh-stdin.$n"
if grep -q './deploy.sh' "$STUB_DIR/ssh-stdin.$n"; then
    echo "deploy.sh output here"
    exit "${STUB_DEPLOY_RC:-0}"
fi
echo "deployed release: stub"
exit "${STUB_AFTER_RC:-0}"
STUB

# docker: buildx imagetools inspect <image:tag>. A module in STUB_PRIVATE fails its first STUB_PRIVATE_FAILS calls.
cat > "$BIN/docker" <<'STUB'
#!/bin/bash
ref="${*: -1}"
echo "docker $*" >> "$STUB_LOG"
if [ -d "${DOCKER_CONFIG:-}" ] && [ -z "$(ls -A "$DOCKER_CONFIG")" ]; then
    echo "DOCKER_CONFIG=empty-dir" >> "$STUB_LOG"
fi
module="${ref##*home-control-}"
module="${module%%:*}"
if [[ " ${STUB_PRIVATE:-} " == *" $module "* ]]; then
    n=$(( $(cat "$STUB_DIR/private-$module" 2>/dev/null || echo 0) + 1 ))
    echo "$n" > "$STUB_DIR/private-$module"
    if [ "$n" -le "${STUB_PRIVATE_FAILS:-1}" ]; then
        echo "unauthorized" >&2
        exit 1
    fi
fi
echo "Name: $ref"
STUB

cat > "$BIN/osascript" <<'STUB'
#!/bin/bash
echo "osascript $*" >> "$STUB_LOG"
STUB
chmod +x "$BIN"/gh "$BIN"/ssh "$BIN"/docker "$BIN"/osascript

# --- harness ----------------------------------------------------------------

# commit REPO NAME [CATEGORY TITLE]: a commit, with a changelog.d entry when a category is given.
commit() {
    local repo="$1" name="$2"
    echo "$name" >> "$repo/file.txt"
    if [ -n "${3:-}" ]; then
        mkdir -p "$repo/changelog.d"
        SEQ=$((SEQ + 1))
        printf '### %s — %s\n\nBody of %s.\n' "$3" "$4" "$name" > "$repo/changelog.d/2026121$SEQ-$name.md"
    fi
    git -C "$repo" add -A
    git -C "$repo" commit -q -m "$name"
}

# new_case [TAG...]: an origin and a clone on main; c1 is tagged with each TAG (pushed) and c2 and c3, each with a
# changelog.d entry, come after it.
new_case() {
    CASE=$(mktemp -d "$WORK/case.XXXXXX")
    export STUB_DIR="$CASE" STUB_LOG="$CASE/stub.log"
    export STUB_ORIGIN="$CASE/origin.git"
    ORIGIN="$STUB_ORIGIN"
    CLONE="$CASE/work"
    SEQ=0
    unset STUB_PRIVATE STUB_PRIVATE_FAILS STUB_DEPLOY_RC STUB_AFTER_RC STUB_TAG_WATCH_RC STUB_WATCH_RC STUB_RELEASE_RC HC_MODULES HC_DEPLOY_HOST
    git init -q --bare -b main "$ORIGIN"
    git init -q -b main "$CLONE"
    git -C "$CLONE" remote add origin "$ORIGIN"
    printf 'config.yaml\nsecrets/\n' > "$CLONE/.gitignore"
    commit "$CLONE" c1 Added "First thing"
    local tag
    for tag in "$@"; do
        git -C "$CLONE" tag -a "$tag" -m "$tag"
    done
    commit "$CLONE" c2 Added "Second thing"
    commit "$CLONE" c3 Fixed "Third thing"
    git -C "$CLONE" push -q origin main --tags
    git -C "$CLONE" fetch -q origin
    mkdir -p "$CLONE/secrets"
    echo "canary-config-content" > "$CLONE/config.yaml"
    echo "canary-secret-content" > "$CLONE/secrets/gh-token"
    cat > "$CASE/commit-runs.1" <<'JSON'
[{"databaseId":100,"status":"completed","conclusion":"success","url":"https://example.test/run/100"}]
JSON
    cat > "$CASE/tag-run-view.json" <<'JSON'
{"url":"https://example.test/run/777","jobs":[
 {"name":"Detect docs-only change","conclusion":"success"},
 {"name":"Publish — sonos-service","conclusion":"success"},
 {"name":"Publish — hue-service","conclusion":"success"},
 {"name":"Publish — deck-adapter","conclusion":"success"}]}
JSON
}

# run_rel INPUT ARGS...: runs the script in the clone with INPUT on stdin. OUT is its output, RC its exit status.
run_rel() {
    local input="$1"
    shift
    OUT=$(cd "$CLONE" && printf '%b' "$input" | GH_TOKEN=canary-env-token PATH="$BIN:$PATH" bash "$SCRIPT" "$@" 2>&1)
    RC=$?
}

origin_tags() { git -C "$ORIGIN" tag -l | sort | tr '\n' ' ' | sed 's/ $//'; }
log_count() { { grep -F -- "$1" "$STUB_LOG" 2>/dev/null || true; } | wc -l | tr -d ' '; }

# --- version computation ----------------------------------------------------

# choice_gives TAGS-DESCRIPTION CHOICE EXPECTED-TAG PROMPT-TEXT [TAG...]
check_choice() {
    local description="$1" choice="$2" expected="$3" prompt="$4"
    shift 4
    new_case "$@"
    run_rel "$choice\n" --no-deploy
    assert_eq "$description: exit status" "0" "$RC"
    assert_contains "$description: the prompt shows the numbers" "$OUT" "$prompt"
    assert_contains "$description: the tag is on origin" "$(git -C "$ORIGIN" tag -l)" "$expected"
}

echo "-- version computation"
check_choice "no tags, 1" 1 v1.0.0 "(1) major v1.0.0  (2) minor v0.1.0  (3) patch v0.0.1"
check_choice "no tags, 2" 2 v0.1.0 "(1) major v1.0.0  (2) minor v0.1.0  (3) patch v0.0.1"
check_choice "no tags, 3" 3 v0.0.1 "(1) major v1.0.0  (2) minor v0.1.0  (3) patch v0.0.1"
check_choice "v0.3.7, 1" 1 v1.0.0 "(1) major v1.0.0  (2) minor v0.4.0  (3) patch v0.3.8" v0.3.7
check_choice "v0.3.7, 2" 2 v0.4.0 "(1) major v1.0.0  (2) minor v0.4.0  (3) patch v0.3.8" v0.3.7
check_choice "v0.3.7, 3" 3 v0.3.8 "(1) major v1.0.0  (2) minor v0.4.0  (3) patch v0.3.8" v0.3.7
check_choice "prereleases and other tags are ignored" 3 v0.3.8 "(3) patch v0.3.8" v0.3.7 v1.0.0-rc1 v2.0.0-beta.2 v2.0 vfoo v9

# The tags are made on different commits, newest last: v0.10.0 is older than v0.9.0 but higher.
new_case
git -C "$CLONE" tag -a v0.10.0 -m x HEAD~2
git -C "$CLONE" tag -a v0.9.0 -m x HEAD~1
git -C "$CLONE" tag -a v0.2.0 -m x HEAD
git -C "$CLONE" push -q origin --tags
run_rel "3\n" --no-deploy
assert_contains "the highest tag by version wins, not by date" "$OUT" "(3) patch v0.10.1"

new_case v0.3.7
run_rel "1\n" --no-deploy
assert_contains "the commits since the tag are listed" "$OUT" "2 commit(s) since it"
assert_contains "the changelog entries since the tag are listed" "$OUT" "### Fixed — Third thing"
assert_not_contains "an entry from before the tag is not listed" "$OUT" "First thing"

new_case
run_rel "q\n" --no-deploy
assert_contains "no tag: the base is 0.0.0 and all commits are counted" "$OUT" "3 commit(s) in all"

# --- the prompt -------------------------------------------------------------

echo "-- the prompt"
new_case v0.3.7
run_rel "x\n0\n\n4\n2\n" --no-deploy
assert_eq "invalid input re-asks, then 2 is accepted" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_eq "the invalid answers were each refused" "4" "$(grep -c 'Please answer 1, 2, 3 or q' <<< "$OUT")"

new_case v0.3.7
run_rel "q\n"
assert_eq "q quits with status 0" "0" "$RC"
assert_eq "q creates no tag" "v0.3.7" "$(origin_tags)"
assert_eq "q creates no local tag either" "v0.3.7" "$(git -C "$CLONE" tag -l)"
assert_eq "q calls no gh and no ssh" "00" "$(log_count 'gh ')$(log_count 'ssh ')"

new_case v0.3.7
run_rel ""
assert_eq "end of input without an answer stops with an error" "1" "$RC"
assert_eq "end of input creates no tag" "v0.3.7" "$(origin_tags)"

new_case v0.3.7
run_rel "" 1.0.0 --no-deploy
assert_eq "VERSION skips the prompt" "v0.3.7 v1.0.0" "$(origin_tags)"
new_case v0.3.7
run_rel "" v0.3.8 --no-deploy
assert_eq "VERSION may carry a v" "v0.3.7 v0.3.8" "$(origin_tags)"

# --- refusals ---------------------------------------------------------------

echo "-- refusals"
refuses() { # DESCRIPTION NEEDLE: the last run failed, said NEEDLE, and tagged nothing
    assert_eq "$1: exit status 1" "1" "$RC"
    assert_contains "$1: says why" "$OUT" "$2"
    assert_not_contains "$1: no tag was made" "$(git -C "$CLONE" tag -l)" "v0.4.0"
    assert_eq "$1: nothing was pushed or released" "0" "$(log_count 'release create')"
    assert_eq "$1: no ssh" "0" "$(log_count 'ssh ')"
}

# on a feature branch: the script switches to main, and fast-forwards it when origin has moved
new_case v0.3.7
OTHER="$CASE/other"
git clone -q "$ORIGIN" "$OTHER"
commit "$OTHER" from-other Added "From the other clone"
git -C "$OTHER" push -q origin main
git -C "$CLONE" checkout -q -b feature
run_rel "2\n" --no-deploy
assert_eq "feature branch: the release goes ahead" "0" "$RC"
assert_contains "feature branch: says it switched" "$OUT" "switched from feature to main"
assert_contains "feature branch: says it fast-forwarded" "$OUT" "fast-forwarded main by 1 commit(s)"
assert_eq "feature branch: ends on main" "main" "$(git -C "$CLONE" rev-parse --abbrev-ref HEAD)"
assert_eq "feature branch: the tag is on origin's head" "$(git -C "$ORIGIN" rev-parse main)" "$(git -C "$ORIGIN" rev-parse 'v0.4.0^{commit}')"

new_case v0.3.7
echo changed >> "$CLONE/file.txt"
git -C "$CLONE" checkout -q -b feature
run_rel "2\n"
refuses "dirty tree" "changes to tracked files"
assert_contains "dirty tree: lists the changed file" "$OUT" "file.txt"
assert_eq "dirty tree: no switch was made" "feature" "$(git -C "$CLONE" rev-parse --abbrev-ref HEAD)"
assert_eq "dirty tree: the change was not discarded" "changed" "$(tail -n 1 "$CLONE/file.txt")"
assert_eq "dirty tree: nothing was stashed" "" "$(git -C "$CLONE" stash list)"

new_case v0.3.7
echo stray > "$CLONE/untracked.txt"
run_rel "2\n" --no-deploy
assert_eq "untracked files do not stop a release" "0" "$RC"
assert_contains "untracked files are listed as a warning" "$OUT" "WARNING: untracked files are ignored"
assert_contains "the untracked file is named" "$OUT" "untracked.txt"

new_case v0.3.7
commit "$CLONE" local-only
run_rel "2\n"
refuses "ahead of origin" "ahead of origin/main"

# diverged: both sides have a commit the other lacks
new_case v0.3.7
OTHER="$CASE/other"
git clone -q "$ORIGIN" "$OTHER"
commit "$OTHER" from-other Added "From the other clone"
git -C "$OTHER" push -q origin main
commit "$CLONE" local-only
run_rel "2\n"
refuses "diverged" "diverged from origin/main"
assert_contains "diverged: lists the unpushed commit" "$OUT" "local-only"

new_case
git -C "$CLONE" tag -a v0.0.1 -m local-only
run_rel "3\n"
assert_eq "a tag that exists locally is refused" "1" "$RC"
assert_contains "a tag that exists locally says so" "$OUT" "already exists here"
assert_eq "a tag that exists locally is not pushed" "" "$(origin_tags)"

new_case v0.3.7
run_rel "" 0.3.7
assert_eq "VERSION equal to the current is refused" "1" "$RC"
assert_contains "VERSION equal to the current says so" "$OUT" "not greater than the current version v0.3.7"
run_rel "" 0.3.6
assert_eq "VERSION below the current is refused" "1" "$RC"
run_rel "" 1.2
assert_eq "a malformed VERSION is refused" "1" "$RC"
run_rel "" "1.0.0; touch x"
assert_eq "a hostile VERSION is refused" "1" "$RC"
assert_eq "a hostile VERSION made nothing" "v0.3.7" "$(origin_tags)"

new_case v0.3.7
printf '[{"databaseId":100,"status":"completed","conclusion":"failure","url":"https://example.test/run/100"}]\n' > "$CASE/commit-runs.1"
run_rel "2\n"
refuses "a failed Image run" "did not succeed"
assert_contains "a failed Image run names the run" "$OUT" "https://example.test/run/100"

new_case v0.3.7
printf '[]\n' > "$CASE/commit-runs.1"
run_rel "2\n"
refuses "no Image run" "no Image workflow run"

new_case v0.3.7
printf '[{"databaseId":100,"status":"in_progress","conclusion":null,"url":"https://example.test/run/100"}]\n' > "$CASE/commit-runs.1"
printf '[{"databaseId":100,"status":"completed","conclusion":"success","url":"https://example.test/run/100"}]\n' > "$CASE/commit-runs.2"
run_rel "2\n" --no-deploy
assert_eq "a running Image run is waited for" "0" "$RC"
assert_contains "gh run watch was called for that run" "$(cat "$STUB_LOG")" "gh run watch 100 --exit-status"
assert_eq "after the wait the tag is made" "v0.3.7 v0.4.0" "$(origin_tags)"

new_case v0.3.7
run_rel "2\n" --no-deploy --bogus
assert_eq "an unknown option is refused" "1" "$RC"
run_rel "" --redeploy v0.3.7 --no-deploy
assert_eq "--redeploy with --no-deploy is refused" "1" "$RC"
HC_MODULES="hue-service evil;rm" run_rel "2\n" --no-deploy
assert_eq "an unknown HC_MODULES entry is refused" "1" "$RC"
HC_DEPLOY_HOST="-oProxyCommand=x" run_rel "2\n" --no-deploy
assert_eq "a host that looks like an ssh option is refused" "1" "$RC"

# --- the happy path ---------------------------------------------------------

echo "-- the happy path"
new_case v0.3.7
run_rel "2\n"
assert_eq "exit status 0" "0" "$RC"
assert_eq "only the new tag was pushed" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_eq "the tag is on origin/main's commit" "$(git -C "$ORIGIN" rev-parse main)" "$(git -C "$ORIGIN" rev-parse 'v0.4.0^{commit}')"
assert_eq "the tag is annotated" "tag" "$(git -C "$ORIGIN" cat-file -t refs/tags/v0.4.0)"
tag_message=$(git -C "$ORIGIN" tag -l --format='%(contents)' v0.4.0)
assert_contains "the tag message names the release" "$tag_message" "Release v0.4.0"
assert_contains "the tag message lists the changelog titles" "$tag_message" "- Added: Second thing"
assert_contains "the tag message lists every title" "$tag_message" "- Fixed: Third thing"
assert_contains "gh release create is verified against the tag" "$(cat "$STUB_LOG")" "gh release create v0.4.0 --verify-tag"
notes=$(cat "$CASE/release-notes.md")
assert_contains "the notes group Added" "$notes" "### Added"
assert_contains "the notes list an Added entry" "$notes" "- Second thing"
assert_contains "the notes group Fixed" "$notes" "### Fixed"
assert_not_contains "the notes leave out an entry from before the previous tag" "$notes" "First thing"
assert_contains "the Image run of the tag is watched" "$(cat "$STUB_LOG")" "gh run watch 777 --exit-status"
assert_contains "the packages are looked up" "$(cat "$STUB_LOG")" "docker buildx imagetools inspect ghcr.io/gregochr/home-control-hue-service:v0.4.0"
assert_contains "the packages are looked up with no login" "$(cat "$STUB_LOG")" "DOCKER_CONFIG=empty-dir"
assert_contains "ssh goes to the default host with the version as an argument" "$(cat "$STUB_LOG")" "ssh dockermacmini bash -s -- v0.4.0"
assert_eq "ssh is called twice: the deploy and the report" "2" "$(cat "$CASE/ssh-calls")"
assert_contains "the deploy output streams through" "$OUT" "deploy.sh output here"
assert_contains "the host's report is printed" "$OUT" "deployed release: stub"
assert_contains "a macOS notification is sent" "$(cat "$STUB_LOG")" "osascript"
assert_contains "the bell rings" "$OUT" "$(printf '\a')"

payload=$(cat "$CASE/ssh-stdin.1")
assert_contains "the payload fetches from the tag" "$payload" "raw.githubusercontent.com/gregochr/home-control/\$version"
assert_contains "the payload runs deploy.sh with the argument" "$payload" "./deploy.sh \"\$version\""
assert_not_contains "the version is not interpolated into the payload" "$payload" "v0.4.0"
assert_not_contains "the payload has no sudo" "$payload" "sudo"
assert_not_contains "the payload never touches config.yaml" "$payload" "config.yaml"
assert_file_lacks "ssh calls carry no config content" "$STUB_LOG" "canary-config-content"
assert_file_lacks "ssh calls carry no secret content" "$STUB_LOG" "canary-secret-content"
assert_file_lacks "ssh calls carry no token" "$STUB_LOG" "canary-env-token"
assert_not_contains "no payload carries config content" "$(cat "$CASE"/ssh-stdin.*)" "canary-config-content"
assert_not_contains "no payload carries secret content" "$(cat "$CASE"/ssh-stdin.*)" "canary-secret-content"
assert_not_contains "no payload carries the token" "$(cat "$CASE"/ssh-stdin.*)" "canary-env-token"

new_case v0.3.7
HC_DEPLOY_HOST=otherbox run_rel "" 1.0.0
assert_contains "HC_DEPLOY_HOST overrides the host" "$(cat "$STUB_LOG")" "ssh otherbox bash -s -- v1.0.0"
assert_not_contains "HC_MODULES unset: no module is passed" "$(cat "$STUB_LOG")" "v1.0.0 hue-service"

new_case v0.3.7
HC_MODULES="hue-service sonos-service" run_rel "" 1.0.0
assert_contains "HC_MODULES is passed through when set" "$(cat "$STUB_LOG")" "ssh dockermacmini bash -s -- v1.0.0 hue-service sonos-service"
assert_not_contains "only the named packages are checked" "$(cat "$STUB_LOG")" "home-control-deck-adapter:v1.0.0"

new_case v0.3.7
STUB_DEPLOY_RC=3 run_rel "2\n"
assert_eq "the deploy's exit status is the script's" "3" "$RC"
assert_eq "the tag stays after a failed deploy" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_contains "a failed deploy says how to re-run only the deploy" "$OUT" "scripts/release.sh --redeploy v0.4.0"
assert_contains "a failed deploy says the tag stays" "$OUT" "tag v0.4.0 stays"
assert_contains "a failed notification is sent" "$(cat "$STUB_LOG")" "FAILED (exit 3)"

new_case v0.3.7
STUB_DEPLOY_RC=255 run_rel "2\n"
assert_eq "an ssh failure is propagated" "255" "$RC"
assert_contains "an ssh failure points at Tailscale" "$OUT" "is Tailscale up"

new_case v0.3.7
STUB_AFTER_RC=1 run_rel "2\n"
assert_eq "a service not answering after a good deploy fails the release" "1" "$RC"

new_case v0.3.7
cat > "$CASE/tag-run-view.json" <<'JSON'
{"url":"https://example.test/run/777","jobs":[
 {"name":"Publish — sonos-service","conclusion":"success"},
 {"name":"Publish — hue-service","conclusion":"failure"},
 {"name":"Publish — deck-adapter","conclusion":"success"}]}
JSON
run_rel "2\n"
assert_eq "a failed Publish job stops the release" "1" "$RC"
assert_contains "a failed Publish job names the run" "$OUT" "2 of 3 Publish jobs succeeded"
assert_eq "no GitHub Release for a failed publish" "0" "$(log_count 'release create')"
assert_eq "no ssh for a failed publish" "0" "$(log_count 'ssh ')"
assert_eq "the tag stays after a failed publish" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_contains "a failed publish says how to redeploy" "$OUT" "--redeploy v0.4.0"

new_case v0.3.7
STUB_TAG_WATCH_RC=1 run_rel "2\n"
assert_eq "a failed tag run stops the release" "1" "$RC"
assert_contains "a failed tag run gives its URL" "$OUT" "https://example.test/run/777"
assert_eq "no GitHub Release for a failed tag run" "0" "$(log_count 'release create')"

new_case v0.3.7
STUB_RELEASE_RC=1 run_rel "2\n"
assert_eq "a failed GitHub Release stops before the deploy" "1" "$RC"
assert_eq "no ssh after a failed GitHub Release" "0" "$(log_count 'ssh ')"

# --- --no-deploy and --redeploy ---------------------------------------------

echo "-- --no-deploy and --redeploy"
new_case v0.3.7
run_rel "2\n" --no-deploy
assert_eq "--no-deploy: exit status 0" "0" "$RC"
assert_eq "--no-deploy: the tag is pushed" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_eq "--no-deploy: the release is created" "1" "$(log_count 'release create')"
assert_eq "--no-deploy: the packages are checked" "3" "$(log_count 'docker buildx')"
assert_eq "--no-deploy: ssh is never called" "0" "$(log_count 'ssh ')"
assert_contains "--no-deploy: says how to deploy later" "$OUT" "--redeploy v0.4.0"

new_case v0.3.7
git -C "$CLONE" checkout -q -b feature
echo dirty > "$CLONE/untracked.txt"
run_rel "" --redeploy v0.3.7
assert_eq "--redeploy: needs neither main nor a clean tree" "0" "$RC"
assert_eq "--redeploy: makes no tag" "v0.3.7" "$(origin_tags)"
assert_eq "--redeploy: asks nothing of the Image workflow" "0" "$(log_count 'gh ')"
assert_eq "--redeploy: makes no release" "0" "$(log_count 'release create')"
assert_contains "--redeploy: deploys the tag" "$(cat "$STUB_LOG")" "ssh dockermacmini bash -s -- v0.3.7"
assert_eq "--redeploy: checks the packages" "3" "$(log_count 'docker buildx')"

new_case v0.3.7
run_rel "" --redeploy v0.5.0
assert_eq "--redeploy: a tag that does not exist is refused" "1" "$RC"
assert_contains "--redeploy: says the tag is missing" "$OUT" "does not exist on origin"
assert_eq "--redeploy: no ssh for a missing tag" "0" "$(log_count 'ssh ')"
run_rel "" --redeploy 'v0.3.7;ls'
assert_eq "--redeploy: a hostile tag is refused" "1" "$RC"

new_case v0.3.7
STUB_DEPLOY_RC=4 run_rel "" --redeploy v0.3.7
assert_eq "--redeploy: the deploy's exit status is the script's" "4" "$RC"

# --- private packages -------------------------------------------------------

echo "-- private packages"
new_case v0.3.7
STUB_PRIVATE="hue-service deck-adapter" STUB_PRIVATE_FAILS=1 run_rel "2\n\n" --no-deploy
assert_eq "private package: the script waits and then goes on" "0" "$RC"
assert_contains "private package: names the package" "$OUT" "ghcr.io/gregochr/home-control-hue-service:v0.4.0"
assert_contains "private package: names the other package" "$OUT" "ghcr.io/gregochr/home-control-deck-adapter:v0.4.0"
assert_contains "private package: says where to make it public" "$OUT" "Change visibility, Public"
assert_contains "private package: re-checks and finds them public" "$OUT" "every image resolves anonymously"
assert_eq "private package: the re-check looked again" "6" "$(log_count 'docker buildx')"

new_case v0.3.7
STUB_PRIVATE="hue-service" STUB_PRIVATE_FAILS=9 run_rel "2\nq\n"
assert_eq "private package: q stops" "1" "$RC"
assert_eq "private package: no ssh after q" "0" "$(log_count 'ssh ')"
assert_contains "private package: q says how to carry on" "$OUT" "--redeploy v0.4.0"

new_case v0.3.7
STUB_PRIVATE="hue-service" STUB_PRIVATE_FAILS=9 run_rel "" 1.0.0 --yes
assert_eq "private package: --yes never waits" "1" "$RC"
assert_eq "private package: --yes does not deploy" "0" "$(log_count 'ssh ')"

# --- docker missing ---------------------------------------------------------

echo "-- no docker"
NODOCKER="$WORK/nodocker-bin"
mkdir -p "$NODOCKER"
for tool in gh ssh osascript; do ln -s "$BIN/$tool" "$NODOCKER/$tool"; done
for tool in git jq sed grep mktemp rm cat sleep mkdir sort tr ls bash env sh head tail cp wc dirname basename date uname; do
    real=$(command -v "$tool" 2>/dev/null || true)
    [ -n "$real" ] && [ -x "$real" ] && ln -sf "$real" "$NODOCKER/$tool"
done
new_case v0.3.7
OUT=$(cd "$CLONE" && printf '' | PATH="$NODOCKER" "$NODOCKER/bash" "$SCRIPT" 1.0.0 2>&1)
RC=$?
assert_eq "no docker: the check is skipped and the release goes on" "0" "$RC"
assert_contains "no docker: says the check was skipped" "$OUT" "docker is not installed here"
assert_contains "no docker: still deploys" "$(cat "$STUB_LOG")" "ssh dockermacmini bash -s -- v1.0.0"

# --- help -------------------------------------------------------------------

echo "-- help"
new_case v0.3.7
run_rel "" --help
assert_eq "--help exits 0" "0" "$RC"
assert_contains "--help describes the options" "$OUT" "--redeploy vX.Y.Z"
assert_eq "--help creates nothing" "v0.3.7" "$(origin_tags)"

finish_tests
