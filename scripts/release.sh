#!/bin/bash
# ============================================================================
# scripts/release.sh [--no-deploy] [--yes] [VERSION]   cut a release from origin/main and deploy it
# scripts/release.sh --redeploy vX.Y.Z                 only deploy a tag that already exists
#
# Runs on the owner's Mac. It asks ONE question, major, minor or patch, and works the numbers out from the git tags
# (the highest final tag vMAJOR.MINOR.PATCH on origin; prereleases and other tags are ignored; no tag means 0.0.0).
# Choosing the version is the go-ahead: everything after it runs without further questions, except the wait for
# you to make a private package public. Then it:
#   1. brings the checkout to origin/main: switches to main and fast-forwards it (it refuses tracked changes, and a
#      main that is ahead of or has diverged from origin; it never stashes or resets; untracked files get a warning),
#      and checks that the Image workflow succeeded for that commit;
#   2. creates the annotated tag vX.Y.Z on origin/main's commit and pushes that one tag;
#   3. watches the Image workflow's three Publish jobs for the tag;
#   4. creates the GitHub Release, its notes built from the changelog.d entries added since the previous tag;
#   5. checks that ghcr.io/gregochr/home-control-<module>:vX.Y.Z resolves anonymously (skipped without docker);
#   6. over ssh, fetches compose.yaml, deploy.sh and config.example.yaml of that tag into /opt/home-control and runs
#      ./deploy.sh vX.Y.Z there (config.yaml is never touched), then prints release.json and probes ports 8781-8783.
# The exit status of deploy.sh is this script's exit status for the deploy. It never runs sudo, never deletes or
# moves a tag, and puts no secret on a command line or into the ssh payload.
#
# Options:
#   --no-deploy       stop after the packages check (step 5)
#   --redeploy vX.Y.Z skip steps 1 to 4: deploy an existing tag (it must exist on origin). For a deploy that failed
#                     after the tag was pushed
#   --yes             never wait out a private package: stop and say what to do. It never answers the version
#                     question (give VERSION for that)
#   --help            this text
#   VERSION           X.Y.Z or vX.Y.Z: skip the question. It must be greater than the current version
#
# Environment: HC_DEPLOY_HOST (default dockermacmini; an ssh destination), HC_MODULES (only if set: passed to
# deploy.sh, and then only those packages are checked), HC_POLL_INTERVAL (seconds between polls, default 5),
# HC_RUN_WAIT_TRIES (polls for the tag's Image run to appear, default 36).
# ============================================================================

set -euo pipefail

host="${HC_DEPLOY_HOST:-dockermacmini}"
poll_interval="${HC_POLL_INTERVAL:-5}"
run_wait_tries="${HC_RUN_WAIT_TRIES:-36}"
workflow="image.yml"
registry="ghcr.io/gregochr"
all_modules="sonos-service hue-service deck-adapter"

no_deploy=0
assume_yes=0
redeploy=""
version_arg=""

tag_created=""
notify_on=0
tmp_dir=""

log() { printf 'release: %s\n' "$*"; }
die() { printf 'release: ERROR: %s\n' "$*" >&2; exit 1; }

usage() {
    sed -n '2,/^# =====/p' "$0" | sed '$d; s/^# \{0,1\}//'
}

on_exit() {
    local rc=$?
    [ -z "$tmp_dir" ] || rm -rf "$tmp_dir"
    if [ "$rc" -ne 0 ] && [ -n "$tag_created" ]; then
        printf '\nrelease: the tag %s stays: it is never deleted or moved. Fix what failed, then re-run only the deploy with:\n' "$tag_created" >&2
        printf '  scripts/release.sh --redeploy %s\n' "$tag_created" >&2
    fi
    if [ "$notify_on" -eq 1 ]; then
        printf '\a'
        local text="Release ${tag_created:-$redeploy} deployed"
        [ "$rc" -eq 0 ] || text="Release ${tag_created:-$redeploy} FAILED (exit $rc)"
        if command -v osascript >/dev/null 2>&1; then
            osascript -e "display notification \"$text\" with title \"home-control release\"" >/dev/null 2>&1 || true
        fi
    fi
}
trap on_exit EXIT

# --- arguments --------------------------------------------------------------

while [ "$#" -gt 0 ]; do
    case "$1" in
        -h|--help) usage; exit 0 ;;
        --no-deploy) no_deploy=1; shift ;;
        --yes|-y) assume_yes=1; shift ;;
        --redeploy)
            [ "$#" -ge 2 ] || die "--redeploy needs a tag like v1.2.3"
            redeploy="$2"; shift 2 ;;
        -*) die "unknown option $1 (see scripts/release.sh --help)" ;;
        *)
            [ -z "$version_arg" ] || die "only one VERSION may be given"
            version_arg="$1"; shift ;;
    esac
done

if [ -n "$redeploy" ]; then
    [[ "$redeploy" =~ ^v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]] || die "--redeploy needs a tag like v1.2.3, not '$redeploy'"
    [ "$no_deploy" -eq 0 ] || die "--redeploy and --no-deploy contradict each other"
    [ -z "$version_arg" ] || die "--redeploy takes the tag itself, not a VERSION as well"
fi
[[ "$host" =~ ^[A-Za-z0-9][A-Za-z0-9._@-]*$ ]] || die "HC_DEPLOY_HOST '$host' is not a plain host name or user@host"
[[ "$poll_interval" =~ ^[0-9]+$ ]] || die "HC_POLL_INTERVAL must be a whole number of seconds"
[[ "$run_wait_tries" =~ ^[0-9]+$ ]] || die "HC_RUN_WAIT_TRIES must be a whole number"

# Only if the owner set HC_MODULES: the names are checked against the known modules, so they hold only [a-z-] words.
module_args=()
if [ -n "${HC_MODULES:-}" ]; then
    for module in $HC_MODULES; do
        case " $all_modules " in
            *" $module "*) module_args+=("$module") ;;
            *) die "HC_MODULES names '$module', which is not one of: $all_modules" ;;
        esac
    done
fi

# --- tools ------------------------------------------------------------------

for tool in gh git ssh jq; do
    command -v "$tool" >/dev/null 2>&1 || die "$tool is not installed. Install it first (macOS: brew install $tool)"
done
git rev-parse --show-toplevel >/dev/null 2>&1 || die "not inside a git checkout of the repository"
cd "$(git rev-parse --show-toplevel)"

# --- versions ---------------------------------------------------------------

# The highest final tag on origin, vMAJOR.MINOR.PATCH, in version order. ls-remote runs on its own so that a network
# failure stops the script instead of looking like "no release yet"; only grep, which exits 1 on no match, may fail.
latest_final_tag() {
    local tags
    tags=$(git ls-remote --tags --refs --sort=-v:refname origin 'v*') || die "could not list the tags on origin (network or auth?)"
    printf '%s\n' "$tags" | sed 's|.*refs/tags/||' \
        | { grep -E '^v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$' || true; } | sed -n 1p
}

# ver_gt A B: success when X.Y.Z A is greater than X.Y.Z B.
ver_gt() {
    local a1 a2 a3 b1 b2 b3
    IFS=. read -r a1 a2 a3 <<< "$1"
    IFS=. read -r b1 b2 b3 <<< "$2"
    [ "$a1" -gt "$b1" ] && return 0
    [ "$a1" -lt "$b1" ] && return 1
    [ "$a2" -gt "$b2" ] && return 0
    [ "$a2" -lt "$b2" ] && return 1
    [ "$a3" -gt "$b3" ]
}

tag_on_origin() {
    local out
    out=$(git ls-remote --tags --refs origin "refs/tags/$1") || die "could not list the tags on origin (network or auth?)"
    [ -n "$out" ]
}

# --- release notes ----------------------------------------------------------

# entry_lines SHA PREVTAG: one "Category<TAB>title" line per changelog.d entry added since PREVTAG (all, with none).
entry_lines() {
    local sha="$1" prev="$2" files file content heading category title
    if [ -n "$prev" ]; then
        files=$(git diff --no-renames --name-only --diff-filter=A "$prev" "$sha" -- changelog.d)
    else
        files=$(git ls-tree -r --name-only "$sha" -- changelog.d)
    fi
    while IFS= read -r file; do
        [[ "$file" =~ ^changelog\.d/[0-9]{8}-[^/]+\.md$ ]] || continue
        content=$(git show "$sha:$file")
        heading=""
        while IFS= read -r line; do
            if [[ "$line" == '### '* ]]; then heading="${line#\#\#\# }"; break; fi
        done <<< "$content"
        [ -n "$heading" ] || continue
        if [[ "$heading" == *' — '* ]]; then
            category="${heading%% — *}"
            title="${heading#* — }"
        else
            category="Other"
            title="$heading"
        fi
        case "$category" in
            Added|Changed|Fixed|Removed|Docs) ;;
            *) category="Other"; title="$heading" ;;
        esac
        printf '%s\t%s\n' "$category" "$title"
    done <<< "$files"
}

# render_notes LINES: the lines grouped by category, as markdown.
render_notes() {
    local lines="$1" category title first=1
    for category in Added Changed Fixed Removed Docs Other; do
        grep -q "^${category}"$'\t' <<< "$lines" || continue
        [ "$first" -eq 1 ] || printf '\n'
        first=0
        printf '### %s\n\n' "$category"
        while IFS=$'\t' read -r cat title; do
            [ "$cat" = "$category" ] && printf -- '- %s\n' "$title"
        done <<< "$lines"
    done
}

# --- the Image workflow -----------------------------------------------------

# await_image_for_sha SHA: succeeds once the Image workflow has succeeded for the commit; waits for one that is
# still running, and refuses when it failed or never ran.
await_image_for_sha() {
    local sha="$1" runs attempt id
    for attempt in 1 2 3; do
        runs=$(gh run list --workflow="$workflow" --commit "$sha" --event push --json databaseId,status,conclusion,url --limit 20) \
            || die "could not list the Image workflow runs (gh logged in? try: gh auth status)"
        if [ "$(jq '[.[] | select(.conclusion == "success")] | length' <<< "$runs")" -gt 0 ]; then
            log "the Image workflow succeeded for ${sha:0:7}"
            return 0
        fi
        id=$(jq -r '[.[] | select(.status != "completed")][0].databaseId // empty' <<< "$runs")
        if [ -n "$id" ]; then
            log "the Image workflow is still running for ${sha:0:7}: waiting for run $id"
            gh run watch "$id" --exit-status >/dev/null || true
            continue
        fi
        if [ "$(jq 'length' <<< "$runs")" -eq 0 ]; then
            die "no Image workflow run for ${sha:0:7} on main. Check the Actions tab: it should start within a minute of the merge. Nothing was tagged"
        fi
        die "the Image workflow did not succeed for ${sha:0:7}: $(jq -r '.[0].url' <<< "$runs"). Fix it or re-run it on GitHub, then run this again. Nothing was tagged"
    done
    die "the Image workflow for ${sha:0:7} did not settle. Look at its runs on GitHub, then run this again. Nothing was tagged"
}

# await_tag_run TAG SHA: prints the id of the Image workflow run the tag push started.
await_tag_run() {
    local tag="$1" sha="$2" runs id attempt=0
    while [ "$attempt" -lt "$run_wait_tries" ]; do
        runs=$(gh run list --workflow="$workflow" --event push --branch "$tag" --json databaseId,headSha --limit 10) \
            || die "could not list the Image workflow runs"
        id=$(jq -r --arg sha "$sha" '[.[] | select(.headSha == $sha)][0].databaseId // empty' <<< "$runs")
        if [ -n "$id" ]; then
            printf '%s\n' "$id"
            return 0
        fi
        attempt=$((attempt + 1))
        sleep "$poll_interval"
    done
    die "no Image workflow run started for the tag $tag. Check the Actions tab; the tag is pushed"
}

# --- packages ---------------------------------------------------------------

# private_modules TAG: prints each module whose image does not resolve anonymously.
private_modules() {
    local tag="$1" module
    local checked
    read -ra checked <<< "$all_modules"
    [ "${#module_args[@]}" -eq 0 ] || checked=("${module_args[@]}")
    for module in "${checked[@]}"; do
        DOCKER_CONFIG="$tmp_dir/docker-config" docker buildx imagetools inspect "$registry/home-control-$module:$tag" >/dev/null 2>&1 \
            || printf '%s\n' "$module"
    done
}

check_packages() {
    local tag="$1" missing
    if ! command -v docker >/dev/null 2>&1; then
        log "docker is not installed here: skipping the check that the packages are public. Check them by hand (docs/SETUP.md section 9)"
        return 0
    fi
    mkdir -p "$tmp_dir/docker-config"
    while :; do
        missing=$(private_modules "$tag")
        if [ -z "$missing" ]; then
            log "every image resolves anonymously at $tag"
            return 0
        fi
        printf '\nrelease: these packages do not resolve without a login (private, as a new package is, or not published):\n' >&2
        while IFS= read -r module; do
            printf '  %s/home-control-%s:%s\n' "$registry" "$module" "$tag" >&2
        done <<< "$missing"
        printf 'Make each public: github.com, your profile, Packages, the package, Package settings, Change visibility, Public.\n' >&2
        if [ "$assume_yes" -eq 1 ]; then
            die "stopping rather than waiting (--yes). Make them public, then run: scripts/release.sh --redeploy $tag"
        fi
        printf 'Press Enter when done to check again, or q to stop: '
        local answer
        if ! IFS= read -r answer; then
            printf '\n'
            die "no answer (end of input). Make them public, then run: scripts/release.sh --redeploy $tag"
        fi
        case "$answer" in
            q|Q) die "stopped. Make them public, then run: scripts/release.sh --redeploy $tag" ;;
            *) ;;
        esac
    done
}

# --- the host ---------------------------------------------------------------

# Fixed text, run by bash on the host with the version (checked here and again there) and the module names as
# arguments. Nothing from this checkout, config or secrets goes in. It never uses sudo. The whole text is parsed before
# main runs, and the stdin of everything it starts is /dev/null, so nothing it runs can eat the rest of the script.
remote_deploy_script() {
    cat <<'REMOTE'
set -euo pipefail
tmp=""
cleanup() { [ -z "$tmp" ] || rm -rf "$tmp"; }
trap cleanup EXIT
main() {
    local version="$1" file base
    shift
    [[ "$version" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "release: bad version argument" >&2; exit 2; }
    for file in "$@"; do
        [[ "$file" =~ ^[a-z][a-z-]*$ ]] || { echo "release: bad module argument" >&2; exit 2; }
    done
    cd /opt/home-control
    base="https://raw.githubusercontent.com/gregochr/home-control/$version"
    tmp=$(mktemp -d "$PWD/.release.XXXXXX")
    curl -fsSL -o "$tmp/compose.yaml" "$base/compose.yaml" </dev/null
    curl -fsSL -o "$tmp/deploy.sh" "$base/scripts/deploy.sh" </dev/null
    curl -fsSL -o "$tmp/config.example.yaml" "$base/config.example.yaml" </dev/null
    chmod 0755 "$tmp/deploy.sh"
    mv -f "$tmp/compose.yaml" compose.yaml
    mv -f "$tmp/deploy.sh" deploy.sh
    mv -f "$tmp/config.example.yaml" config.example.yaml
    if [ "$#" -gt 0 ]; then
        HC_MODULES="$*"
        export HC_MODULES
    fi
    ./deploy.sh "$version" </dev/null
}
main "$@"
exit 0
REMOTE
}

remote_after_script() {
    cat <<'REMOTE'
set -uo pipefail
root=/opt/home-control
if [ -r "$root/release.json" ] && jq -e . "$root/release.json" >/dev/null 2>&1; then
    jq -r '.current | "deployed release: \(.version)", ((.versions // {}) | to_entries[] | "  \(.key): \(.value)")' "$root/release.json"
else
    echo "release.json: not readable"
fi
status=0
modules="$*"
[ -n "$modules" ] || modules="sonos-service hue-service deck-adapter"
for m in $modules; do
    case "$m" in
        sonos-service) port=8781 ;;
        hue-service) port=8782 ;;
        deck-adapter) port=8783 ;;
        *) echo "$m: unknown module"; status=1; continue ;;
    esac
    if curl -fsS -m 5 -o /dev/null "http://127.0.0.1:$port/actuator/health" </dev/null; then
        echo "$m (port $port): up"
    else
        echo "$m (port $port): NOT answering"
        status=1
    fi
done
exit "$status"
REMOTE
}

# deploy_over_ssh TAG: the exit status of deploy.sh (or of ssh) is this script's exit status for the step.
deploy_over_ssh() {
    local tag="$1" rc=0 after_rc=0
    [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "internal error: '$tag' is not a version tag"
    log "deploying $tag on $host (output below is the host's)"
    remote_deploy_script | ssh "$host" bash -s -- "$tag" ${module_args[@]+"${module_args[@]}"} || rc=$?
    if [ "$rc" -ne 0 ]; then
        printf 'release: ERROR: the deploy on %s failed with exit status %s.\n' "$host" "$rc" >&2
        if [ "$rc" -eq 255 ]; then
            printf 'release: ssh itself failed: is Tailscale up, and does %s resolve? Try: ssh %s true\n' "$host" "$host" >&2
        else
            printf 'release: deploy.sh stopped or rolled back; read its output above and docs/FIRST-DEPLOY.md.\n' >&2
        fi
    fi
    log "what the host reports now:"
    remote_after_script | ssh "$host" bash -s -- ${module_args[@]+"${module_args[@]}"} || after_rc=$?
    if [ "$rc" -eq 0 ] && [ "$after_rc" -ne 0 ]; then
        printf 'release: ERROR: deploy.sh succeeded but a service is not answering on its port (see above).\n' >&2
        return 1
    fi
    return "$rc"
}

# --- redeploy ---------------------------------------------------------------

tmp_dir=$(mktemp -d)

if [ -n "$redeploy" ]; then
    tag_on_origin "$redeploy" || die "the tag $redeploy does not exist on origin, so there is nothing to redeploy. A release is made with scripts/release.sh and no arguments"
    notify_on=1
    log "redeploying the existing tag $redeploy (steps 1 to 4 skipped)"
    check_packages "$redeploy"
    deploy_over_ssh "$redeploy"
    exit 0
fi

# --- preconditions ----------------------------------------------------------

# The checkout is brought to origin/main's HEAD here, never by discarding anything: a tree with tracked changes is
# refused (nothing is stashed, reset or discarded), and so is a main with commits origin does not have.
if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
    git status --short --untracked-files=no >&2
    die "the working tree has changes to tracked files (listed above). Commit or stash them yourself first; this script never does"
fi
untracked=$(git ls-files --others --exclude-standard)
if [ -n "$untracked" ]; then
    printf 'release: WARNING: untracked files are ignored (they are not part of the release):\n' >&2
    printf '%s\n' "$untracked" | sed 's/^/  /' >&2
fi

log "fetching origin/main and the tags"
git fetch origin main --tags || die "git fetch failed (network or auth?). If it says a tag would clobber an existing one, a local tag differs from origin's: this script never moves a tag, so look at it by hand"

branch=$(git rev-parse --abbrev-ref HEAD)
if [ "$branch" != "main" ]; then
    git switch main >/dev/null || die "could not switch from '$branch' to main (an untracked file in the way?). Run: git switch main"
    log "switched from $branch to main"
fi

counts=$(git rev-list --left-right --count main...origin/main)
ahead=${counts%%[[:space:]]*}
behind=${counts##*[[:space:]]}
if [ "$ahead" -gt 0 ]; then
    git log --oneline origin/main..main >&2
    if [ "$behind" -gt 0 ]; then
        die "local main has diverged from origin/main: $ahead commit(s) origin lacks (listed above) and $behind it has. Unpushed commits must not be released, and this script never resets. Sort it out by hand"
    fi
    die "local main is $ahead commit(s) ahead of origin/main (listed above), so it is not what would be released. Push or drop them first (a release is always origin/main's HEAD)"
fi
if [ "$behind" -gt 0 ]; then
    git merge --ff-only origin/main >/dev/null || die "the fast-forward to origin/main failed"
    log "fast-forwarded main by $behind commit(s) to origin/main"
fi
target=$(git rev-parse origin/main)

# --- the version ------------------------------------------------------------

current_tag=$(latest_final_tag)
cur_major=0 cur_minor=0 cur_patch=0
if [ -n "$current_tag" ]; then
    [[ "$current_tag" =~ ^v([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]
    cur_major=${BASH_REMATCH[1]} cur_minor=${BASH_REMATCH[2]} cur_patch=${BASH_REMATCH[3]}
    git rev-parse -q --verify "refs/tags/$current_tag^{commit}" >/dev/null || die "the tag $current_tag is on origin but not here after the fetch. Run: git fetch origin tag $current_tag"
fi
current="$cur_major.$cur_minor.$cur_patch"
v_major="$((cur_major + 1)).0.0"
v_minor="$cur_major.$((cur_minor + 1)).0"
v_patch="$cur_major.$cur_minor.$((cur_patch + 1))"

printf '\n'
log "origin/main is $(git log -1 --oneline "$target")"
if [ -n "$current_tag" ]; then
    count=$(git rev-list --count "$current_tag..$target")
    [ "$count" -gt 0 ] || die "origin/main has no commit after $current_tag: nothing to release"
    log "current version: $current_tag. $count commit(s) since it:"
    git log --oneline --reverse "$current_tag..$target"
else
    count=$(git rev-list --count "$target")
    log "no release tag yet (the base is 0.0.0). $count commit(s) in all; the last 20:"
    git log --oneline --reverse -n 20 "$target"
fi

entries=$(entry_lines "$target" "$current_tag")
printf '\n'
if [ -n "$entries" ]; then
    log "changelog.d entries since ${current_tag:-the start}:"
    while IFS=$'\t' read -r cat title; do
        printf '  ### %s — %s\n' "$cat" "$title"
    done <<< "$entries"
else
    log "no changelog.d entries were added since ${current_tag:-the start}"
fi
printf '\n'

if [ -n "$version_arg" ]; then
    version="${version_arg#v}"
    [[ "$version" =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]] || die "'$version_arg' is not a version like 1.2.3"
    ver_gt "$version" "$current" || die "v$version is not greater than the current version v$current"
    log "version given: v$version"
else
    while :; do
        printf '(1) major v%s  (2) minor v%s  (3) patch v%s  [q to quit]: ' "$v_major" "$v_minor" "$v_patch"
        if ! IFS= read -r answer; then
            printf '\n'
            die "no answer (end of input). Nothing was tagged"
        fi
        case "$answer" in
            1) version="$v_major"; break ;;
            2) version="$v_minor"; break ;;
            3) version="$v_patch"; break ;;
            q|Q) log "quit: nothing was tagged"; exit 0 ;;
            *) printf 'Please answer 1, 2, 3 or q.\n' ;;
        esac
    done
fi
tag="v$version"
notify_on=1

if git rev-parse -q --verify "refs/tags/$tag" >/dev/null; then
    die "the tag $tag already exists here (at $(git rev-parse --short "refs/tags/$tag")). It is never deleted or moved by this script"
fi
tag_on_origin "$tag" && die "the tag $tag already exists on origin. It is never deleted or moved by this script"

# --- image, tag, publish ----------------------------------------------------

await_image_for_sha "$target"

notes=$(render_notes "$entries")
message="Release $tag"
if [ -n "$entries" ]; then
    message="$message"$'\n\n'"$(while IFS=$'\t' read -r cat title; do printf -- '- %s: %s\n' "$cat" "$title"; done <<< "$entries")"
fi

log "tagging $tag on $(git log -1 --oneline "$target") and pushing only that tag"
git tag -a "$tag" -m "$message" "$target"
git push origin "refs/tags/$tag" || die "pushing the tag failed. The local tag stays; once the cause is fixed, push it with: git push origin refs/tags/$tag"
tag_created="$tag"

log "waiting for the Image workflow of the tag"
run_id=$(await_tag_run "$tag" "$target")
if ! gh run watch "$run_id" --exit-status >/dev/null; then
    run_url=$(gh run view "$run_id" --json url --jq .url || true)
    die "the Image workflow failed for $tag: $run_url. Re-run the failed jobs there"
fi
run_json=$(gh run view "$run_id" --json url,jobs) || die "could not read the Image workflow run $run_id"
publish_total=$(jq '[.jobs[] | select(.name | startswith("Publish"))] | length' <<< "$run_json")
publish_ok=$(jq '[.jobs[] | select((.name | startswith("Publish")) and .conclusion == "success")] | length' <<< "$run_json")
if [ "$publish_total" -ne 3 ] || [ "$publish_ok" -ne 3 ]; then
    die "$publish_ok of $publish_total Publish jobs succeeded (3 expected): $(jq -r .url <<< "$run_json"). Re-run the failed jobs there"
fi
log "all three Publish jobs succeeded"

# --- the GitHub Release -----------------------------------------------------

printf '%s\n' "${notes:-No changelog.d entries were added since ${current_tag:-the start}.}" > "$tmp_dir/notes.md"
if ! gh release create "$tag" --verify-tag --title "$tag" --notes-file "$tmp_dir/notes.md"; then
    die "creating the GitHub Release failed. The tag and images are fine. Create it by hand (gh release create $tag --verify-tag), then run: scripts/release.sh --redeploy $tag"
fi
log "GitHub Release $tag created"

check_packages "$tag"

if [ "$no_deploy" -eq 1 ]; then
    log "--no-deploy: stopping here. Deploy later with: scripts/release.sh --redeploy $tag"
    exit 0
fi

deploy_over_ssh "$tag"
