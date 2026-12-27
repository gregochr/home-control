#!/bin/bash
# Tests scripts/release.sh with stub gh, ssh, curl and osascript on PATH. git is the real one, working in a throwaway
# clone of a throwaway bare "origin", so the tags, the fetch, ahead/behind and the push are the real thing. Nothing
# here touches GitHub, GHCR, a host or the network. The stub ssh runs the script it is sent for real, with bash, in a
# throwaway directory standing in for /opt/home-control (HC_ROOT), against the stub curl.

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
                all="$*"
                ref="${all#*--branch }"
                ref="${ref%% *}"
                if [ "$ref" != main ]; then
                    printf '[{"databaseId":777,"headSha":"%s"}]\n' "$(git -C "$STUB_ORIGIN" rev-parse "$ref^{commit}")"
                fi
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
    "release view")
        [ -n "${STUB_RELEASE_EXISTS:-}" ]
        exit $?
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

# ssh: one numbered file of stdin per call. The script it is sent is run for real with bash, as the host would, in
# STUB_REMOTE_ROOT (HC_ROOT) with the arguments after `bash -s --`. STUB_SSH_RC (255) makes ssh itself fail instead.
cat > "$BIN/ssh" <<'STUB'
#!/bin/bash
n=$(( $(cat "$STUB_DIR/ssh-calls" 2>/dev/null || echo 0) + 1 ))
echo "$n" > "$STUB_DIR/ssh-calls"
echo "ssh $*" >> "$STUB_LOG"
cat > "$STUB_DIR/ssh-stdin.$n"
if [ -n "${STUB_SSH_RC:-}" ]; then exit "$STUB_SSH_RC"; fi
shift 4
HC_ROOT="${STUB_REMOTE_ROOT:-$STUB_DIR/remote}" bash -s -- "$@" < "$STUB_DIR/ssh-stdin.$n"
STUB

# curl, for both sides. GHCR: the token endpoint, then a HEAD of the manifest, which must carry no credentials but
# the token just handed out (anything else is logged as ANON_VIOLATION and fails). A module in STUB_PRIVATE answers
# STUB_PRIVATE_CODE (default 401) for its first STUB_PRIVATE_FAILS manifest calls; STUB_GHCR_CODE ("module=code ...")
# fixes a module's answer; a module in STUB_TOKEN_PRIVATE has its first STUB_TOKEN_FAILS token requests answered
# STUB_TOKEN_CODE (default 403) with no token, STUB_TOKEN_BODY=empty|notoken|notjson spoils a 200 body;
# STUB_CURL_FAIL=token|manifest makes that call fail like a network error. raw.github: writes
# the file named by -o (the stub deploy.sh exits STUB_DEPLOY_RC); STUB_FETCH_FAIL_N=n fails the nth fetch.
# STUB_FETCHED_APPS makes the fetched compose.yaml one with those services. The
# loopback health probe fails when STUB_HEALTH_FAIL is set.
cat > "$BIN/curl" <<'STUB'
#!/bin/bash
echo "curl $*" >> "$STUB_LOG"
url="${*: -1}"
out=""
auth=""
anon=1
args=("$@")
for ((i = 0; i < ${#args[@]}; i++)); do
    case "${args[$i]}" in
        -o) out="${args[$((i + 1))]}" ;;
        -H) case "${args[$((i + 1))]}" in Authorization:*) auth="${args[$((i + 1))]}" ;; esac ;;
        -u|--user|-n|--netrc|--oauth2-bearer|-b|--cookie|--netrc-file) anon=0 ;;
    esac
done
case "$url" in
    *ghcr.io/token*)
        [ -z "$auth" ] || anon=0
        if [ "$anon" -eq 0 ]; then echo "ANON_VIOLATION token" >> "$STUB_LOG"; exit 1; fi
        [ "${STUB_CURL_FAIL:-}" != token ] || exit 6
        module="${url#*home-control-}"
        module="${module%%:*}"
        tcode=200
        if [[ " ${STUB_TOKEN_PRIVATE:-} " == *" $module "* ]]; then
            n=$(( $(cat "$STUB_DIR/token-$module" 2>/dev/null || echo 0) + 1 ))
            echo "$n" > "$STUB_DIR/token-$module"
            [ "$n" -gt "${STUB_TOKEN_FAILS:-1}" ] || tcode="${STUB_TOKEN_CODE:-403}"
        fi
        case "$tcode" in
            200)
                case "${STUB_TOKEN_BODY:-ok}" in
                    ok) body='{"token":"stub-token"}' ;;
                    empty) body='' ;;
                    notoken) body='{"other":1}' ;;
                    notjson) body='<html>oops' ;;
                esac ;;
            *) body='{"errors":[{"code":"DENIED"}]}' ;;
        esac
        if [ -n "$out" ]; then printf '%s' "$body" > "$out"; else printf '%s' "$body"; fi
        case " $* " in *" -w "*) printf '%s' "$tcode" ;; esac
        ;;
    *ghcr.io/v2/*/manifests/*)
        if [ "$anon" -eq 0 ] || [ "$auth" != "Authorization: Bearer stub-token" ]; then
            echo "ANON_VIOLATION manifest" >> "$STUB_LOG"
            exit 1
        fi
        [ "${STUB_CURL_FAIL:-}" != manifest ] || exit 6
        module="${url#*home-control-}"
        module="${module%%/*}"
        code=200
        if [[ " ${STUB_PRIVATE:-} " == *" $module "* ]]; then
            n=$(( $(cat "$STUB_DIR/private-$module" 2>/dev/null || echo 0) + 1 ))
            echo "$n" > "$STUB_DIR/private-$module"
            [ "$n" -gt "${STUB_PRIVATE_FAILS:-1}" ] || code="${STUB_PRIVATE_CODE:-401}"
        fi
        for pair in ${STUB_GHCR_CODE:-}; do
            [ "${pair%%=*}" != "$module" ] || code="${pair#*=}"
        done
        printf '%s' "$code"
        ;;
    *raw.githubusercontent.com*)
        n=$(( $(cat "$STUB_DIR/raw-calls" 2>/dev/null || echo 0) + 1 ))
        echo "$n" > "$STUB_DIR/raw-calls"
        if [ "${STUB_FETCH_FAIL_N:-0}" = "$n" ]; then exit 22; fi
        version="${url#*home-control/}"
        version="${version%%/*}"
        case "$url" in
            */deploy.sh)
                printf '#!/bin/bash\necho "stub deploy.sh $* modules=${HC_MODULES:-none} lockfd=${HC_DEPLOY_LOCK_FD:-none}"\nif (flock -n 8) 8>"$HC_ROOT/deploy.lock"; then echo "lock=NOT-HELD"; else echo "lock=held"; fi\nexit "${STUB_DEPLOY_RC:-0}"\n' > "$out" ;;
            */compose.yaml)
                if [ -n "${STUB_FETCHED_APPS:-}" ]; then
                    printf 'services:\n' > "$out"
                    for app in $STUB_FETCHED_APPS; do printf '  %s:\n' "$app" >> "$out"; done
                else
                    printf 'new compose.yaml of %s\n' "$version" > "$out"
                fi ;;
            *) printf 'new %s of %s\n' "$(basename "$url")" "$version" > "$out" ;;
        esac
        ;;
    *127.0.0.1*)
        [ -z "${STUB_HEALTH_FAIL:-}" ]
        exit $?
        ;;
esac
exit 0
STUB

# docker: logs its arguments and the compose file of the host's root it ran against; STUB_DOCKER_RC makes it fail.
cat > "$BIN/docker" <<'STUB'
#!/bin/bash
echo "docker $*" >> "$STUB_LOG"
exit "${STUB_DOCKER_RC:-0}"
STUB
chmod +x "$BIN/docker"

# mktemp: the real one, keeping a list of what it made, so that a test can see that nothing is left behind.
cat > "$BIN/mktemp" <<'STUB'
#!/bin/bash
made=$(/usr/bin/mktemp "$@") || exit 1
echo "$made" >> "$STUB_DIR/mktemp-log"
echo "$made"
STUB
chmod +x "$BIN/mktemp"

cat > "$BIN/osascript" <<'STUB'
#!/bin/bash
echo "osascript $*" >> "$STUB_LOG"
STUB
# mv, cp and chmod: the real ones, except that STUB_FAIL_CMD="mv:compose.yaml" (command:file name) makes that command
# fail when one of its arguments is that file name.
for tool in mv cp chmod; do
    cat > "$BIN/$tool" <<STUB
#!/bin/bash
for arg in "\$@"; do
    if [ "\${STUB_FAIL_CMD:-}" = "$tool:\$(basename "\$arg")" ]; then
        echo "$tool: injected failure" >&2
        exit 1
    fi
done
exec /bin/$tool "\$@"
STUB
    chmod +x "$BIN/$tool"
done
chmod +x "$BIN"/gh "$BIN"/ssh "$BIN"/curl "$BIN"/osascript

# flock is the real one: the host-side script takes the deploy lock with it, and the lock tests need it to be real.
if ! command -v flock >/dev/null 2>&1; then
    echo "flock is required to run this test (Ubuntu: util-linux; macOS: brew install flock)"
    exit 1
fi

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
    export HC_SYSTEMD_DIR="$CASE/etc-systemd"
    CLONE="$CASE/work"
    SEQ=0
    unset STUB_PRIVATE STUB_PRIVATE_FAILS STUB_PRIVATE_CODE STUB_GHCR_CODE STUB_CURL_FAIL STUB_TOKEN_PRIVATE STUB_TOKEN_FAILS STUB_TOKEN_CODE STUB_TOKEN_BODY STUB_FETCH_FAIL_N STUB_HEALTH_FAIL STUB_FAIL_CMD STUB_SSH_RC STUB_REMOTE_ROOT STUB_RELEASE_EXISTS STUB_DEPLOY_RC STUB_TAG_WATCH_RC STUB_WATCH_RC STUB_RELEASE_RC STUB_DOCKER_RC STUB_FETCHED_APPS HC_MODULES HC_DEPLOY_HOST
    git init -q --bare -b main "$ORIGIN"
    git init -q -b main "$CLONE"
    git -C "$CLONE" remote add origin "$ORIGIN"
    printf 'config.yaml\nsecrets/\n' > "$CLONE/.gitignore"
    mkdir -p "$CLONE/scripts"
    cp "$SCRIPT" "$CLONE/scripts/release.sh"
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
    REMOTE_ROOT="$CASE/remote"
    mkdir -p "$REMOTE_ROOT/secrets"
    printf 'old compose\n' > "$REMOTE_ROOT/compose.yaml"
    printf '#!/bin/bash\necho old deploy\n' > "$REMOTE_ROOT/deploy.sh"
    chmod 0755 "$REMOTE_ROOT/deploy.sh"
    printf 'remote-config-content\n' > "$REMOTE_ROOT/config.yaml"
    printf 'remote-secret\n' > "$REMOTE_ROOT/secrets/gh-token"
    printf '{"current":{"version":"v0.3.7","versions":{"hue-service":"v0.3.7"}}}\n' > "$REMOTE_ROOT/release.json"
    cp "$REMOTE_ROOT/config.yaml" "$CASE/config.yaml.orig"
    cat > "$CASE/commit-runs.1" <<'JSON'
[{"databaseId":100,"status":"completed","conclusion":"success","url":"https://example.test/run/100"}]
JSON
    cat > "$CASE/tag-run-view.json" <<'JSON'
{"url":"https://example.test/run/777","jobs":[
 {"name":"Detect docs-only change","conclusion":"success"},
 {"name":"Publish — sonos-service","conclusion":"success"},
 {"name":"Publish — hue-service","conclusion":"success"},
 {"name":"Publish — deck-adapter","conclusion":"success"},
 {"name":"Publish — admin-app","conclusion":"success"},
 {"name":"Publish — music-service","conclusion":"success"}]}
JSON
}

# run_rel INPUT ARGS...: runs the script in the clone with INPUT on stdin. OUT is its output, RC its exit status.
run_rel() {
    local input="$1"
    shift
    OUT=$(cd "$CLONE" && printf '%b' "$input" | GH_TOKEN=canary-env-token PATH="$BIN:$PATH" "$BASH" "$SCRIPT" "$@" 2>&1)
    RC=$?
    if [ -n "${HC_TEST_VERBOSE:-}" ]; then printf '%s\n' "$OUT" | sed 's/^/    | /'; fi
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
assert_contains "the Image check before tagging is for main" "$(cat "$STUB_LOG")" "--commit $(git -C "$ORIGIN" rev-parse main) --branch main --event push"
assert_contains "gh release create is verified against the tag" "$(cat "$STUB_LOG")" "gh release create v0.4.0 --verify-tag"
notes=$(cat "$CASE/release-notes.md")
assert_contains "the notes group Added" "$notes" "### Added"
assert_contains "the notes list an Added entry" "$notes" "- Second thing"
assert_contains "the notes group Fixed" "$notes" "### Fixed"
assert_not_contains "the notes leave out an entry from before the previous tag" "$notes" "First thing"
assert_contains "the run URL is printed before the watch" "$OUT" "watching run 777: https://example.test/run/777"
assert_contains "the Image run of the tag is watched" "$(cat "$STUB_LOG")" "gh run watch 777 --exit-status"
assert_contains "the packages are looked up on GHCR" "$(cat "$STUB_LOG")" "https://ghcr.io/v2/gregochr/home-control-hue-service/manifests/v0.4.0"
assert_contains "the manifest query is a HEAD asking for the index types" "$(cat "$STUB_LOG")" "-I -H Authorization: Bearer stub-token -H Accept: application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.list.v2+json"
assert_contains "the token is asked for with a pull scope" "$(cat "$STUB_LOG")" "https://ghcr.io/token?scope=repository:gregochr/home-control-hue-service:pull"
assert_file_lacks "every GHCR request was anonymous" "$STUB_LOG" "ANON_VIOLATION"
assert_contains "ssh goes to the default host with the version as an argument" "$(cat "$STUB_LOG")" "ssh dockermacmini bash -s -- v0.4.0"
assert_eq "ssh is called twice: the deploy and the report" "2" "$(cat "$CASE/ssh-calls")"
assert_contains "the deploy output streams through" "$OUT" "stub deploy.sh v0.4.0 modules=none"
assert_contains "the host's report is printed" "$OUT" "deployed release: v0.3.7"
assert_contains "every service is probed" "$OUT" "deck-adapter (port 8783): up"
assert_contains "admin-app is probed on 8784" "$OUT" "admin-app (port 8784): up"
assert_contains "music-service is probed on 8785" "$OUT" "music-service (port 8785): up"
assert_eq "all five packages are checked" "5" "$(log_count '/manifests/v0.4.0')"
assert_contains "all five Publish jobs are waited for" "$OUT" "all 5 Publish jobs succeeded"
assert_contains "a macOS notification is sent" "$(cat "$STUB_LOG")" "osascript"
assert_contains "the bell rings" "$OUT" "$(printf '\a')"

payload=$(cat "$CASE/ssh-stdin.1")
assert_contains "the payload fetches from the tag" "$payload" "raw.githubusercontent.com/gregochr/home-control/\$version"
assert_contains "the payload runs deploy.sh with the argument" "$payload" "./deploy.sh \"\$version\""
assert_contains "the payload's root defaults to production" "$payload" "\${HC_ROOT:-/opt/home-control}"
assert_not_contains "the version is not interpolated into the payload" "$payload" "v0.4.0"
assert_not_contains "the payload has no sudo" "$payload" "sudo"
assert_not_contains "the payload never touches config.yaml" "$payload" "config.yaml"
assert_file_lacks "ssh calls carry no config content" "$STUB_LOG" "canary-config-content"
assert_file_lacks "ssh calls carry no secret content" "$STUB_LOG" "canary-secret-content"
assert_file_lacks "ssh calls carry no token" "$STUB_LOG" "canary-env-token"
assert_not_contains "no payload carries config content" "$(cat "$CASE"/ssh-stdin.*)" "canary-config-content"
assert_not_contains "no payload carries secret content" "$(cat "$CASE"/ssh-stdin.*)" "canary-secret-content"
assert_not_contains "no payload carries the token" "$(cat "$CASE"/ssh-stdin.*)" "canary-env-token"
assert_not_contains "nothing of the host's config reaches the output" "$OUT" "remote-config-content"

# the payload, run for real against the throwaway root
assert_eq "the files are moved into place: compose.yaml" "new compose.yaml of v0.4.0" "$(cat "$REMOTE_ROOT/compose.yaml")"
assert_eq "the files are moved into place: config.example.yaml" "new config.example.yaml of v0.4.0" "$(cat "$REMOTE_ROOT/config.example.yaml")"
assert_contains "the files are moved into place: deploy.sh" "$(cat "$REMOTE_ROOT/deploy.sh")" "stub deploy.sh"
assert_eq "deploy.sh is executable" "755" "$(stat -c %a "$REMOTE_ROOT/deploy.sh" 2>/dev/null || stat -f %Lp "$REMOTE_ROOT/deploy.sh")"
assert_eq "config.yaml is byte-identical" "" "$(cmp "$CASE/config.yaml.orig" "$REMOTE_ROOT/config.yaml" 2>&1)"
assert_eq "the secrets are untouched" "remote-secret" "$(cat "$REMOTE_ROOT/secrets/gh-token")"
assert_eq "the previous compose.yaml is kept" "old compose" "$(cat "$REMOTE_ROOT/compose.yaml.previous")"
assert_contains "the previous deploy.sh is kept" "$(cat "$REMOTE_ROOT/deploy.sh.previous")" "echo old deploy"
assert_eq "no temporary directory is left behind" "0" "$(find "$REMOTE_ROOT" -maxdepth 1 -name '.release.*' | wc -l | tr -d ' ')"

new_case v0.3.7
HC_DEPLOY_HOST=otherbox run_rel "" 1.0.0
assert_contains "HC_DEPLOY_HOST overrides the host" "$(cat "$STUB_LOG")" "ssh otherbox bash -s -- v1.0.0"
assert_not_contains "HC_MODULES unset: no module is passed" "$(cat "$STUB_LOG")" "v1.0.0 hue-service"

new_case v0.3.7
HC_MODULES="hue-service sonos-service" run_rel "" 1.0.0
assert_contains "HC_MODULES is passed through when set" "$(cat "$STUB_LOG")" "ssh dockermacmini bash -s -- v1.0.0 hue-service sonos-service"
assert_contains "HC_MODULES reaches deploy.sh on the host" "$OUT" "modules=hue-service sonos-service"
assert_not_contains "only the named packages are checked" "$(cat "$STUB_LOG")" "home-control-deck-adapter/manifests"
assert_not_contains "only the named modules are probed" "$OUT" "deck-adapter (port"

new_case v0.3.7
STUB_DEPLOY_RC=3 run_rel "2\n"
assert_eq "the deploy's exit status is the script's" "3" "$RC"
assert_eq "the tag stays after a failed deploy" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_contains "a failed deploy says how to re-run only the rest" "$OUT" "scripts/release.sh --redeploy v0.4.0"
assert_contains "a failed deploy says the tag stays" "$OUT" "tag v0.4.0 stays"
assert_contains "a failed notification is sent" "$(cat "$STUB_LOG")" "FAILED (exit 3)"
assert_contains "a failed deploy says where the previous files are" "$OUT" "compose.yaml.previous"
assert_contains "a failed deploy says how to put them back" "$OUT" "mv compose.yaml.previous compose.yaml && mv deploy.sh.previous deploy.sh"
assert_eq "the previous compose.yaml is there to restore" "old compose" "$(cat "$REMOTE_ROOT/compose.yaml.previous")"
assert_contains "the Mac side reports a deploy.sh failure" "$OUT" "deploy.sh on dockermacmini failed with exit status 3"

new_case v0.3.7
STUB_SSH_RC=255 run_rel "2\n"
assert_eq "an ssh failure is propagated" "255" "$RC"
assert_contains "an ssh failure points at Tailscale" "$OUT" "is Tailscale up"

new_case v0.3.7
STUB_REMOTE_ROOT="$CASE/not-there" run_rel "2\n"
assert_eq "a missing /opt/home-control gives 90" "90" "$RC"
assert_contains "the host says it is the owner's setup" "$OUT" "is missing or not writable by this user"
assert_contains "the Mac side reports the setup case" "$OUT" "one-time setup, docs/SETUP.md. Nothing was changed"
assert_eq "nothing was created at the missing root" "no" "$([ -e "$CASE/not-there" ] && echo yes || echo no)"

new_case v0.3.7
chmod 0555 "$REMOTE_ROOT"
run_rel "2\n"
chmod 0755 "$REMOTE_ROOT"
if [ "$(id -u)" -ne 0 ]; then
    assert_eq "a root that is not writable gives 90" "90" "$RC"
else
    ok "a root that is not writable gives 90 (skipped as root)"
fi

new_case v0.3.7
STUB_FETCH_FAIL_N=2 run_rel "2\n"
assert_eq "a failed fetch gives 91" "91" "$RC"
assert_contains "the host says nothing was replaced" "$OUT" "nothing was replaced"
assert_contains "the Mac side reports the fetch case" "$OUT" "could not fetch the files of v0.4.0"
assert_eq "a failed second fetch leaves compose.yaml alone" "old compose" "$(cat "$REMOTE_ROOT/compose.yaml")"
assert_contains "a failed second fetch leaves deploy.sh alone" "$(cat "$REMOTE_ROOT/deploy.sh")" "echo old deploy"
assert_eq "a failed fetch adds no config.example.yaml" "no" "$([ -e "$REMOTE_ROOT/config.example.yaml" ] && echo yes || echo no)"
assert_eq "a failed fetch keeps no .previous" "no" "$([ -e "$REMOTE_ROOT/compose.yaml.previous" ] && echo yes || echo no)"
assert_eq "a failed fetch leaves no temporary directory" "0" "$(find "$REMOTE_ROOT" -maxdepth 1 -name '.release.*' | wc -l | tr -d ' ')"
assert_eq "a failed fetch leaves config.yaml alone" "" "$(cmp "$CASE/config.yaml.orig" "$REMOTE_ROOT/config.yaml" 2>&1)"
assert_eq "the tag stays after a failed fetch" "v0.3.7 v0.4.0" "$(origin_tags)"

new_case v0.3.7
STUB_HEALTH_FAIL=1 run_rel "2\n"
assert_eq "a service not answering after a good deploy fails the release" "1" "$RC"
assert_contains "the service that is down is named" "$OUT" "NOT answering"

new_case v0.3.7
cat > "$CASE/tag-run-view.json" <<'JSON'
{"url":"https://example.test/run/777","jobs":[
 {"name":"Publish — sonos-service","conclusion":"success"},
 {"name":"Publish — hue-service","conclusion":"failure"},
 {"name":"Publish — deck-adapter","conclusion":"success"},
 {"name":"Publish — admin-app","conclusion":"success"},
 {"name":"Publish — music-service","conclusion":"success"}]}
JSON
run_rel "2\n"
assert_eq "a failed Publish job stops the release" "1" "$RC"
assert_contains "a failed Publish job names the run" "$OUT" "4 of 5 Publish jobs succeeded"
assert_eq "no GitHub Release for a failed publish" "0" "$(log_count 'release create')"
assert_eq "no ssh for a failed publish" "0" "$(log_count 'ssh ')"
assert_eq "the tag stays after a failed publish" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_contains "a failed publish says how to carry on" "$OUT" "Re-run its failed jobs on GitHub"
assert_contains "a failed publish names the command" "$OUT" "scripts/release.sh --redeploy v0.4.0"

new_case v0.3.7
STUB_TAG_WATCH_RC=1 run_rel "2\n"
assert_eq "a failed tag run stops the release" "1" "$RC"
assert_contains "a failed tag run gives its URL" "$OUT" "https://example.test/run/777"
assert_eq "no GitHub Release for a failed tag run" "0" "$(log_count 'release create')"

new_case v0.3.7
STUB_RELEASE_RC=1 run_rel "2\n"
assert_eq "a failed GitHub Release stops before the deploy" "1" "$RC"
assert_eq "no ssh after a failed GitHub Release" "0" "$(log_count 'ssh ')"
assert_contains "a failed GitHub Release says what it is" "$OUT" "GitHub Release is not made"

# the deploy lock, and a failed preparation step, against the real host-side script
echo "-- the host lock and failed steps"
new_case v0.3.7
run_rel "2\n"
assert_contains "deploy.sh is told the lock is inherited" "$OUT" "lockfd=9"
assert_contains "the lock is held while deploy.sh runs" "$OUT" "lock=held"

new_case v0.3.7
hold_lock "$REMOTE_ROOT/deploy.lock"
run_rel "2\n"
release_lock
assert_eq "a busy lock gives 93" "93" "$RC"
assert_contains "a busy lock is named" "$OUT" "another deploy is running"
assert_contains "the Mac side says nothing was changed" "$OUT" "another deploy is running on dockermacmini (exit 93)"
assert_eq "a busy lock leaves compose.yaml byte-identical" "old compose" "$(cat "$REMOTE_ROOT/compose.yaml")"
assert_contains "a busy lock leaves deploy.sh byte-identical" "$(cat "$REMOTE_ROOT/deploy.sh")" "echo old deploy"
assert_eq "a busy lock adds no config.example.yaml" "no" "$([ -e "$REMOTE_ROOT/config.example.yaml" ] && echo yes || echo no)"
assert_eq "a busy lock makes no .previous" "no" "$([ -e "$REMOTE_ROOT/compose.yaml.previous" ] && echo yes || echo no)"
assert_eq "a busy lock fetches nothing" "0" "$(log_count 'raw.githubusercontent.com')"
assert_not_contains "a busy lock never runs deploy.sh" "$OUT" "stub deploy.sh"

# prepared_failure COMMAND:FILE DESCRIPTION: that step fails; deploy.sh must not run
prepared_failure() {
    new_case v0.3.7
    STUB_FAIL_CMD="$1" run_rel "2\n"
    assert_eq "$2: exit status 94" "94" "$RC"
    assert_contains "$2: says it was an injected failure" "$OUT" "injected failure"
    assert_not_contains "$2: deploy.sh was not run" "$OUT" "stub deploy.sh"
    assert_contains "$2: the Mac side reports the step" "$OUT" "could not prepare the new files (exit 94)"
}
prepared_failure "chmod:deploy.sh" "a failed chmod"
assert_contains "a failed chmod: says nothing was replaced" "$OUT" "nothing was replaced"
assert_eq "a failed chmod: compose.yaml is the old one" "old compose" "$(cat "$REMOTE_ROOT/compose.yaml")"
prepared_failure "cp:compose.yaml" "a failed backup"
assert_contains "a failed backup: says nothing was replaced" "$OUT" "nothing was replaced, deploy.sh was not run"
assert_eq "a failed backup: compose.yaml is the old one" "old compose" "$(cat "$REMOTE_ROOT/compose.yaml")"
assert_contains "a failed backup: deploy.sh is the old one" "$(cat "$REMOTE_ROOT/deploy.sh")" "echo old deploy"
prepared_failure "mv:compose.yaml" "a failed compose.yaml move"
assert_contains "a failed compose.yaml move: says nothing was replaced" "$OUT" "could not replace compose.yaml: nothing was replaced"
assert_eq "a failed compose.yaml move: compose.yaml is the old one" "old compose" "$(cat "$REMOTE_ROOT/compose.yaml")"
assert_contains "a failed compose.yaml move: deploy.sh is the old one" "$(cat "$REMOTE_ROOT/deploy.sh")" "echo old deploy"
prepared_failure "mv:deploy.sh" "a failed deploy.sh move"
assert_contains "a failed deploy.sh move: says compose.yaml is the new one" "$OUT" "compose.yaml IS the new one"
assert_eq "a failed deploy.sh move: compose.yaml is the new one" "new compose.yaml of v0.4.0" "$(cat "$REMOTE_ROOT/compose.yaml")"
assert_eq "a failed deploy.sh move: the old compose.yaml is kept" "old compose" "$(cat "$REMOTE_ROOT/compose.yaml.previous")"
prepared_failure "mv:config.example.yaml" "a failed config.example.yaml move"
assert_contains "a failed config.example.yaml move: says what is new" "$OUT" "compose.yaml and deploy.sh ARE the new ones"
assert_eq "a failed move leaves config.yaml alone" "" "$(cmp "$CASE/config.yaml.orig" "$REMOTE_ROOT/config.yaml" 2>&1)"
assert_eq "a failed move leaves no temporary directory" "0" "$(find "$REMOTE_ROOT" -maxdepth 1 -name '.release.*' | wc -l | tr -d ' ')"
assert_eq "a failed step does not release the lock early: it is free after exit" "free" "$(flock -n "$REMOTE_ROOT/deploy.lock" true && echo free || echo held)"

# the release notes, with set -e on, from the functions in the script itself
echo "-- release notes"
NOTES_FUNCTIONS="$WORK/notes-functions.sh"
sed -n '/^entry_lines() {/,/^}/p; /^render_notes() {/,/^}/p' "$SCRIPT" > "$NOTES_FUNCTIONS"
cat > "$WORK/notes-run.sh" <<'RUNNER'
set -euo pipefail
die() { echo "$*" >&2; exit 1; }
# shellcheck source=/dev/null
. "$1"
lines=$(entry_lines HEAD "$2")
render_notes "$lines"
echo "notes-done"
RUNNER
notes_for() { # REPO PREV: the notes of HEAD since PREV (none when empty), run as a script with errexit and pipefail on
    ( cd "$1" && "$BASH" "$WORK/notes-run.sh" "$NOTES_FUNCTIONS" "$2" )
}
REPO_ROOT="$(cd "$HERE/../.." && pwd)"
OUT=$(notes_for "$REPO_ROOT" "" 2>&1)
RC=$?
assert_eq "the repository's own changelog.d with no previous tag: exit 0" "0" "$RC"
assert_contains "the repository's own changelog.d: it finished" "$OUT" "notes-done"
assert_contains "the repository's own changelog.d: Added is there" "$OUT" "### Added"
assert_contains "the repository's own changelog.d: Ops has its own heading" "$OUT" "### Ops"
assert_contains "the repository's own changelog.d: Tests has its own heading" "$OUT" "### Tests"
assert_contains "the repository's own changelog.d: CI has its own heading" "$OUT" "### CI"
assert_contains "the repository's own changelog.d: a heading with no category is under Other" "$OUT" "### Other"

new_case
commit "$CLONE" n1 Added "Alpha"
commit "$CLONE" n2 Fixed "Beta"
commit "$CLONE" n3 CI "Gamma"
commit "$CLONE" n4 Docs "Delta"
commit "$CLONE" n5 Tests "Epsilon"
mkdir -p "$CLONE/changelog.d"
printf '### Plain heading without a category\n\nBody.\n' > "$CLONE/changelog.d/20261299-plain.md"
git -C "$CLONE" add -A
git -C "$CLONE" commit -q -m plain
OUT=$(notes_for "$CLONE" "" 2>&1)
RC=$?
assert_eq "a mixed fixture ending in a non-Added category: exit 0" "0" "$RC"
assert_contains "a mixed fixture: finished" "$OUT" "notes-done"
assert_eq "a mixed fixture: the headings are in the order known, then appearance" "### Added ### Fixed ### Docs ### CI ### Tests ### Other" "$(grep '^### ' <<< "$OUT" | tr '\n' ' ' | sed 's/ $//')"
assert_contains "a mixed fixture: an entry is listed under its heading" "$OUT" "- Gamma"
assert_contains "a mixed fixture: a heading with no category is Other" "$OUT" "- Plain heading without a category"
git -C "$CLONE" tag -a vprev -m x HEAD
commit "$CLONE" n6 Tests "Zeta"
OUT=$(notes_for "$CLONE" "vprev" 2>&1)
RC=$?
assert_eq "since a tag, with a last entry that is not Added: exit 0" "0" "$RC"
assert_eq "since a tag: only the new entry" "### Tests  - Zeta notes-done" "$(tr '\n' ' ' <<< "$OUT" | sed 's/ $//')"

# --- --no-deploy and --redeploy ---------------------------------------------

echo "-- --no-deploy and --redeploy"
new_case v0.3.7
run_rel "2\n" --no-deploy
assert_eq "--no-deploy: exit status 0" "0" "$RC"
assert_eq "--no-deploy: the tag is pushed" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_eq "--no-deploy: the release is created" "1" "$(log_count 'release create')"
assert_eq "--no-deploy: the packages are checked" "5" "$(log_count '/manifests/v0.4.0')"
assert_eq "--no-deploy: ssh is never called" "0" "$(log_count 'ssh ')"
assert_contains "--no-deploy: says how to deploy later" "$OUT" "--redeploy v0.4.0"

new_case v0.3.7
git -C "$CLONE" checkout -q -b feature
echo dirty > "$CLONE/untracked.txt"
run_rel "" --redeploy v0.3.7
assert_eq "--redeploy: needs neither main nor a clean tree" "0" "$RC"
assert_eq "--redeploy: makes no tag" "v0.3.7" "$(origin_tags)"
assert_eq "--redeploy: skips the Image check before tagging" "0" "$(log_count '--commit')"
assert_eq "--redeploy: makes the Release when there is none" "1" "$(log_count 'release create v0.3.7')"
assert_contains "--redeploy: deploys the tag" "$(cat "$STUB_LOG")" "ssh dockermacmini bash -s -- v0.3.7"
assert_eq "--redeploy: checks the packages" "5" "$(log_count '/manifests/v0.3.7')"
assert_contains "--redeploy: the notes cover the entries since the tag before it" "$(cat "$CASE/release-notes.md")" "First thing"

new_case v0.3.7
run_rel "" --redeploy v0.3.7 --no-deploy
assert_eq "--redeploy --no-deploy: exit status 0" "0" "$RC"
assert_eq "--redeploy --no-deploy: makes no tag" "v0.3.7" "$(origin_tags)"
assert_eq "--redeploy --no-deploy: makes the Release when there is none" "1" "$(log_count 'release create v0.3.7')"
assert_eq "--redeploy --no-deploy: checks the packages" "5" "$(log_count '/manifests/v0.3.7')"
assert_eq "--redeploy --no-deploy: ssh is never called" "0" "$(log_count 'ssh ')"
assert_contains "--redeploy --no-deploy: says how to deploy later" "$OUT" "scripts/release.sh --redeploy v0.3.7"

new_case v0.3.7
STUB_RELEASE_EXISTS=1 run_rel "" --redeploy v0.3.7
assert_eq "--redeploy: a Release that exists is not recreated" "0" "$(log_count 'release create')"
assert_contains "--redeploy: says the Release exists" "$OUT" "already exists: leaving it as it is"
assert_eq "--redeploy: still deploys" "0" "$RC"

new_case v0.3.7
run_rel "" --redeploy v0.5.0
assert_eq "--redeploy: a tag that does not exist is refused" "1" "$RC"
assert_contains "--redeploy: says the tag is missing" "$OUT" "exists neither here nor on origin"
assert_eq "--redeploy: no ssh for a missing tag" "0" "$(log_count 'ssh ')"
run_rel "" --redeploy 'v0.3.7;ls'
assert_eq "--redeploy: a hostile tag is refused" "1" "$RC"

new_case v0.3.7
STUB_DEPLOY_RC=4 run_rel "" --redeploy v0.3.7
assert_eq "--redeploy: the deploy's exit status is the script's" "4" "$RC"

# a tag from before an app: its compose.yaml has no such service
# legacy_case APP...: v0.3.8 is a tag whose compose.yaml has those services alone, and its Image run published those;
# the host runs all five.
legacy_case() {
    new_case v0.3.7
    local app sep="" jobs='{"name":"Detect docs-only change","conclusion":"success"}'
    printf 'services:\n' > "$CLONE/compose.yaml"
    for app in "$@"; do
        printf '  %s:\n    image: x\n' "$app" >> "$CLONE/compose.yaml"
        jobs="$jobs,{\"name\":\"Publish — $app\",\"conclusion\":\"success\"}"
    done
    git -C "$CLONE" add compose.yaml
    git -C "$CLONE" commit -q -m "legacy compose"
    git -C "$CLONE" tag -a v0.3.8 -m v0.3.8
    git -C "$CLONE" push -q origin main --tags
    printf 'services:\n' > "$REMOTE_ROOT/compose.yaml"
    local images="" versions="" previous=""
    for app in sonos-service hue-service deck-adapter admin-app music-service; do
        printf '  %s:\n    image: y\n' "$app" >> "$REMOTE_ROOT/compose.yaml"
        images="$images$sep\"$app\":\"$app@sha256:2\""
        versions="$versions$sep\"$app\":\"v0.3.9\""
        previous="$previous$sep\"$app\":\"$app@sha256:1\""
        sep=","
    done
    printf '{"current":{"version":"v0.3.9","images":{%s},"versions":{%s}},"previous":{"images":{%s},"versions":{%s}}}\n' \
        "$images" "$versions" "$previous" "$versions" > "$REMOTE_ROOT/release.json"
    printf '{"url":"https://example.test/run/777","jobs":[%s]}\n' "$jobs" > "$CASE/tag-run-view.json"
}

# apps_of PATH: the apps release.json names under PATH, sorted.
apps_of() { jq -r "$1 | keys | join(\" \")" "$REMOTE_ROOT/release.json"; }

BEFORE_MUSIC=(sonos-service hue-service deck-adapter admin-app)
BEFORE_ADMIN=(sonos-service hue-service deck-adapter)

echo "-- redeploying a tag from before music-service"
legacy_case "${BEFORE_MUSIC[@]}"
run_rel "" --redeploy v0.3.8
assert_eq "before music: exit status 0" "0" "$RC"
assert_contains "before music: says what the tag lacks" "$OUT" "v0.3.8 has no music-service in its compose.yaml"
assert_contains "before music: the host says what it removes" "$OUT" "v0.3.8 has no music-service: stopping and removing"
assert_eq "before music: one removal, of music-service alone" "1" "$(log_count 'rm -sf')"
assert_contains "before music: against the current compose file" "$(cat "$STUB_LOG")" "compose --project-directory $REMOTE_ROOT -f compose.yaml rm -sf music-service"
assert_contains "before music: only the other four apps are passed" "$(cat "$STUB_LOG")" "ssh dockermacmini bash -s -- v0.3.8 --drop=music-service sonos-service hue-service deck-adapter admin-app"
assert_eq "before music: music-service is out of release.json" "false" "$(jq '[.. | objects | has("music-service")] | any' "$REMOTE_ROOT/release.json")"
for path in .current.images .current.versions .previous.images .previous.versions; do
    assert_eq "before music: the other four stay in $path" "admin-app deck-adapter hue-service sonos-service" "$(apps_of "$path")"
done
assert_eq "before music: the old release.json is kept" "true" "$(jq '.current.images | has("music-service")' "$REMOTE_ROOT/release.json.previous")"
assert_contains "before music: the old tag's deploy.sh is run with four apps" "$OUT" "modules=sonos-service hue-service deck-adapter admin-app"
assert_eq "before music: four packages are checked" "4" "$(log_count '/manifests/v0.3.8')"
assert_eq "before music: music-service's port is not probed" "0" "$(log_count ':8785/')"
assert_contains "before music: four Publish jobs are enough" "$OUT" "all 4 Publish jobs succeeded"

# The old deploy.sh failing is what makes it roll back: it must find nothing in release.json that it does not know.
legacy_case "${BEFORE_MUSIC[@]}"
STUB_DEPLOY_RC=1 run_rel "" --redeploy v0.3.8
assert_eq "before music: a failing old deploy.sh gives its status" "1" "$RC"
assert_eq "before music: what it would roll back to names no newer app" "admin-app deck-adapter hue-service sonos-service" "$(apps_of .current.images)"

echo "-- redeploying a tag from before admin-app (and so before music-service too)"
legacy_case "${BEFORE_ADMIN[@]}"
run_rel "" --redeploy v0.3.8
assert_eq "before admin: exit status 0" "0" "$RC"
assert_contains "before admin: says what the tag lacks" "$OUT" "v0.3.8 has no admin-app music-service in its compose.yaml"
assert_eq "before admin: one removal" "1" "$(log_count 'rm -sf')"
assert_contains "before admin: both containers are removed" "$(cat "$STUB_LOG")" "-f compose.yaml rm -sf admin-app music-service"
assert_contains "before admin: only the other three apps are passed" "$(cat "$STUB_LOG")" "ssh dockermacmini bash -s -- v0.3.8 --drop=admin-app --drop=music-service sonos-service hue-service deck-adapter"
for path in .current.images .current.versions .previous.images .previous.versions; do
    assert_eq "before admin: the other three stay in $path" "deck-adapter hue-service sonos-service" "$(apps_of "$path")"
done
assert_eq "before admin: the old release.json is kept" "true" "$(jq '.current.images | has("admin-app")' "$REMOTE_ROOT/release.json.previous")"
assert_contains "before admin: the old tag's deploy.sh is run with three apps" "$OUT" "modules=sonos-service hue-service deck-adapter"
assert_eq "before admin: three packages are checked" "3" "$(log_count '/manifests/v0.3.8')"
assert_eq "before admin: admin-app's port is not probed" "0" "$(log_count ':8784/')"
assert_eq "before admin: music-service's port is not probed" "0" "$(log_count ':8785/')"
assert_contains "before admin: three Publish jobs are enough" "$OUT" "all 3 Publish jobs succeeded"

legacy_case "${BEFORE_ADMIN[@]}"
STUB_DOCKER_RC=1 run_rel "" --redeploy v0.3.8
assert_eq "a failed removal stops the deploy" "94" "$RC"
assert_contains "a failed removal says nothing was replaced" "$OUT" "could not stop and remove the containers of admin-app music-service"
assert_eq "a failed removal: compose.yaml is untouched" "true" "$(grep -q 'admin-app:' "$REMOTE_ROOT/compose.yaml" && echo true || echo false)"
assert_eq "a failed removal: release.json is untouched" "true" "$(jq '.current.images | has("admin-app")' "$REMOTE_ROOT/release.json")"
assert_not_contains "a failed removal: deploy.sh is not run" "$OUT" "stub deploy.sh"

legacy_case "${BEFORE_ADMIN[@]}"
printf 'services:\n  hue-service:\n' > "$REMOTE_ROOT/compose.yaml"
run_rel "" --redeploy v0.3.8
assert_eq "a host that never had the services needs no docker call" "0" "$(log_count 'rm -sf')"
assert_eq "and still deploys" "0" "$RC"

legacy_case "${BEFORE_MUSIC[@]}"
HC_MODULES="hue-service music-service" run_rel "" --redeploy v0.3.8
assert_contains "an app the tag lacks is taken out of HC_MODULES" "$(cat "$STUB_LOG")" "v0.3.8 --drop=music-service hue-service"

legacy_case "${BEFORE_ADMIN[@]}"
HC_MODULES="admin-app music-service" run_rel "" --redeploy v0.3.8
assert_eq "HC_MODULES with only apps the tag lacks is refused" "1" "$RC"
assert_contains "it says why" "$OUT" "HC_MODULES names only apps that v0.3.8 does not have (admin-app music-service). Nothing was done"
assert_eq "nothing reaches the host" "0" "$(log_count 'ssh ')"
assert_eq "no Release is made" "0" "$(log_count 'release create')"

# a tag that has every app drops nothing
new_case v0.3.7
printf 'services:\n' > "$CLONE/compose.yaml"
for app in sonos-service hue-service deck-adapter admin-app music-service; do printf '  %s:\n' "$app" >> "$CLONE/compose.yaml"; done
git -C "$CLONE" add compose.yaml
git -C "$CLONE" commit -q -m "current compose"
git -C "$CLONE" tag -a v0.3.8 -m v0.3.8
git -C "$CLONE" push -q origin main --tags
run_rel "" --redeploy v0.3.8
assert_eq "a current tag deploys" "0" "$RC"
assert_not_contains "a current tag drops nothing" "$(cat "$STUB_LOG")" "--drop"
assert_eq "a current tag removes no container" "0" "$(log_count 'rm -sf')"

# a tag run that failed, then the resume
new_case v0.3.7
STUB_TAG_WATCH_RC=1 run_rel "2\n"
assert_eq "resume: the first run stops at the failed tag run" "1" "$RC"
assert_contains "resume: names the command" "$OUT" "scripts/release.sh --redeploy v0.4.0"
run_rel "" --redeploy v0.4.0
assert_eq "resume: finishes after the tag run is fixed" "0" "$RC"
assert_eq "resume: the Release is created now" "1" "$(log_count 'release create v0.4.0')"
assert_eq "resume: the tag was not made again" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_contains "resume: deploys" "$OUT" "stub deploy.sh v0.4.0"

# a tag push that failed: origin refuses tags until the hook's flag file is removed
new_case v0.3.7
cat > "$ORIGIN/hooks/pre-receive" <<'HOOK'
#!/bin/bash
while read -r old new ref; do
    if [[ "$ref" == refs/tags/* ]] && [ -e "$STUB_DIR/reject-tags" ]; then exit 1; fi
done
HOOK
chmod +x "$ORIGIN/hooks/pre-receive"
: > "$CASE/reject-tags"
run_rel "2\n"
assert_eq "resume: a failed push stops the release" "1" "$RC"
assert_eq "resume: the tag is only local" "v0.3.7" "$(origin_tags)"
assert_eq "resume: the local tag exists" "v0.3.7 v0.4.0" "$(git -C "$CLONE" tag -l | sort | tr '\n' ' ' | sed 's/ $//')"
assert_contains "resume: says it is only a local tag" "$OUT" "only a local tag so far"
assert_eq "resume: no release for an unpushed tag" "0" "$(log_count 'release create')"
rm "$CASE/reject-tags"
run_rel "" --redeploy v0.4.0
assert_eq "resume: pushes the tag and carries on" "0" "$RC"
assert_eq "resume: the tag is on origin now" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_eq "resume: the Release is created" "1" "$(log_count 'release create v0.4.0')"
assert_contains "resume: says it pushed" "$OUT" "pushing that tag"

# a local-only tag on a commit origin/main lacks is not pushed
new_case v0.3.7
commit "$CLONE" unpushed
git -C "$CLONE" tag -a v0.4.0 -m x
run_rel "" --redeploy v0.4.0
assert_eq "resume: a tag off origin/main is refused" "1" "$RC"
assert_contains "resume: says why" "$OUT" "not on origin/main"
assert_eq "resume: the tag was not pushed" "v0.3.7" "$(origin_tags)"

# --- the music folder ---------------------------------------------------------

echo "-- the music folder, checked on the host before anything is replaced"
# folder_refused DESCRIPTION VERSION: the host stopped at the folder, with everything as it was.
folder_refused() {
    assert_eq "$1: exit status 94" "94" "$RC"
    assert_contains "$1: says what is missing" "$OUT" "$REMOTE_ROOT/music is missing or not a folder, and $2's music-service mounts it"
    assert_contains "$1: says nothing was replaced" "$OUT" "nothing was replaced, deploy.sh was not run"
    assert_contains "$1: gives the mkdir" "$OUT" "mkdir -m 0755 $REMOTE_ROOT/music"
    assert_contains "$1: gives the redeploy" "$OUT" "scripts/release.sh --redeploy $2"
    assert_eq "$1: compose.yaml is the old one" "old compose" "$(cat "$REMOTE_ROOT/compose.yaml")"
    assert_contains "$1: deploy.sh is the old one" "$(cat "$REMOTE_ROOT/deploy.sh")" "echo old deploy"
    assert_file_missing "$1: no config.example.yaml" "$REMOTE_ROOT/config.example.yaml"
    assert_file_missing "$1: no .previous" "$REMOTE_ROOT/compose.yaml.previous"
    assert_not_contains "$1: deploy.sh is not run" "$OUT" "stub deploy.sh"
    assert_eq "$1: no temporary directory is left" "" "$(find "$REMOTE_ROOT" -name '.release.*')"
}
# music_case: a release whose fetched compose.yaml has music-service.
music_case() {
    new_case v0.3.7
    export STUB_FETCHED_APPS="sonos-service hue-service deck-adapter admin-app music-service"
}

music_case
run_rel "2\n"
folder_refused "no folder" v0.4.0
rm -rf "$REMOTE_ROOT/music"
mkdir "$REMOTE_ROOT/music"
run_rel "" --redeploy v0.4.0
assert_eq "once the folder is made, the redeploy succeeds" "0" "$RC"
assert_contains "and deploys" "$OUT" "stub deploy.sh v0.4.0"

music_case
echo "entries: {}" > "$REMOTE_ROOT/music"
run_rel "2\n"
folder_refused "a file, not a folder" v0.4.0

music_case
HC_MODULES="hue-service music-service" run_rel "2\n"
folder_refused "HC_MODULES names music-service" v0.4.0

music_case
HC_MODULES="hue-service sonos-service" run_rel "2\n"
assert_eq "HC_MODULES leaves music-service out: no folder is needed" "0" "$RC"
assert_contains "HC_MODULES leaves it out: deploys" "$OUT" "stub deploy.sh v0.4.0"

new_case v0.3.7
export STUB_FETCHED_APPS="sonos-service hue-service deck-adapter admin-app"
run_rel "2\n"
assert_eq "a tag without music-service needs no folder" "0" "$RC"
assert_contains "a tag without it: deploys" "$OUT" "stub deploy.sh v0.4.0"

# Before the first removal too: a tag that lacks one app and has music-service removes nothing without the folder.
legacy_case sonos-service hue-service deck-adapter music-service
export STUB_FETCHED_APPS="sonos-service hue-service deck-adapter music-service"
cp "$REMOTE_ROOT/release.json" "$CASE/release.before"
cp "$REMOTE_ROOT/compose.yaml" "$CASE/compose.before"
run_rel "" --redeploy v0.3.8
assert_eq "no folder, with an app to drop: exit status 94" "94" "$RC"
assert_eq "no folder, with an app to drop: nothing is removed" "0" "$(log_count 'rm -sf')"
assert_eq "no folder, with an app to drop: release.json is as it was" "$(cat "$CASE/release.before")" "$(cat "$REMOTE_ROOT/release.json")"
assert_eq "no folder, with an app to drop: compose.yaml is as it was" "$(cat "$CASE/compose.before")" "$(cat "$REMOTE_ROOT/compose.yaml")"
unset STUB_FETCHED_APPS

# --- private packages -------------------------------------------------------

echo "-- the packages check"
new_case v0.3.7
STUB_PRIVATE="hue-service deck-adapter" STUB_PRIVATE_FAILS=1 run_rel "2\n\n" --no-deploy
assert_eq "private package: the script waits and then goes on" "0" "$RC"
assert_contains "private package: names the package" "$OUT" "ghcr.io/gregochr/home-control-hue-service:v0.4.0"
assert_contains "private package: names the other package" "$OUT" "ghcr.io/gregochr/home-control-deck-adapter:v0.4.0"
assert_not_contains "private package: leaves the public one out" "$OUT" "home-control-sonos-service:v0.4.0"
assert_contains "private package: says where to make it public" "$OUT" "Change visibility, Public"
assert_contains "private package: re-checks and finds them public" "$OUT" "every image is public"
assert_eq "private package: the re-check looked again" "10" "$(log_count '/manifests/v0.4.0')"
assert_file_lacks "private package: every request was anonymous" "$STUB_LOG" "ANON_VIOLATION"

new_case v0.3.7
STUB_PRIVATE="hue-service" STUB_PRIVATE_FAILS=1 STUB_PRIVATE_CODE=403 run_rel "2\n\n" --no-deploy
assert_eq "403 is private too: the script waits and goes on" "0" "$RC"
assert_contains "403 is private too: names the package" "$OUT" "home-control-hue-service:v0.4.0"

new_case v0.3.7
STUB_PRIVATE="hue-service" STUB_PRIVATE_FAILS=9 run_rel "2\nq\n"
assert_eq "private package: q stops" "1" "$RC"
assert_eq "private package: no ssh after q" "0" "$(log_count 'ssh ')"
assert_contains "private package: q says how to carry on" "$OUT" "--redeploy v0.4.0"
assert_contains "private package: the stage hint" "$OUT" "images are not all public"

new_case v0.3.7
STUB_PRIVATE="hue-service" STUB_PRIVATE_FAILS=9 run_rel "" 1.0.0 --yes
assert_eq "private package: --yes never waits" "1" "$RC"
assert_eq "private package: --yes does not deploy" "0" "$(log_count 'ssh ')"
assert_not_contains "private package: --yes does not ask" "$OUT" "Press Enter"

new_case v0.3.7
STUB_GHCR_CODE="deck-adapter=404" run_rel "2\n"
assert_eq "404 is a hard failure" "1" "$RC"
assert_contains "404 names the module" "$OUT" "home-control-deck-adapter:v0.4.0 is not published (HTTP 404)"
assert_not_contains "404 is not waited on as private" "$OUT" "Press Enter"
assert_eq "404 does not deploy" "0" "$(log_count 'ssh ')"

new_case v0.3.7
STUB_GHCR_CODE="hue-service=500" run_rel "2\n"
assert_eq "an unexpected status is a hard failure" "1" "$RC"
assert_contains "an unexpected status says the code" "$OUT" "answered HTTP 500"
assert_not_contains "an unexpected status is not waited on" "$OUT" "Press Enter"

new_case v0.3.7
STUB_CURL_FAIL=manifest run_rel "2\n"
assert_eq "a curl error on the manifest is a hard failure" "1" "$RC"
assert_contains "a curl error says it is not about visibility" "$OUT" "says nothing about whether the package is public"
assert_not_contains "a curl error is never reported as private" "$OUT" "are private"
assert_not_contains "a curl error does not wait" "$OUT" "Press Enter"
assert_eq "a curl error does not deploy" "0" "$(log_count 'ssh ')"

new_case v0.3.7
STUB_CURL_FAIL=token run_rel "2\n"
assert_eq "a curl error on the token is a hard failure" "1" "$RC"
assert_contains "a token error says so" "$OUT" "could not reach ghcr.io for an anonymous pull token"
assert_not_contains "a token error is never reported as private" "$OUT" "are private"
assert_not_contains "a token error does not wait" "$OUT" "Press Enter"

# a private package may be refused at the token request itself
for code in 401 403; do
    new_case v0.3.7
    STUB_TOKEN_PRIVATE="hue-service" STUB_TOKEN_FAILS=1 STUB_TOKEN_CODE=$code run_rel "2\n\n" --no-deploy
    assert_eq "a token request refused with $code is private, then public after Enter: exit 0" "0" "$RC"
    assert_contains "a token request refused with $code names the package" "$OUT" "home-control-hue-service:v0.4.0"
    assert_contains "a token request refused with $code waits for Enter" "$OUT" "Press Enter"
    assert_contains "a token request refused with $code then finds it public" "$OUT" "every image is public"
    assert_eq "a token request refused with $code: the manifest of a refused package is not asked for: 4 then 5" "9" "$(grep -c 'manifests/v0.4.0' "$STUB_LOG" | tr -d ' ')"
done

new_case v0.3.7
STUB_TOKEN_PRIVATE="hue-service" STUB_TOKEN_FAILS=9 run_rel "2\nq\n"
assert_eq "a token refusal that never clears stops on q" "1" "$RC"
assert_contains "a token refusal is reported as private" "$OUT" "these packages are private"

new_case v0.3.7
STUB_TOKEN_PRIVATE="hue-service" STUB_TOKEN_FAILS=9 run_rel "" 1.0.0 --yes
assert_eq "a token refusal with --yes stops without waiting" "1" "$RC"
assert_not_contains "a token refusal with --yes does not ask" "$OUT" "Press Enter"

new_case v0.3.7
STUB_TOKEN_PRIVATE="deck-adapter" STUB_TOKEN_FAILS=9 STUB_TOKEN_CODE=404 run_rel "2\n"
assert_eq "a 404 on the token request is a hard failure" "1" "$RC"
assert_contains "a 404 on the token request names the module" "$OUT" "home-control-deck-adapter (HTTP 404 on the token request)"
assert_not_contains "a 404 on the token request is not waited on" "$OUT" "Press Enter"

new_case v0.3.7
STUB_TOKEN_PRIVATE="hue-service" STUB_TOKEN_FAILS=9 STUB_TOKEN_CODE=500 run_rel "2\n"
assert_eq "a 500 on the token request is a hard failure" "1" "$RC"
assert_contains "a 500 on the token request says the code" "$OUT" "answered HTTP 500 to the token request"
assert_not_contains "a 500 on the token request is never private" "$OUT" "are private"

for body in empty notoken notjson; do
    new_case v0.3.7
    STUB_TOKEN_BODY=$body run_rel "2\n"
    assert_eq "a 200 token answer ($body) is a hard failure" "1" "$RC"
    assert_not_contains "a 200 token answer ($body) is never private" "$OUT" "are private"
    assert_not_contains "a 200 token answer ($body) does not wait" "$OUT" "Press Enter"
    assert_eq "a 200 token answer ($body) deploys nothing" "0" "$(log_count 'ssh ')"
done
new_case v0.3.7
STUB_TOKEN_BODY=notjson run_rel "2\n"
assert_contains "an unparseable token answer says so" "$OUT" "was not JSON"
new_case v0.3.7
STUB_TOKEN_BODY=notoken run_rel "2\n"
assert_contains "a token answer without a token says so" "$OUT" "gave no token"

# --- the watch's files (docs/STEP-7.md section 4) ---------------------------

echo "-- the watch's files"
UNIT_SERVICE="home-control-watch@.service"
UNIT_TIMER="home-control-watch@.timer"

# watch_case FILE...: v0.3.8 is a tag holding those files, given by their path in the repository.
watch_case() {
    new_case v0.3.7
    local path
    for path in "$@"; do
        mkdir -p "$CLONE/$(dirname "$path")"
        echo "repository copy of $path" > "$CLONE/$path"
    done
    echo "tagged" >> "$CLONE/file.txt"
    git -C "$CLONE" add -A
    git -C "$CLONE" commit -q -m "tag with $*"
    git -C "$CLONE" tag -a v0.3.8 -m v0.3.8
    git -C "$CLONE" push -q origin main --tags
}

# old_watch_files: what an earlier release left on the host.
old_watch_files() {
    mkdir -p "$REMOTE_ROOT/systemd"
    echo "old watch" > "$REMOTE_ROOT/watch.sh"
    echo "old service" > "$REMOTE_ROOT/systemd/$UNIT_SERVICE"
    echo "old timer" > "$REMOTE_ROOT/systemd/$UNIT_TIMER"
}

ALL_WATCH=(scripts/watch.sh "scripts/systemd/$UNIT_SERVICE" "scripts/systemd/$UNIT_TIMER")
file_of() { cat "$REMOTE_ROOT/$1" 2>/dev/null || echo missing; }

# neither: an old tag redeploys and leaves the installed files as they are
watch_case
old_watch_files
run_rel "" --redeploy v0.3.8
assert_eq "a tag with none of the files: exit status 0" "0" "$RC"
assert_not_contains "a tag with none of the files: no file is asked for" "$(cat "$STUB_LOG")" "--file="
assert_eq "a tag with none of the files: only the three are fetched" "3" "$(log_count 'raw.githubusercontent.com')"
assert_eq "a tag with none of the files: watch.sh is left" "old watch" "$(file_of watch.sh)"
assert_eq "a tag with none of the files: the unit is left" "old timer" "$(file_of "systemd/$UNIT_TIMER")"
assert_eq "a tag with none of the files: no .previous" "missing" "$(file_of watch.sh.previous)"

# one
watch_case scripts/watch.sh
run_rel "" --redeploy v0.3.8
assert_eq "a tag with watch.sh only: exit status 0" "0" "$RC"
assert_contains "a tag with watch.sh only: it alone is asked for" "$(cat "$STUB_LOG")" "v0.3.8 --file=scripts/watch.sh"
assert_not_contains "a tag with watch.sh only: no unit is asked for" "$(cat "$STUB_LOG")" "--file=scripts/systemd"
assert_eq "a tag with watch.sh only: it is on the host" "new watch.sh of v0.3.8" "$(file_of watch.sh)"
assert_eq "a tag with watch.sh only: it is executable" "755" "$(stat -c %a "$REMOTE_ROOT/watch.sh" 2>/dev/null || stat -f %Lp "$REMOTE_ROOT/watch.sh")"
assert_eq "a tag with watch.sh only: no unit appears" "missing" "$(file_of "systemd/$UNIT_SERVICE")"
assert_contains "a tag with watch.sh only: fetched from the tag" "$(cat "$STUB_LOG")" "/v0.3.8/scripts/watch.sh"

# the lot
watch_case "${ALL_WATCH[@]}"
old_watch_files
run_rel "" --redeploy v0.3.8
assert_eq "a tag with all the files: exit status 0" "0" "$RC"
assert_eq "all: watch.sh is the new one" "new watch.sh of v0.3.8" "$(file_of watch.sh)"
assert_eq "all: the service unit is the new one" "new $UNIT_SERVICE of v0.3.8" "$(file_of "systemd/$UNIT_SERVICE")"
assert_eq "all: the timer is the new one" "new $UNIT_TIMER of v0.3.8" "$(file_of "systemd/$UNIT_TIMER")"
assert_eq "all: watch.sh.previous" "old watch" "$(file_of watch.sh.previous)"
assert_eq "all: the service's .previous" "old service" "$(file_of "systemd/$UNIT_SERVICE.previous")"
assert_eq "all: the timer's .previous" "old timer" "$(file_of "systemd/$UNIT_TIMER.previous")"
assert_eq "all: compose.yaml is replaced too" "new compose.yaml of v0.3.8" "$(file_of compose.yaml)"
assert_not_contains "all: the payload has no sudo" "$(cat "$CASE"/ssh-stdin.*)" "sudo"

watch_case "${ALL_WATCH[@]}"
run_rel "" --redeploy v0.3.8
assert_eq "a first install needs no earlier files: exit status 0" "0" "$RC"
assert_eq "a first install: the timer is there" "new $UNIT_TIMER of v0.3.8" "$(file_of "systemd/$UNIT_TIMER")"
assert_eq "a first install: no .previous" "missing" "$(file_of watch.sh.previous)"

# a new release, not a redeploy, decides the same way
new_case v0.3.7
mkdir -p "$CLONE/scripts"
echo "repository copy" > "$CLONE/scripts/watch.sh"
git -C "$CLONE" add -A
git -C "$CLONE" commit -q -m watch
git -C "$CLONE" push -q origin main
run_rel "2\n"
assert_contains "a new release asks for the files of its tag" "$(cat "$STUB_LOG")" "v0.4.0 --file=scripts/watch.sh"

# the tag decides, not the working tree
watch_case
mkdir -p "$CLONE/scripts"
echo "only here" > "$CLONE/scripts/watch.sh"
run_rel "" --redeploy v0.3.8
assert_not_contains "a file that is only in the working tree is not asked for" "$(cat "$STUB_LOG")" "--file="

# the download is all or nothing
for n in 4 5 6; do
    watch_case "${ALL_WATCH[@]}"
    old_watch_files
    STUB_FETCH_FAIL_N=$n run_rel "" --redeploy v0.3.8
    assert_eq "a failed fetch of file $n gives 91" "91" "$RC"
    assert_eq "a failed fetch of file $n: compose.yaml is the old one" "old compose" "$(file_of compose.yaml)"
    assert_eq "a failed fetch of file $n: watch.sh is the old one" "old watch" "$(file_of watch.sh)"
    assert_eq "a failed fetch of file $n: the timer is the old one" "old timer" "$(file_of "systemd/$UNIT_TIMER")"
done

# watch_failure COMMAND:FILE DESCRIPTION: that step fails; deploy.sh must not run
watch_failure() {
    watch_case "${ALL_WATCH[@]}"
    old_watch_files
    STUB_FAIL_CMD="$1" run_rel "" --redeploy v0.3.8
    assert_eq "$2: exit status 94" "94" "$RC"
    assert_contains "$2: it was the injected failure" "$OUT" "injected failure"
    assert_not_contains "$2: deploy.sh was not run" "$OUT" "stub deploy.sh"
}
watch_failure "chmod:watch.sh" "a failed chmod of watch.sh"
assert_contains "a failed chmod of watch.sh: deploy.sh is the old one" "$(file_of deploy.sh)" "echo old deploy"
assert_contains "a failed chmod of watch.sh: says nothing was replaced" "$OUT" "nothing was replaced"
assert_eq "a failed chmod of watch.sh: compose.yaml is the old one" "old compose" "$(file_of compose.yaml)"
watch_failure "cp:watch.sh" "a failed backup of watch.sh"
assert_contains "a failed backup of watch.sh: deploy.sh is the old one" "$(file_of deploy.sh)" "echo old deploy"
assert_contains "a failed backup of watch.sh: says nothing was replaced" "$OUT" "nothing was replaced"
assert_eq "a failed backup of watch.sh: the unit is the old one" "old service" "$(file_of "systemd/$UNIT_SERVICE")"
watch_failure "mv:watch.sh" "a failed move of watch.sh"
assert_contains "a failed move of watch.sh: deploy.sh is the old one" "$(file_of deploy.sh)" "echo old deploy"
assert_contains "a failed move of watch.sh says so" "$OUT" "could not replace watch.sh: nothing was replaced"
assert_eq "a failed move of watch.sh: watch.sh is the old one" "old watch" "$(file_of watch.sh)"
assert_eq "a failed move of watch.sh: compose.yaml is the old one" "old compose" "$(file_of compose.yaml)"
watch_failure "mv:$UNIT_SERVICE" "a failed move of the service unit"
assert_contains "a failed move of the service unit: deploy.sh is the old one" "$(file_of deploy.sh)" "echo old deploy"
assert_contains "a failed move of the service unit names what is new" "$OUT" "could not replace systemd/$UNIT_SERVICE: already the new ones: watch.sh. compose.yaml and deploy.sh are the old ones"
assert_eq "a failed move of the service unit: watch.sh is new" "new watch.sh of v0.3.8" "$(file_of watch.sh)"
assert_eq "a failed move of the service unit: the unit is old" "old service" "$(file_of "systemd/$UNIT_SERVICE")"
assert_eq "a failed move of the service unit: compose.yaml is old" "old compose" "$(file_of compose.yaml)"
watch_failure "mv:$UNIT_TIMER" "a failed move of the timer"
assert_contains "a failed move of the timer: deploy.sh is the old one" "$(file_of deploy.sh)" "echo old deploy"
assert_contains "a failed move of the timer names what is new" "$OUT" "already the new ones: watch.sh systemd/$UNIT_SERVICE."
assert_eq "a failed move of the timer: compose.yaml is old" "old compose" "$(file_of compose.yaml)"
watch_failure "mv:compose.yaml" "a failed compose.yaml move after the watch's files"
assert_contains "a failed compose.yaml move after the watch's files: deploy.sh is the old one" "$(file_of deploy.sh)" "echo old deploy"
assert_not_contains "it does not claim nothing was replaced" "$OUT" "nothing was replaced"
assert_contains "it names what is new" "$OUT" "Also already the new ones: watch.sh systemd/$UNIT_SERVICE systemd/$UNIT_TIMER."
assert_eq "watch.sh was moved before compose.yaml" "new watch.sh of v0.3.8" "$(file_of watch.sh)"
watch_failure "mv:deploy.sh" "a failed deploy.sh move after the watch's files"
assert_contains "a failed deploy.sh move names the watch's files" "$OUT" "Also already the new ones: watch.sh"
watch_failure "mv:config.example.yaml" "a failed config.example.yaml move after the watch's files"
assert_contains "a failed config.example.yaml move names the watch's files" "$OUT" "Also already the new ones: watch.sh"

# what the host says about the installed units and the address
NOT_SET="the ping address is not set up"
watch_case "${ALL_WATCH[@]}"
run_rel "" --redeploy v0.3.8
assert_eq "nothing installed: still exit status 0" "0" "$RC"
assert_contains "nothing installed: the service is named" "$OUT" "the unit $UNIT_SERVICE is not installed"
assert_contains "nothing installed: the timer is named" "$OUT" "the unit $UNIT_TIMER is not installed"
assert_contains "nothing installed: no address" "$OUT" "$NOT_SET"

watch_case "${ALL_WATCH[@]}"
mkdir -p "$HC_SYSTEMD_DIR"
echo "new $UNIT_SERVICE of v0.3.8" > "$HC_SYSTEMD_DIR/$UNIT_SERVICE"
echo "something older" > "$HC_SYSTEMD_DIR/$UNIT_TIMER"
: > "$REMOTE_ROOT/secrets/hc-ping-url"
run_rel "" --redeploy v0.3.8
assert_contains "a differing unit is named" "$OUT" "the installed unit $UNIT_TIMER differs from the release's"
assert_not_contains "a matching unit is not named" "$OUT" "$UNIT_SERVICE differs"
assert_not_contains "a matching unit is installed" "$OUT" "is not installed"
assert_not_contains "an address that is there is not mentioned" "$OUT" "$NOT_SET"
assert_eq "the installed unit is never written" "something older" "$(cat "$HC_SYSTEMD_DIR/$UNIT_TIMER")"

new_case v0.3.7
run_rel "" --redeploy v0.3.7
assert_not_contains "a host that never had the watch hears nothing of it" "$OUT" "watch:"

# the host accepts only the files it knows
run_rel "" --redeploy v0.3.7
OUT=$(HC_ROOT="$REMOTE_ROOT" PATH="$BIN:$PATH" "$BASH" -s -- v0.3.7 "--file=scripts/../../etc/x" < "$CASE/ssh-stdin.1" 2>&1)
RC=$?
assert_eq "an unknown file argument is refused with 92" "92" "$RC"

# --- the backup's files (docs/STEP-7.md sections 3 and 4) -------------------

echo "-- the backup's files"
BACKUP_UNITS=(home-control-backup@.service home-control-backup@.timer home-control-backup-copy@.service
    home-control-backup-copy@.timer)
ALL_BACKUP=(scripts/backup.sh)
for unit in "${BACKUP_UNITS[@]}"; do ALL_BACKUP+=("scripts/systemd/$unit"); done

# old_backup_files: what an earlier release left on the host.
old_backup_files() {
    local unit
    mkdir -p "$REMOTE_ROOT/systemd"
    echo "old backup" > "$REMOTE_ROOT/backup.sh"
    for unit in "${BACKUP_UNITS[@]}"; do echo "old $unit" > "$REMOTE_ROOT/systemd/$unit"; done
}

# a tag from before the backup (7.1's): the backup's files are left alone
watch_case "${ALL_WATCH[@]}"
old_backup_files
run_rel "" --redeploy v0.3.8
assert_eq "a tag with the watch only: exit status 0" "0" "$RC"
assert_not_contains "a tag with the watch only: the backup is not asked for" "$(cat "$STUB_LOG")" "--file=scripts/backup.sh"
assert_eq "a tag with the watch only: backup.sh is left" "old backup" "$(file_of backup.sh)"

# the backup's files alone
watch_case "${ALL_BACKUP[@]}"
run_rel "" --redeploy v0.3.8
assert_eq "a tag with the backup only: exit status 0" "0" "$RC"
assert_not_contains "a tag with the backup only: the watch is not asked for" "$(cat "$STUB_LOG")" "--file=scripts/watch.sh"
assert_eq "a tag with the backup only: backup.sh is there" "new backup.sh of v0.3.8" "$(file_of backup.sh)"

# the lot
watch_case "${ALL_WATCH[@]}" "${ALL_BACKUP[@]}"
old_watch_files
old_backup_files
run_rel "" --redeploy v0.3.8
assert_eq "watch and backup: exit status 0" "0" "$RC"
assert_eq "watch and backup: eleven files are fetched" "11" "$(log_count 'raw.githubusercontent.com')"
assert_eq "both: backup.sh is the new one" "new backup.sh of v0.3.8" "$(file_of backup.sh)"
assert_eq "both: backup.sh is executable" "755" "$(stat -c %a "$REMOTE_ROOT/backup.sh" 2>/dev/null || stat -f %Lp "$REMOTE_ROOT/backup.sh")"
assert_eq "both: backup.sh.previous" "old backup" "$(file_of backup.sh.previous)"
for unit in "${BACKUP_UNITS[@]}"; do
    assert_eq "both: $unit is the new one" "new $unit of v0.3.8" "$(file_of "systemd/$unit")"
    assert_eq "both: $unit.previous" "old $unit" "$(file_of "systemd/$unit.previous")"
done

# the download is all or nothing: the first and the last of the backup's files
for n in 7 11; do
    watch_case "${ALL_WATCH[@]}" "${ALL_BACKUP[@]}"
    old_backup_files
    STUB_FETCH_FAIL_N=$n run_rel "" --redeploy v0.3.8
    assert_eq "a failed fetch of file $n gives 91" "91" "$RC"
    assert_eq "a failed fetch of file $n: backup.sh is the old one" "old backup" "$(file_of backup.sh)"
    assert_eq "a failed fetch of file $n: compose.yaml is the old one" "old compose" "$(file_of compose.yaml)"
done

# backup_failure COMMAND:FILE DESCRIPTION: that step fails; deploy.sh must not run
backup_failure() {
    watch_case "${ALL_WATCH[@]}" "${ALL_BACKUP[@]}"
    old_watch_files
    old_backup_files
    STUB_FAIL_CMD="$1" run_rel "" --redeploy v0.3.8
    assert_eq "$2: exit status 94" "94" "$RC"
    assert_contains "$2: it was the injected failure" "$OUT" "injected failure"
    assert_not_contains "$2: deploy.sh was not run" "$OUT" "stub deploy.sh"
    assert_eq "$2: compose.yaml is the old one" "old compose" "$(file_of compose.yaml)"
}
backup_failure "chmod:backup.sh" "a failed chmod of backup.sh"
assert_contains "a failed chmod of backup.sh: says nothing was replaced" "$OUT" "nothing was replaced"
assert_eq "a failed chmod of backup.sh: watch.sh is the old one" "old watch" "$(file_of watch.sh)"
backup_failure "cp:backup.sh" "a failed backup of backup.sh"
assert_contains "a failed backup of backup.sh: says nothing was replaced" "$OUT" "nothing was replaced"
backup_failure "mv:backup.sh" "a failed move of backup.sh"
assert_contains "a failed move of backup.sh names what is new" "$OUT" \
    "could not replace backup.sh: already the new ones: watch.sh systemd/$UNIT_SERVICE systemd/$UNIT_TIMER."
assert_eq "a failed move of backup.sh: backup.sh is the old one" "old backup" "$(file_of backup.sh)"
before="watch.sh systemd/$UNIT_SERVICE systemd/$UNIT_TIMER backup.sh"
for unit in "${BACKUP_UNITS[@]}"; do
    backup_failure "mv:$unit" "a failed move of $unit"
    assert_contains "a failed move of $unit names what is new" "$OUT" \
        "could not replace systemd/$unit: already the new ones: $before. compose.yaml and deploy.sh are the old ones"
    assert_eq "a failed move of $unit: it is the old one" "old $unit" "$(file_of "systemd/$unit")"
    before="$before systemd/$unit"
done

# what the host says about the installed units and the address
BACKUP_NOT_SET="secrets/hc-ping-url-backup is missing"
watch_case "${ALL_BACKUP[@]}"
run_rel "" --redeploy v0.3.8
assert_eq "nothing of the backup installed: still exit status 0" "0" "$RC"
for unit in "${BACKUP_UNITS[@]}"; do
    assert_contains "nothing installed: $unit is named" "$OUT" \
        "backup: the unit $unit is not installed (docs/SETUP.md, 'Backups')"
done
assert_contains "nothing installed: no backup address" "$OUT" "$BACKUP_NOT_SET"
assert_not_contains "a host without the watch hears nothing of it" "$OUT" "watch:"

watch_case "${ALL_BACKUP[@]}"
mkdir -p "$HC_SYSTEMD_DIR"
for unit in "${BACKUP_UNITS[@]}"; do echo "new $unit of v0.3.8" > "$HC_SYSTEMD_DIR/$unit"; done
echo "something older" > "$HC_SYSTEMD_DIR/home-control-backup-copy@.timer"
: > "$REMOTE_ROOT/secrets/hc-ping-url-backup"
run_rel "" --redeploy v0.3.8
assert_contains "a differing backup unit is named" "$OUT" \
    "the installed unit home-control-backup-copy@.timer differs from the release's: install it again (docs/SETUP.md, 'Backups')"
assert_not_contains "matching units are not named" "$OUT" "home-control-backup@.timer differs"
assert_not_contains "matching units are installed" "$OUT" "is not installed"
assert_not_contains "an address that is there is not mentioned" "$OUT" "$BACKUP_NOT_SET"
assert_eq "the installed unit is never written" "something older" \
    "$(cat "$HC_SYSTEMD_DIR/home-control-backup-copy@.timer")"

watch_case "${ALL_WATCH[@]}"
run_rel "" --redeploy v0.3.8
assert_not_contains "a host that never had the backup hears nothing of it" "$OUT" "backup:"

# --- a newer script in the checkout -----------------------------------------
echo "-- a newer script in the checkout"

RESTART_LINE="is not the text that was started"
restarts() { { printf '%s\n' "$OUT" | grep -F -- "$RESTART_LINE" || true; } | wc -l | tr -d ' '; }
new_runs() { { printf '%s\n' "$OUT" | grep -F -- "NEW-SCRIPT" || true; } | wc -l | tr -d ' '; }
questions() { { printf '%s\n' "$OUT" | grep -oF -- "(2) minor" || true; } | wc -l | tr -d ' '; }
tag_message() { git -C "$ORIGIN" tag -l --format='%(contents:subject)' "$1"; }

# other_clone: a second clone, which moves origin/main while the clone under test stays behind.
other_clone() {
    OTHER="$CASE/other"
    git clone -q "$ORIGIN" "$OTHER"
}
push_other() {
    git -C "$OTHER" commit -q -a -m "$1"
    git -C "$OTHER" push -q origin main
}

# newer_script: origin/main gets a release.sh that says when it starts, with its arguments, and tags with a message of
# its own. Neither is something the old one does.
newer_script() {
    other_clone
    awk '$0 == "message=\"Release $tag\"" { $0 = "message=\"NEW Release $tag\"" }
        { print }
        $0 == "set -euo pipefail" && !done { print "echo \"NEW-SCRIPT $# args:$(printf \" <%s>\" ${1+\"$@\"})\""; done = 1 }' \
        "$SCRIPT" > "$OTHER/scripts/release.sh"
    push_other "newer script"
}

# run_from PATH INPUT ARGS...: run_rel, but of the script at PATH.
run_from() {
    local real="$SCRIPT"
    SCRIPT="$1"
    shift
    run_rel "$@"
    SCRIPT="$real"
}

# The incident: the script run is the checkout's own file, which the fast-forward replaces under it.
new_case v0.3.7
newer_script
run_from "$CLONE/scripts/release.sh" "2\n"
assert_eq "behind, script changed: exit status 0" "0" "$RC"
assert_eq "behind, script changed: one restart, which is said" "1" "$(restarts)"
assert_eq "behind, script changed: the new script starts once" "1" "$(new_runs)"
assert_contains "behind, script changed: no arguments stay no arguments" "$OUT" "NEW-SCRIPT 0 args: <>"
assert_eq "behind, script changed: the question is asked once, and its answer is read" "1" "$(questions)"
assert_eq "behind, script changed: the tag is the new script's doing" "NEW Release v0.4.0" "$(tag_message v0.4.0)"
assert_eq "behind, script changed: one tag" "v0.3.7 v0.4.0" "$(origin_tags)"
assert_eq "behind, script changed: one notification" "1" "$(log_count 'osascript')"
assert_eq "behind, script changed: one deploy" "1" "$(log_count 'bash -s -- v0.4.0')"
assert_eq "behind, script changed: both runs made a temporary directory" "yes" \
    "$([ "$(grep -c -v '/\.release\.' "$CASE/mktemp-log")" -ge 2 ] && echo yes || echo no)"
left=""
while IFS= read -r made; do
    [ ! -e "$made" ] || left="$left $made"
done < "$CASE/mktemp-log"
assert_eq "behind, script changed: no temporary directory is left" "" "$left"

new_case v0.3.7
newer_script
HC_DEPLOY_HOST=otherbox run_from "$CLONE/scripts/release.sh" "" --yes 1.0.0
assert_eq "arguments survive a restart: exit status 0" "0" "$RC"
assert_contains "arguments survive a restart" "$OUT" "NEW-SCRIPT 2 args: <--yes> <1.0.0>"
assert_contains "the environment survives a restart" "$(cat "$STUB_LOG")" "ssh otherbox bash -s -- v1.0.0"

new_case v0.3.7
newer_script
run_from "$CLONE/scripts/release.sh" "" --no-deploy "9.9.9 with  spaces"
assert_contains "an argument with spaces stays one argument" "$OUT" "NEW-SCRIPT 2 args: <--no-deploy> <9.9.9 with  spaces>"
assert_eq "an argument with spaces: one restart" "1" "$(restarts)"

new_case v0.3.7
newer_script
ln -s "$CLONE/scripts/release.sh" "$CASE/link-to-release.sh"
run_from "$CASE/link-to-release.sh" "2\n" --no-deploy
assert_eq "started by a symlink: one restart" "1" "$(restarts)"
assert_eq "started by a symlink: the new script tags" "NEW Release v0.4.0" "$(tag_message v0.4.0)"

new_case v0.3.7
{ cat "$SCRIPT"; echo "# an older copy"; } > "$CASE/copy-of-release.sh"
run_from "$CASE/copy-of-release.sh" "2\n" --no-deploy
assert_eq "up to date, started from another, different copy: exit status 0" "0" "$RC"
assert_eq "up to date, started from another, different copy: one restart" "1" "$(restarts)"

new_case v0.3.7
other_clone
echo more >> "$OTHER/file.txt"
push_other "not the script"
run_from "$CLONE/scripts/release.sh" "2\n" --no-deploy
assert_eq "behind, script unchanged: exit status 0" "0" "$RC"
assert_contains "behind, script unchanged: it was behind" "$OUT" "fast-forwarded main by 1 commit(s)"
assert_eq "behind, script unchanged: no restart" "0" "$(restarts)"

new_case v0.3.7
run_from "$CLONE/scripts/release.sh" "2\n" --no-deploy
assert_eq "up to date: exit status 0" "0" "$RC"
assert_eq "up to date: no restart" "0" "$(restarts)"

new_case v0.3.7
newer_script
HC_RELEASE_RESTARTED=1 run_from "$CLONE/scripts/release.sh" "2\n" --no-deploy
assert_eq "a guard value left in the environment does not stop the restart: one restart" "1" "$(restarts)"
assert_eq "a guard value left in the environment: the new script tags" "NEW Release v0.4.0" "$(tag_message v0.4.0)"

# A merge lands again between the two runs: the hook moves origin/main after each of the first two fast-forwards, so
# that without the limit there would be a second restart (and no hang).
new_case v0.3.7
newer_script
cat > "$CLONE/.git/hooks/post-merge" <<HOOK
#!/bin/bash
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE
echo x >> "$CASE/merges"
[ "\$(wc -l < "$CASE/merges")" -le 2 ] || exit 0
echo "# once more" >> "$OTHER/scripts/release.sh"
git -C "$OTHER" commit -q -a -m "once more"
git -C "$OTHER" push -q origin main
HOOK
chmod +x "$CLONE/.git/hooks/post-merge"
# The first fast-forward's hook moves origin, so the restarted script is behind again and gets yet another text.
run_from "$CLONE/scripts/release.sh" "2\n" --no-deploy
assert_eq "changed again after the restart: it stops" "1" "$RC"
assert_eq "changed again after the restart: only one restart" "1" "$(restarts)"
assert_contains "changed again after the restart: it says to run it again" "$OUT" "Nothing was tagged: run it again"
assert_eq "changed again after the restart: nothing was tagged" "v0.3.7" "$(origin_tags)"

new_case v0.3.7
other_clone
git -C "$OTHER" rm -q scripts/release.sh
push_other "no script"
run_from "$SCRIPT" "2\n" --no-deploy
assert_eq "origin/main has no release.sh: it stops" "1" "$RC"
assert_contains "origin/main has no release.sh: it says so" "$OUT" "has no readable scripts/release.sh"
assert_eq "origin/main has no release.sh: nothing was tagged" "v0.3.7" "$(origin_tags)"

# --redeploy leaves the checkout where it is, so it refuses an old script instead
new_case v0.3.7
git -C "$CLONE" tag -a v0.3.8 -m v0.3.8 # only here: a redeploy that went on would push it
newer_script
run_from "$CLONE/scripts/release.sh" "" --redeploy v0.3.8
assert_eq "redeploy with an old script: it stops" "1" "$RC"
assert_contains "redeploy with an old script: says why" "$OUT" "origin/main has a different scripts/release.sh"
assert_contains "redeploy with an old script: says what to run" "$OUT" \
    "git switch main && git pull --ff-only origin main && scripts/release.sh --redeploy v0.3.8"
assert_eq "redeploy with an old script: the local tag is not pushed" "v0.3.7" "$(origin_tags)"
assert_eq "redeploy with an old script: no gh" "0" "$(log_count 'gh ')"
assert_eq "redeploy with an old script: no ssh" "0" "$(log_count 'ssh ')"
# the two git commands the message gave
git -C "$CLONE" switch -q main && git -C "$CLONE" pull -q --ff-only origin main
run_from "$CLONE/scripts/release.sh" "" --redeploy v0.3.8
assert_eq "redeploy after the pull: exit status 0" "0" "$RC"
assert_eq "redeploy after the pull: the new script" "1" "$(new_runs)"
assert_eq "redeploy after the pull: the tag is pushed" "v0.3.7 v0.3.8" "$(origin_tags)"

new_case v0.3.7
other_clone
echo more >> "$OTHER/file.txt"
push_other "not the script"
run_from "$CLONE/scripts/release.sh" "" --redeploy v0.3.7
assert_eq "redeploy from a checkout behind, script unchanged: exit status 0" "0" "$RC"

new_case v0.3.7
other_clone
git -C "$OTHER" rm -q scripts/release.sh
push_other "no script"
run_rel "" --redeploy v0.3.7
assert_eq "redeploy, origin/main has no release.sh: it stops" "1" "$RC"
assert_contains "redeploy, origin/main has no release.sh: it says so" "$OUT" "could not read scripts/release.sh of origin/main"
assert_eq "redeploy, origin/main has no release.sh: no ssh" "0" "$(log_count 'ssh ')"

# --- help -------------------------------------------------------------------

echo "-- help"
new_case v0.3.7
run_rel "" --help
assert_eq "--help exits 0" "0" "$RC"
assert_contains "--help describes the options" "$OUT" "--redeploy vX.Y.Z"
assert_eq "--help creates nothing" "v0.3.7" "$(origin_tags)"

finish_tests
