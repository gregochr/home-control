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
#      and checks that the Image workflow succeeded for that commit. If the checkout's scripts/release.sh is then not
#      the text that is running (the fast-forward replaced it, say), the checkout's one is started in its place, once,
#      with the same arguments and environment, before anything else happens;
#   2. creates the annotated tag vX.Y.Z on origin/main's commit and pushes that one tag;
#   3. watches the Image workflow's Publish jobs, one for each app, for the tag (the tag's run URL is printed first);
#   4. creates the GitHub Release, its notes built from the changelog.d entries added since the previous tag;
#   5. checks that ghcr.io/gregochr/home-control-<module>:vX.Y.Z is public, with an anonymous query to GHCR (curl);
#   6. over ssh, fetches compose.yaml, deploy.sh and config.example.yaml of that tag into /opt/home-control, and
#      watch.sh, backup.sh and their systemd units (into systemd/) when the tag has them (decided here, from the tag,
#      file by file), and runs ./deploy.sh vX.Y.Z there (config.yaml is never touched), then prints release.json, probes
#      ports 8781-8785 and says when an installed unit differs from the fetched one or a ping address is missing.
# The exit status of deploy.sh is this script's exit status for the deploy. It never runs sudo, never deletes or
# moves a tag, and puts no secret on a command line or into the ssh payload.
#
# Options:
#   --no-deploy       stop after the packages check (step 5). With --redeploy it resumes the release (Publish check,
#                     GitHub Release if missing, packages check) and stops before the deploy
#   --redeploy vX.Y.Z finish a release that stopped part way. It skips the version question and the Image check, and
#                     is safe to repeat: the tag must exist (on origin, or only here and then on a commit of
#                     origin/main, in which case it is pushed). Then the Publish check, the GitHub Release (only if
#                     it does not exist), the packages check and the deploy. The one command every failure message
#                     names. It does not move the checkout, so it refuses, before doing anything, when origin/main's
#                     scripts/release.sh is not the text that is running (an old script could silently leave out files
#                     of a newer tag); it says what to run
#   --yes             never wait out a private package: stop and say what to do. It never answers the version
#                     question (give VERSION for that)
#   --help            this text
#   VERSION           X.Y.Z or vX.Y.Z: skip the question. It must be greater than the current version
#
# Environment: HC_DEPLOY_HOST (default dockermacmini; an ssh destination), HC_MODULES (only if set: passed to
# deploy.sh, and then only those packages are checked), HC_POLL_INTERVAL (seconds between polls, default 5),
# HC_RUN_WAIT_TRIES (polls for the tag's Image run to appear, default 36). Redeploying a tag from before an app existed
# (--redeploy), such as admin-app or music-service: the apps a tag lacks are those with no service in its compose.yaml.
# Its compose.yaml and deploy.sh know nothing of them, so this script first stops and removes their containers on the
# host (docker compose rm -sf, against the host's current files), takes them out of release.json, and then deploys,
# checks and probes only the other apps. It says so in its output.
# Exit statuses of the deploy step: deploy.sh's own; 90 (the host's /opt/home-control is missing or not writable),
# 91 (fetching a file of the tag failed, nothing was replaced), 92 (a bad argument reached the host), 93 (another
# deploy holds the lock), 94 (a step of replacing the files failed, or the music folder that the tag's music-service
# mounts is missing and nothing was replaced; the message says what changed), 255 (ssh).
# ============================================================================

set -euo pipefail

# The text that is running and the arguments, taken before anything can change them: git replaces this file, bash goes
# on reading the old one, and the fast-forward below must not leave the old one in charge (restart_if_changed).
running_text=$(cat "$0" 2>/dev/null) || running_text=""
original_args=(${1+"$@"})
script_path="scripts/release.sh"
# Set only by restart_if_changed, to its process id, which exec keeps: a value left in the environment by anything else
# does not match, and does not stop the restart.
restarted=0
[ "${HC_RELEASE_RESTARTED:-}" != "$$" ] || restarted=1
unset HC_RELEASE_RESTARTED

host="${HC_DEPLOY_HOST:-dockermacmini}"
poll_interval="${HC_POLL_INTERVAL:-5}"
run_wait_tries="${HC_RUN_WAIT_TRIES:-36}"
workflow="image.yml"
registry="ghcr.io/gregochr"
# Copied to the host only when the tag has them (docs/STEP-7.md section 4). The host's script accepts these and no
# others: add a file in both places.
optional_files="scripts/watch.sh scripts/systemd/home-control-watch@.service scripts/systemd/home-control-watch@.timer
scripts/backup.sh scripts/systemd/home-control-backup@.service scripts/systemd/home-control-backup@.timer
scripts/systemd/home-control-backup-copy@.service scripts/systemd/home-control-backup-copy@.timer"
all_modules="sonos-service hue-service deck-adapter admin-app music-service"

no_deploy=0
assume_yes=0
redeploy=""
version_arg=""

tag_created=""
stage=""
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
        printf '\nrelease: the tag %s stays: it is never deleted or moved.\n' "$tag_created" >&2
        case "$stage" in
            push) printf 'release: it is only a local tag so far: the push failed. Fix the cause, then run this, which pushes it and carries on:\n' >&2 ;;
            publish) printf 'release: the Image workflow did not publish all the images. Re-run its failed jobs on GitHub, then run this, which carries on from there:\n' >&2 ;;
            release) printf 'release: the images are published but the GitHub Release is not made. Run this, which makes it and carries on:\n' >&2 ;;
            packages) printf 'release: the images are not all public. Fix that, then run this, which carries on from there:\n' >&2 ;;
            *) printf 'release: fix what failed (deploy.sh left the host as its output above says), then re-run only the rest, which is safe to repeat:\n' >&2 ;;
        esac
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
    [ -z "$version_arg" ] || die "--redeploy takes the tag itself, not a VERSION as well"
fi
[[ "$host" =~ ^[A-Za-z0-9][A-Za-z0-9._@-]*$ ]] || die "HC_DEPLOY_HOST '$host' is not a plain host name or user@host"
[[ "$poll_interval" =~ ^[0-9]+$ ]] || die "HC_POLL_INTERVAL must be a whole number of seconds"
[[ "$run_wait_tries" =~ ^[0-9]+$ ]] || die "HC_RUN_WAIT_TRIES must be a whole number"

# Only if the owner set HC_MODULES: the names are checked against the known modules, so they hold only [a-z-] words.
module_args=()
# The apps the tag being redeployed lacks, and how many Publish jobs its Image run has: one for each app it has.
lacking=()
read -ra every_module <<< "$all_modules"
publish_expected=${#every_module[@]}
if [ -n "${HC_MODULES:-}" ]; then
    for module in $HC_MODULES; do
        case " $all_modules " in
            *" $module "*) module_args+=("$module") ;;
            *) die "HC_MODULES names '$module', which is not one of: $all_modules" ;;
        esac
    done
fi

# --- tools ------------------------------------------------------------------

for tool in gh git ssh jq curl; do
    command -v "$tool" >/dev/null 2>&1 || die "$tool is not installed. Install it first (macOS: brew install $tool)"
done
git rev-parse --show-toplevel >/dev/null 2>&1 || die "not inside a git checkout of the repository"
cd "$(git rev-parse --show-toplevel)"

# --- versions ---------------------------------------------------------------

# The highest final tag on origin, vMAJOR.MINOR.PATCH, in version order. ls-remote runs on its own so that a network
# failure stops the script instead of looking like "no release yet"; only grep, which exits 1 on no match, may fail.
final_tags() {
    local tags
    tags=$(git ls-remote --tags --refs --sort=-v:refname origin 'v*') || die "could not list the tags on origin (network or auth?)"
    printf '%s\n' "$tags" | sed 's|.*refs/tags/||' \
        | { grep -E '^v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$' || true; }
}

latest_final_tag() {
    final_tags | sed -n 1p
}

# tag_before TAG: the highest final tag on origin that is lower than TAG (empty when there is none).
tag_before() {
    local candidate
    while IFS= read -r candidate; do
        [ -n "$candidate" ] || continue
        if ver_gt "${1#v}" "${candidate#v}"; then
            printf '%s\n' "$candidate"
            return 0
        fi
    done <<< "$(final_tags)"
    return 0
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
    local sha="$1" prev="$2" files file content heading category title line
    if [ -n "$prev" ]; then
        files=$(git diff --no-renames --name-only --diff-filter=A "$prev" "$sha" -- changelog.d) || die "could not list the changelog.d entries added since $prev"
    else
        files=$(git ls-tree -r --name-only "$sha" -- changelog.d) || die "could not list the changelog.d entries at $sha"
    fi
    while IFS= read -r file; do
        [[ "$file" =~ ^changelog\.d/[0-9]{8}-[^/]+\.md$ ]] || continue
        content=$(git show "$sha:$file") || die "could not read $file at $sha"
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
        printf '%s\t%s\n' "$category" "$title"
    done <<< "$files"
    return 0
}

# render_notes LINES: the lines grouped by category, as markdown. The usual categories come first, in a fixed order;
# any other category an entry uses (CI, Ops, Tests, ...) gets its own heading after them, in order of appearance, and
# a heading with no category is "Other". It returns 0 whatever the last comparison said.
render_notes() {
    local lines="$1" category title cat first=1 categories present
    categories=$(
        printf '%s\n' Added Changed Fixed Removed Docs
        printf '%s\n' "$lines" | awk -F'\t' 'BEGIN { n = split("Added Changed Fixed Removed Docs", k, " "); for (i = 1; i <= n; i++) known[k[i]] = 1 } NF > 1 && !($1 in known) && !seen[$1]++ { print $1 }'
    )
    present=$(printf '%s\n' "$lines" | cut -f1)
    while IFS= read -r category; do
        grep -q -F -x -- "$category" <<< "$present" || continue
        [ "$first" -eq 1 ] || printf '\n'
        first=0
        printf '### %s\n\n' "$category"
        while IFS=$'\t' read -r cat title; do
            if [ "$cat" = "$category" ]; then printf -- '- %s\n' "$title"; fi
        done <<< "$lines"
    done <<< "$categories"
    return 0
}

# --- the Image workflow -----------------------------------------------------

# await_image_for_sha SHA: succeeds once the Image workflow has succeeded for the commit; waits for one that is
# still running, and refuses when it failed or never ran.
await_image_for_sha() {
    local sha="$1" runs attempt id
    for attempt in 1 2 3; do
        runs=$(gh run list --workflow="$workflow" --commit "$sha" --branch main --event push --json databaseId,status,conclusion,url --limit 20) \
            || die "could not list the Image workflow runs (gh logged in? try: gh auth status)"
        if [ "$(jq '[.[] | select(.conclusion == "success")] | length' <<< "$runs")" -gt 0 ]; then
            log "the Image workflow succeeded for ${sha:0:7}"
            return 0
        fi
        id=$(jq -r '[.[] | select(.status != "completed")][0].databaseId // empty' <<< "$runs")
        if [ -n "$id" ]; then
            log "the Image workflow is still running for ${sha:0:7}: waiting for run $id ($(jq -r --arg id "$id" '[.[] | select((.databaseId | tostring) == $id)][0].url // "no url"' <<< "$runs"))"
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

ghcr_accept='application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json'

# package_state MODULE TAG: prints "public" or "private" (the token request itself may be refused with 401 or 403 for
# a private package, and that counts as private). The query is anonymous on purpose (a token from ghcr.io's
# token endpoint, no login): that is what the host will do. Anything other than a plain answer stops the script, so a
# network or tool error is never mistaken for "private" (which would send the owner round an endless wait).
package_state() {
    local module="$1" tag="$2" repo="gregochr/home-control-$1" token_code token code token_file="$tmp_dir/token.json"
    # No -f: GHCR may refuse the token request itself for a private package, and that is an answer, not an error.
    token_code=$(curl -sS -m 20 -o "$token_file" -w '%{http_code}' "https://ghcr.io/token?scope=repository:$repo:pull") \
        || die "could not reach ghcr.io for an anonymous pull token for $module (network?). That says nothing about whether the package is public"
    case "$token_code" in
        200) ;;
        401|403) printf 'private\n'; return 0 ;;
        404) die "ghcr.io has no package $registry/home-control-$module (HTTP 404 on the token request): did that module's Publish job push it? Look at the tag's Image run" ;;
        *) die "ghcr.io answered HTTP $token_code to the token request for $module, which this script does not understand" ;;
    esac
    jq -e . "$token_file" >/dev/null 2>&1 || die "ghcr.io's token answer for $module was not JSON"
    token=$(jq -r '.token // empty' "$token_file") || die "ghcr.io's token answer for $module could not be read"
    [ -n "$token" ] || die "ghcr.io answered 200 to the token request for $module but gave no token"
    code=$(curl -sS -m 20 -o /dev/null -w '%{http_code}' -I \
        -H "Authorization: Bearer $token" -H "Accept: $ghcr_accept" "https://ghcr.io/v2/$repo/manifests/$tag") \
        || die "the query to ghcr.io for $registry/home-control-$module:$tag failed (network?). That says nothing about whether the package is public"
    case "$code" in
        200) printf 'public\n' ;;
        401|403) printf 'private\n' ;;
        404) die "$registry/home-control-$module:$tag is not published (HTTP 404): did that module's Publish job push it? Look at the tag's Image run" ;;
        *) die "ghcr.io answered HTTP $code for $registry/home-control-$module:$tag, which this script does not understand" ;;
    esac
}

check_packages() {
    local tag="$1" missing module state checked answer
    stage="packages"
    read -ra checked <<< "$all_modules"
    [ "${#module_args[@]}" -eq 0 ] || checked=("${module_args[@]}")
    while :; do
        missing=""
        for module in "${checked[@]}"; do
            state=$(package_state "$module" "$tag")
            [ "$state" = "public" ] || missing="$missing$module"$'\n'
        done
        if [ -z "$missing" ]; then
            log "every image is public at $tag"
            return 0
        fi
        printf '\nrelease: these packages are private (a new package starts private):\n' >&2
        while IFS= read -r module; do
            [ -z "$module" ] || printf '  %s/home-control-%s:%s\n' "$registry" "$module" "$tag" >&2
        done <<< "$missing"
        printf 'Make each public: github.com, your profile, Packages, the package, Package settings, Change visibility, Public.\n' >&2
        if [ "$assume_yes" -eq 1 ]; then
            die "stopping rather than waiting (--yes). Make them public, then run: scripts/release.sh --redeploy $tag"
        fi
        printf 'Press Enter when done to check again, or q to stop: '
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
# HC_ROOT exists so the tests can run this text against a throwaway directory. It cannot be set over ssh: the
# environment is not forwarded unless ssh is configured with SendEnv or SetEnv, and this script passes only arguments.
# Its own exit statuses: 90 /opt/home-control is missing or not writable, 91 a file of the tag could not be fetched
# (nothing was replaced), 92 a bad argument, 93 another deploy holds the lock (nothing was touched), 94 a preparation
# step failed (the message says which files changed). Any other status is deploy.sh's, passed through.
remote_deploy_script() {
    cat <<'REMOTE'
set -euo pipefail
tmp=""
cleanup() { [ -z "$tmp" ] || rm -rf "$tmp"; }
trap cleanup EXIT
fail() { echo "release: $2" >&2; exit "$1"; }
# No step below is ever called as the left side of ||, && or an if: that would switch set -e off inside it. Every step
# that can fail is checked on its own line.
[ "$#" -ge 1 ] || fail 92 "no version argument"
version="$1"
shift
[[ "$version" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail 92 "bad version argument"
# The apps the tag lacks.
drop=()
# The files the tag has besides the three it always has, each by its path in the repository.
extras=()
while [[ "${1:-}" == --* ]]; do
    case "$1" in
        --drop=sonos-service|--drop=hue-service|--drop=deck-adapter|--drop=admin-app|--drop=music-service)
            drop+=("${1#--drop=}") ;;
        --file=scripts/watch.sh|--file=scripts/systemd/home-control-watch@.service|--file=scripts/systemd/home-control-watch@.timer|\
        --file=scripts/backup.sh|--file=scripts/systemd/home-control-backup@.service|--file=scripts/systemd/home-control-backup@.timer|\
        --file=scripts/systemd/home-control-backup-copy@.service|--file=scripts/systemd/home-control-backup-copy@.timer)
            extras+=("${1#--file=}") ;;
        *) fail 92 "bad option argument" ;;
    esac
    shift
done
for module in "$@"; do
    [[ "$module" =~ ^[a-z][a-z-]*$ ]] || fail 92 "bad module argument"
done
root="${HC_ROOT:-/opt/home-control}"
if [ ! -d "$root" ] || [ ! -w "$root" ]; then
    fail 90 "$root is missing or not writable by this user: it is the owner's one-time setup (docs/SETUP.md)"
fi
command -v flock >/dev/null 2>&1 || fail 90 "flock is not installed here (docs/SETUP.md): nothing was changed"
cd "$root" || fail 90 "cannot enter $root"
# The deploy lock, the one deploy.sh uses ($root/deploy.lock, flock on file descriptor 9), is taken BEFORE any file is
# replaced and held to the end, so a deploy that is already running never sees a mixed set of files. deploy.sh is told
# it is inherited (HC_DEPLOY_LOCK_FD) and verifies that, rather than taking the lock a second time.
exec 9>"$root/deploy.lock" || fail 90 "cannot open $root/deploy.lock"
flock -n 9 || fail 93 "another deploy is running (lock $root/deploy.lock): nothing was changed"
HC_DEPLOY_LOCK_FD=9
export HC_DEPLOY_LOCK_FD
base="https://raw.githubusercontent.com/gregochr/home-control/$version"
tmp=$(mktemp -d "$PWD/.release.XXXXXX") || fail 94 "could not make a temporary directory: nothing was replaced"
for file in compose.yaml:compose.yaml deploy.sh:scripts/deploy.sh config.example.yaml:config.example.yaml; do
    curl -fsSL -o "$tmp/${file%%:*}" "$base/${file#*:}" </dev/null || fail 91 "could not fetch ${file#*:} of $version: nothing was replaced"
done
for path in ${extras[@]+"${extras[@]}"}; do
    curl -fsSL -o "$tmp/${path##*/}" "$base/$path" </dev/null || fail 91 "could not fetch $path of $version: nothing was replaced"
done
chmod 0755 "$tmp/deploy.sh" || fail 94 "could not make the fetched deploy.sh executable: nothing was replaced"
for file in watch.sh backup.sh; do
    if [ -f "$tmp/$file" ]; then
        chmod 0755 "$tmp/$file" || fail 94 "could not make the fetched $file executable: nothing was replaced"
    fi
done
# The tag's music-service mounts the folder ./music. Its deploy.sh stops without it, but only after the files here have
# been replaced, so it is looked for now, before anything is removed or replaced. It is deployed when the tag has it and
# the modules passed here, if any, name it.
if grep -Eq '^  music-service:' "$tmp/compose.yaml" \
    && { [ "$#" -eq 0 ] || [[ " $* " == *" music-service "* ]]; } && [ ! -d "$root/music" ]; then
    fail 94 "$root/music is missing or not a folder, and $version's music-service mounts it: nothing was replaced, deploy.sh was not run. Make it first: mkdir -m 0755 $root/music (docs/SETUP.md, 'The music list')"
fi
if [ "${#drop[@]}" -gt 0 ]; then
    # The tag is from before these apps: its compose.yaml and deploy.sh know no such services, so their containers are
    # stopped and removed here, against the files that are still the current ones, and they leave release.json.
    echo "release: $version has no ${drop[*]}: stopping and removing what runs of them, and dropping them from release.json"
    present=()
    if [ -f compose.yaml ]; then
        for module in "${drop[@]}"; do
            if grep -Eq "^  $module:" compose.yaml; then present+=("$module"); fi
        done
    fi
    if [ "${#present[@]}" -gt 0 ]; then
        compose_args=(--project-directory "$root" -f compose.yaml)
        if [ -f compose.images.yaml ]; then compose_args+=(-f compose.images.yaml); fi
        docker compose "${compose_args[@]}" rm -sf "${present[@]}" </dev/null || fail 94 "could not stop and remove the containers of ${present[*]}: nothing was replaced, deploy.sh was not run"
    fi
    if [ -f release.json ]; then
        names=$(printf '%s\n' "${drop[@]}" | jq -R . | jq -c -s .) || fail 94 "could not list the apps to drop from release.json: nothing was replaced, deploy.sh was not run"
        jq --argjson drop "$names" 'reduce $drop[] as $m (.; del(.current.images[$m], .current.versions[$m], .previous.images[$m], .previous.versions[$m]))' release.json > "$tmp/release.json" </dev/null || fail 94 "could not drop ${drop[*]} from release.json: nothing was replaced, deploy.sh was not run"
        cp -p release.json release.json.previous || fail 94 "could not keep release.json as release.json.previous: nothing was replaced, deploy.sh was not run"
        mv -f "$tmp/release.json" release.json || fail 94 "could not replace release.json: deploy.sh was not run"
    fi
fi
for file in compose.yaml deploy.sh; do
    if [ -f "$file" ]; then
        cp -p "$file" "$file.previous" || fail 94 "could not keep $file as $file.previous: nothing was replaced, deploy.sh was not run"
    fi
done
# scripts/watch.sh is kept as watch.sh (backup.sh likewise), scripts/systemd/<unit> as systemd/<unit>.
for path in ${extras[@]+"${extras[@]}"}; do
    file="${path#scripts/}"
    if [[ "$file" == */* ]]; then
        mkdir -p "${file%/*}" || fail 94 "could not make ${file%/*}: nothing was replaced, deploy.sh was not run"
    fi
    if [ -f "$file" ]; then
        cp -p "$file" "$file.previous" || fail 94 "could not keep $file as $file.previous: nothing was replaced, deploy.sh was not run"
    fi
done
# They go first: a failure among them leaves compose.yaml and deploy.sh as they were.
moved=""
for path in ${extras[@]+"${extras[@]}"}; do
    file="${path#scripts/}"
    if ! mv -f "$tmp/${path##*/}" "$file"; then
        if [ -z "$moved" ]; then
            fail 94 "could not replace $file: nothing was replaced, deploy.sh was not run"
        fi
        fail 94 "could not replace $file: already the new ones: $moved. compose.yaml and deploy.sh are the old ones, deploy.sh was not run"
    fi
    moved="$moved${moved:+ }$file"
done
also=""
[ -z "$moved" ] || also=" Also already the new ones: $moved."
if ! mv -f "$tmp/compose.yaml" compose.yaml; then
    if [ -z "$moved" ]; then
        fail 94 "could not replace compose.yaml: nothing was replaced, deploy.sh was not run"
    fi
    fail 94 "could not replace compose.yaml: compose.yaml and deploy.sh are the old ones, deploy.sh was not run.$also"
fi
mv -f "$tmp/deploy.sh" deploy.sh || fail 94 "could not replace deploy.sh: compose.yaml IS the new one, deploy.sh is the old one and was not run. Put compose.yaml back: cd $root && mv compose.yaml.previous compose.yaml$also"
mv -f "$tmp/config.example.yaml" config.example.yaml || fail 94 "could not replace config.example.yaml: compose.yaml and deploy.sh ARE the new ones, deploy.sh was not run. Run it yourself, or put the old files back: cd $root && mv compose.yaml.previous compose.yaml && mv deploy.sh.previous deploy.sh$also"
if [ "$#" -gt 0 ]; then
    HC_MODULES="$*"
    export HC_MODULES
fi
rc=0
./deploy.sh "$version" </dev/null || rc=$?
if [ "$rc" -ne 0 ]; then
    echo "release: deploy.sh exited $rc. Its rollback uses the NEW compose.yaml. The files it replaced are kept as compose.yaml.previous and deploy.sh.previous in $root; to put them back: cd $root && mv compose.yaml.previous compose.yaml && mv deploy.sh.previous deploy.sh" >&2
fi
exit "$rc"
REMOTE
}

remote_after_script() {
    cat <<'REMOTE'
set -uo pipefail
root="${HC_ROOT:-/opt/home-control}"
if [ -r "$root/release.json" ] && jq -e . "$root/release.json" >/dev/null 2>&1; then
    jq -r '.current | "deployed release: \(.version)", ((.versions // {}) | to_entries[] | "  \(.key): \(.value)")' "$root/release.json"
else
    echo "release.json: not readable"
fi
# The watch and the backup (docs/STEP-7.md): their units are installed by the owner, once, so say when one is missing or
# is not the release's copy, and when there is no address to ping. None of this changes the exit status.
units="${HC_SYSTEMD_DIR:-/etc/systemd/system}"
# installed PREFIX SECTION UNIT...: what to say about each unit of the release.
installed() {
    local prefix="$1" section="$2" unit
    shift 2
    for unit in "$@"; do
        [ -f "$root/systemd/$unit" ] || continue
        if [ ! -f "$units/$unit" ]; then
            echo "$prefix: the unit $unit is not installed (docs/SETUP.md, '$section')"
        elif ! cmp -s "$root/systemd/$unit" "$units/$unit"; then
            echo "$prefix: the installed unit $unit differs from the release's: install it again (docs/SETUP.md, '$section')"
        fi
    done
}
# address PREFIX SECTION FILE: says when the ping address file is missing.
address() {
    if [ ! -e "$root/secrets/$3" ]; then
        echo "$1: the ping address is not set up ($root/secrets/$3 is missing; docs/SETUP.md, '$2')"
    fi
}
if [ -f "$root/watch.sh" ]; then
    installed watch "The watch" home-control-watch@.service home-control-watch@.timer
    address watch "The watch" hc-ping-url
fi
if [ -f "$root/backup.sh" ]; then
    installed backup "Backups" home-control-backup@.service home-control-backup@.timer \
        home-control-backup-copy@.service home-control-backup-copy@.timer
    address backup "Backups" hc-ping-url-backup
fi
status=0
modules="$*"
[ -n "$modules" ] || modules="sonos-service hue-service deck-adapter admin-app music-service"
for m in $modules; do
    case "$m" in
        sonos-service) port=8781 ;;
        hue-service) port=8782 ;;
        deck-adapter) port=8783 ;;
        admin-app) port=8784 ;;
        music-service) port=8785 ;;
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

# deploy_over_ssh TAG: the exit status of deploy.sh (or of the host's setup, or ssh) is this script's exit status for
# the step.
deploy_over_ssh() {
    local tag="$1" rc=0 after_rc=0
    stage="deploy"
    [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "internal error: '$tag' is not a version tag"
    log "deploying $tag on $host (output below is the host's)"
    local option_args=() path module
    for module in ${lacking[@]+"${lacking[@]}"}; do
        option_args+=("--drop=$module")
    done
    # Which of the optional files the tag has is decided here, from the tag: on the host a failed download cannot be
    # told from a file that never existed.
    for path in $optional_files; do
        if git cat-file -e "refs/tags/$tag:$path" 2>/dev/null; then
            option_args+=("--file=$path")
        fi
    done
    remote_deploy_script | ssh "$host" bash -s -- "$tag" ${option_args[@]+"${option_args[@]}"} ${module_args[@]+"${module_args[@]}"} || rc=$?
    case "$rc" in
        0) ;;
        255) printf 'release: ERROR: ssh itself failed (exit 255): is Tailscale up, and does %s resolve? Try: ssh %s true\n' "$host" "$host" >&2 ;;
        90) printf 'release: ERROR: /opt/home-control on %s is missing or not writable by the deploy user (exit 90): the owner'"'"'s one-time setup, docs/SETUP.md. Nothing was changed\n' "$host" >&2 ;;
        91) printf 'release: ERROR: the host could not fetch the files of %s from GitHub (exit 91). Nothing on the host was replaced\n' "$tag" >&2 ;;
        92) printf 'release: ERROR: the host rejected an argument (exit 92): a bug in this script\n' >&2 ;;
        93) printf 'release: ERROR: another deploy is running on %s (exit 93). Nothing on the host was changed. Wait for it, then run: scripts/release.sh --redeploy %s\n' "$host" "$tag" >&2 ;;
        94) printf 'release: ERROR: the host could not prepare the new files (exit 94). Its message above says which files, if any, were replaced; deploy.sh was not run\n' >&2 ;;
        *) printf 'release: ERROR: deploy.sh on %s failed with exit status %s: it stopped or rolled back; read its output above and docs/FIRST-DEPLOY.md. The host'"'"'s previous compose.yaml and deploy.sh are kept as *.previous\n' "$host" "$rc" >&2 ;;
    esac
    log "what the host reports now:"
    remote_after_script | ssh "$host" bash -s -- ${module_args[@]+"${module_args[@]}"} || after_rc=$?
    if [ "$rc" -eq 0 ] && [ "$after_rc" -ne 0 ]; then
        printf 'release: ERROR: deploy.sh succeeded but a service is not answering on its port (see above).\n' >&2
        return 1
    fi
    return "$rc"
}

# --- the rest of a release --------------------------------------------------

# await_publish TAG SHA: the tag's Image run must have run every Publish job to success.
await_publish() {
    local tag="$1" sha="$2" run_id run_url run_json publish_total publish_ok
    stage="publish"
    log "waiting for the Image workflow of the tag"
    run_id=$(await_tag_run "$tag" "$sha")
    run_url=$(gh run view "$run_id" --json url --jq .url || true)
    log "watching run $run_id: ${run_url:-no url}"
    if ! gh run watch "$run_id" --exit-status >/dev/null; then
        die "the Image workflow failed for $tag: ${run_url:-run $run_id}. Re-run the failed jobs there"
    fi
    run_json=$(gh run view "$run_id" --json url,jobs) || die "could not read the Image workflow run $run_id"
    publish_total=$(jq '[.jobs[] | select(.name | startswith("Publish"))] | length' <<< "$run_json")
    publish_ok=$(jq '[.jobs[] | select((.name | startswith("Publish")) and .conclusion == "success")] | length' <<< "$run_json")
    if [ "$publish_total" -ne "$publish_expected" ] || [ "$publish_ok" -ne "$publish_expected" ]; then
        die "$publish_ok of $publish_total Publish jobs succeeded ($publish_expected expected): $(jq -r .url <<< "$run_json"). Re-run the failed jobs there"
    fi
    log "all $publish_expected Publish jobs succeeded"
}

# ensure_release TAG SHA PREV: the GitHub Release, made only if there is none, its notes from the changelog.d entries
# added since PREV.
ensure_release() {
    local tag="$1" sha="$2" prev="$3" entries
    stage="release"
    if gh release view "$tag" >/dev/null 2>&1; then
        log "the GitHub Release $tag already exists: leaving it as it is"
        return 0
    fi
    entries=$(entry_lines "$sha" "$prev")
    render_notes "$entries" > "$tmp_dir/notes.md"
    [ -s "$tmp_dir/notes.md" ] || printf 'No changelog.d entries were added since %s.\n' "${prev:-the start}" > "$tmp_dir/notes.md"
    gh release create "$tag" --verify-tag --title "$tag" --notes-file "$tmp_dir/notes.md" \
        || die "creating the GitHub Release failed. The tag and images are fine"
    log "GitHub Release $tag created"
}

# finish_release TAG SHA PREV: everything after the tag is on origin. Safe to repeat.
finish_release() {
    local tag="$1" sha="$2" prev="$3"
    await_publish "$tag" "$sha"
    ensure_release "$tag" "$sha" "$prev"
    check_packages "$tag"
    if [ "$no_deploy" -eq 1 ]; then
        log "--no-deploy: stopping here. Deploy later with: scripts/release.sh --redeploy $tag"
        exit 0
    fi
    deploy_over_ssh "$tag"
}

# --- the script itself ------------------------------------------------------

# restart_if_changed: the checkout is at origin/main; if its copy of this script is not the text that is running, run
# that one instead. Nothing has been asked, tagged or sent yet. exec runs no EXIT trap, so the temporary directory is
# removed here; stdin stays as it is.
restart_if_changed() {
    local latest
    latest=$(cat "$script_path") || die "origin/main has no readable $script_path, so this script cannot tell whether it is current. Nothing was tagged"
    [ "$latest" != "$running_text" ] || return 0
    [ "$restarted" -eq 0 ] || die "$script_path changed again after this script was restarted (did a merge land just now?). Nothing was tagged: run it again"
    log "$script_path is not the text that was started: starting the checkout's one in its place"
    rm -rf "$tmp_dir"
    HC_RELEASE_RESTARTED=$$ exec "$BASH" "$PWD/$script_path" ${original_args[@]+"${original_args[@]}"}
}

# require_current_script TAG: for --redeploy, which leaves the checkout where it is: refuses unless the running text is
# origin/main's.
require_current_script() {
    local latest
    latest=$(git show "origin/main:$script_path") || die "could not read $script_path of origin/main. Nothing was done"
    [ "$latest" = "$running_text" ] \
        || die "origin/main has a different $script_path from the one running, which could leave out files of a release. Nothing was done. Bring the checkout up to date, then run it again: git switch main && git pull --ff-only origin main && $script_path --redeploy $1"
}

# --- resume -----------------------------------------------------------------

tmp_dir=$(mktemp -d)

if [ -n "$redeploy" ]; then
    notify_on=1
    log "finishing the release $redeploy (the version question and the Image check are skipped)"
    git fetch origin main --tags || die "git fetch failed (network or auth?)"
    require_current_script "$redeploy"
    if ! git rev-parse -q --verify "refs/tags/$redeploy^{commit}" >/dev/null; then
        die "the tag $redeploy exists neither here nor on origin, so there is nothing to finish. A release is made with scripts/release.sh and no arguments"
    fi
    tag_sha=$(git rev-parse "refs/tags/$redeploy^{commit}")
    # An app with no service in the tag's compose.yaml is from after the tag: the tag's deploy.sh cannot deploy, check or
    # remove it. The host stops and removes its container first, and only the other apps are deployed and checked.
    if tag_compose=$(git show "refs/tags/$redeploy:compose.yaml" 2>/dev/null); then
        for module in $all_modules; do
            grep -Eq "^  $module:" <<< "$tag_compose" || lacking+=("$module")
        done
    fi
    if [ "${#lacking[@]}" -gt 0 ]; then
        publish_expected=$((publish_expected - ${#lacking[@]}))
        kept=()
        if [ "${#module_args[@]}" -eq 0 ]; then
            read -ra module_args <<< "$all_modules"
        fi
        for module in "${module_args[@]}"; do
            [[ " ${lacking[*]} " == *" $module "* ]] || kept+=("$module")
        done
        # An empty list would reach the tag's deploy.sh as "everything".
        [ "${#kept[@]}" -gt 0 ] || die "HC_MODULES names only apps that $redeploy does not have (${lacking[*]}). Nothing was done"
        module_args=("${kept[@]}")
        log "$redeploy has no ${lacking[*]} in its compose.yaml: the host will stop and remove their containers and drop them from release.json first, and only ${module_args[*]} are deployed and checked"
    fi
    tag_created="$redeploy"
    if ! tag_on_origin "$redeploy"; then
        git merge-base --is-ancestor "$tag_sha" origin/main \
            || die "the tag $redeploy exists only here, and its commit is not on origin/main, so it is not pushed. This script never moves a tag: look at it by hand"
        stage="push"
        log "$redeploy exists only here, on a commit of origin/main: pushing that tag"
        git push origin "refs/tags/$redeploy" || die "pushing the tag failed"
    fi
    finish_release "$redeploy" "$tag_sha" "$(tag_before "$redeploy")"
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
restart_if_changed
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

message="Release $tag"
if [ -n "$entries" ]; then
    message="$message"$'\n\n'"$(while IFS=$'\t' read -r cat title; do printf -- '- %s: %s\n' "$cat" "$title"; done <<< "$entries")"
fi

log "tagging $tag on $(git log -1 --oneline "$target") and pushing only that tag"
git tag -a "$tag" -m "$message" "$target"
tag_created="$tag"
stage="push"
git push origin "refs/tags/$tag" || die "pushing the tag failed"

finish_release "$tag" "$target" "$current_tag"
