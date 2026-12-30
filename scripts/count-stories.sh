#!/bin/bash
# ============================================================================
# The one count of the random stories of sonos-service: every run there is, from the result each run writes for a
# machine (StoryRun) and from surefire's XML report. Nothing is taken from Maven's text, and the number is quoted from
# here only.
#
# Usage: count-stories.sh                     every run, with totals
#        count-stories.sh --sign [--release NAME:SEED ...]
#                                             the same, and writes the signed file from it, to commit alone
#        count-stories.sh --run NAME          one run: says PART and gives no total
#        count-stories.sh --run NAME --seed N one story of one run: says PART
#
# Exit 0: every story played, none red, every test green, on a clean tree. Exit 1: every story played, but a story is
# red, a limit is broken, a proof missing or the tree dirty, each by name. Exit 2: a story crashed, the build or the
# tool failed, a run is missing, short or not of this start, the commit or tree changed during the run, the signed
# count of a full count is missing or wrong, or a test says other than the script of a limit; then NO total is printed.
#
# An unapproved excuse never lowers a count. An excuse is APPROVED for a story only where the signed file holds that run,
# seed and name. A story that is not red but has an excuse that isn't approved is HELD, and counted as red, if it was
# red in the signed count or the name is over its ceiling in that run (or has none). The signed file holds the ceilings
# too: one that differs from the code's is named, and the lower one is used (none signed: 0). While the signed file
# lists a story as red, no excuse of it is approved.
#
# The signed commit must exist and be an ancestor. Every file that decides a verdict and has changed since it is
# listed, and the total line says so; the one commit that wrote the signed file, and nothing else, is no change. The
# ids of this script and the signed file are printed. An edit of both can't be shown from here: compare the ids.
#
# Only --sign writes the signed file, from a full count of a clean tree: a held story is written as red, with its old
# check, and its unapproved excuse is not written. A real cure of a story that was red and excused is held by that
# rule for good, so it is released by name: --release run:seed, as often as needed, by whoever has read the trace.
# The story then loses its red line, keeps its approved excuse and is written as "released". It is refused for a
# story that is red now, was not red in the signed file, or has no excuse the signed file holds for it.
#
# It compares the excuses with their ceilings itself. It takes no seeds, faults or Maven arguments from outside for a
# full count, nor from the environment. Run it under whatever lock builds need.
# ============================================================================
set -u -o pipefail

# Nothing from outside reaches git or Maven: no options, no rc file.
unset JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS
for name in $(compgen -e); do
    case "$name" in GIT_* | MAVEN_* | MVNW_*) unset "$name" ;; esac
done
export MAVEN_SKIP_RC=1

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MODULE="$ROOT/sonos-service"
RESULTS="$MODULE/target/story-counts"
LOG="$MODULE/target/count-stories.log"
# The last count the reviewer signed, by seed. It changes only with a sign-off.
SIGNED="$ROOT/scripts/count-stories.signed"
XML="$MODULE/target/surefire-reports/TEST-org.gregochr.home.sonos.command.RandomStoryTest.xml"

# The runs there are, with what each plays and by which test. They stand here, so a run that is missing, renamed or
# shortened shows. PROOFS are the faults, put in on purpose, that a targeted run must each show red before its zero
# counts. KINDS are the events that the inside run must make cross a decision, FLOOR times each.
# PROVES lists for each fault the check that a seed must be red by to prove it.
RUNS="main:4000:noStoryBreaksTheThreeChecks:
stale:400:noStoryOfAStaleCallBreaksTheFourChecks:stale-call-undone,landing-not-ours
release:4000:noStoryFullOfReleasesBreaksTheFourChecks:release-forgotten,release-undone,left-over-ignored
self:400:noStoryOfAStationThatStopsByItselfBreaksTheFourChecks:self-stop-undone
inside:400:noStoryOfLateStampsBreaksTheFourChecks:arrival-order,stale-leave,offline-dated-late,late-judged,not-asked-again,heir-leads-late"
PROVES="stale-call-undone:2,landing-not-ours:4,release-forgotten:4,release-undone:2,left-over-ignored:4,\
self-stop-undone:2,arrival-order:2,stale-leave:4,offline-dated-late:4,late-judged:2,not-asked-again:4,\
heir-leads-late:4"
KINDS="inside:Seen,Offline,SoundBegins,Judged,Joined,Regrouped,Check"
FLOOR=20
# The files that decide a verdict (section 16), under the tests of the command package.
TESTS="sonos-service/src/test/java/org/gregochr/home/sonos/command"
JUDGE="scripts/count-stories.sh scripts/test/count-stories.test.sh"
for name in Checks Excuses Weights Diary DiaryPress DiaryState Act Household HouseholdDeck HouseholdSpeakers \
    HouseholdWorld ShellWorld EveningRoom EveningShell Book RandomStoryTest Story StoryRun; do
    JUDGE="$JUDGE $TESTS/$name.java"
done
JUDGE="$JUDGE sonos-service/src/test/java/org/gregochr/home/sonos/evening/Evening.java"
JUDGE="$JUDGE pom.xml sonos-service/pom.xml .mvn"

usage() {
    echo "usage: count-stories.sh [--sign [--release NAME:N ...] | --run NAME [--seed N]]" >&2
    exit 2
}

only_run=""
only_seed=""
sign=""
release=""
while [ $# -gt 0 ]; do
    case "$1" in
        --run) [ $# -ge 2 ] || usage; only_run="$2"; shift 2 ;;
        --seed) [ $# -ge 2 ] || usage; only_seed="$2"; shift 2 ;;
        --sign) sign=1; shift ;;
        --release)
            [ $# -ge 2 ] || usage
            printf '%s\n' "$2" | grep -qx '[a-z][a-z]*:[0-9][0-9]*' || usage
            release="$release $2"
            shift 2
            ;;
        *) usage ;;
    esac
done
[ -z "$sign" ] || [ -z "$only_run$only_seed" ] || usage
[ -z "$release" ] || [ -n "$sign" ] || usage
wanted="$RUNS"
test_filter="RandomStoryTest"
if [ -n "$only_run" ]; then
    wanted=$(printf '%s\n' "$RUNS" | grep "^${only_run}:") || usage
    test_filter="RandomStoryTest#$(printf '%s' "$wanted" | cut -d: -f3)"
fi
if [ -n "$only_seed" ]; then
    [ -n "$only_run" ] || usage
    case "$only_seed" in *[!0-9]*) usage ;; esac
fi

head_now() { git -C "$ROOT" rev-parse HEAD; }
status_now() { git -C "$ROOT" status --porcelain --untracked-files=all; }
# What the tree holds beyond the commit: the changes themselves, not only which paths have any.
content_now() {
    (
        cd "$ROOT" || exit 1
        git status --porcelain --untracked-files=all || exit 1
        git diff HEAD --binary || exit 1
        git ls-files --others --exclude-standard -z | xargs -0 cksum
    ) | cksum
}

commit_before=$(head_now) || { echo "count-stories: not a git repository: $ROOT" >&2; exit 2; }
tree_before=$(status_now) || { echo "NO COUNT: git status failed" >&2; exit 2; }
content_before=$(content_now) || { echo "NO COUNT: the tree cannot be read" >&2; exit 2; }
# A source that git is told not to look at would be counted unseen: refused.
marked=$(git -C "$ROOT" ls-files -v) || { echo "NO COUNT: git ls-files failed" >&2; exit 2; }
# (No grep -q here: it stops early, printf dies of the closed pipe, and pipefail then says nothing was found.)
if printf '%s\n' "$marked" | grep '^[a-zS]' > /dev/null; then
    echo "NO COUNT: files are hidden from git status (assume-unchanged or skip-worktree)" >&2
    exit 2
fi
unseen=$(git -C "$ROOT" ls-files --others --ignored --exclude-standard) \
    || { echo "NO COUNT: git ls-files failed" >&2; exit 2; }
if printf '%s\n' "$unseen" | grep '\(^\|/\)src/' | grep -v '\(^\|/\)\.DS_Store$' > /dev/null; then
    echo "NO COUNT: ignored files under src" >&2
    exit 2
fi
start="$(date +%s)$$"
if [ -n "$sign" ] && [ -n "$tree_before" ]; then
    echo "NO COUNT: a dirty tree is not signed" >&2
    exit 2
fi

rm -rf "$RESULTS" "$XML"
mkdir -p "$MODULE/target"
extra=""
if [ -n "$only_seed" ]; then
    extra="-Dstories.only=$only_seed"
fi
# shellcheck disable=SC2086 # extra is empty or one word made of digits
(cd "$ROOT" && ./mvnw -B -pl sonos-service -am test-compile surefire:test -Djacoco.skip -Dcheckstyle.skip \
    -Dspotbugs.skip -Dmaven.main.skip=false -Dmaven.test.skip=false -Dsurefire.failIfNoSpecifiedTests=false \
    "-Dtest=$test_filter" "-Dstories.start=$start" \
    $extra) > "$LOG" 2>&1
build=$?

commit_after=$(head_now)
content_after=$(content_now)

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# What surefire says each test came to: one line "name pass|failure|error|skipped".
: > "$work/tests"
if [ -f "$XML" ]; then
    awk '
        function flush() { if (name != "") print name, came; name = "" }
        /^[ \t]*<testcase / {
            flush()
            name = match($0, /[ \t]name="[^"]*"/) ? substr($0, RSTART + 7, RLENGTH - 8) : "?"
            came = "pass"
            next
        }
        /^[ \t]*<failure[ >\/]/ { came = "failure" }
        /^[ \t]*<error[ >\/]/ { came = "error" }
        /^[ \t]*<skipped[ >\/]/ { came = "skipped" }
        /^[ \t]*<\/testsuite>/ { flush() }
        END { flush() }
    ' "$XML" > "$work/tests"
fi

signed_there=0
if [ -f "$SIGNED" ]; then
    cp "$SIGNED" "$work/signed"
    signed_there=1
else
    : > "$work/signed"
fi
# What decides a verdict and has changed since the signed count, whose commit must be one this head comes from.
: > "$work/judge"
signed_commit=$(awk -F'\t' '$1 == "signed" { print $2; exit }' "$work/signed")
if [ -n "$signed_commit" ]; then
    # A hash, and the commit it is the start of: never HEAD, a branch or a tag.
    full=$(git -C "$ROOT" rev-parse --verify --quiet "$signed_commit^{commit}")
    case "$signed_commit" in
        *[!0-9a-f]* | ??????? | ?????? | ????? | ????) named="" ;;
        *) named=yes ;;
    esac
    if [ -z "$named" ] || { [ -n "$full" ] && [ "${full#"$signed_commit"}" = "$full" ]; }; then
        echo "NO COUNT: the signed count names no commit by its hash: $signed_commit" >&2
        exit 2
    fi
    if ! git -C "$ROOT" merge-base --is-ancestor "$signed_commit^{commit}" HEAD 2> /dev/null; then
        echo "NO COUNT: the signed commit $signed_commit is not one this head comes from" >&2
        exit 2
    fi
    # shellcheck disable=SC2086 # names without blanks
    git -C "$ROOT" diff --name-only "$signed_commit" -- $JUDGE > "$work/judge" \
        || { echo "NO COUNT: git diff failed" >&2; exit 2; }
    # The signed file is written after the commit it names: that one commit, of that file alone, is the signing.
    signed_path="scripts/count-stories.signed"
    since=$(git -C "$ROOT" log --format=%H "$signed_commit..HEAD" -- "$signed_path") \
        || { echo "NO COUNT: git log failed" >&2; exit 2; }
    signing=""
    if [ -n "$since" ] && [ "$(printf '%s\n' "$since" | wc -l)" -eq 1 ]; then
        signing=$(git -C "$ROOT" show --name-only --format= "$since")
    fi
    if { [ -n "$since" ] && [ "$signing" != "$signed_path" ]; } \
        || ! git -C "$ROOT" diff --quiet HEAD -- "$signed_path"; then
        echo "$signed_path" >> "$work/judge"
    fi
fi
printf '%s\n' "$wanted" > "$work/wanted"
printf '%s\n' "$RUNS" > "$work/runs"
: > "$work/found"
files=""
if [ -d "$RESULTS" ]; then
    for f in "$RESULTS"/*; do
        [ -e "$f" ] || continue
        name=$(basename "$f" .tsv)
        printf '%s\n' "$name" >> "$work/found"
        if grep -q "^${name}:" "$work/wanted"; then
            files="$files $name"
        fi
    done
fi

first="count-stories: commit $commit_before"
if [ -n "$tree_before" ]; then
    first="$first, tree DIRTY ($(printf '%s\n' "$tree_before" | wc -l | tr -d ' ') paths)"
else
    first="$first, tree clean"
fi
if [ -n "$only_run" ]; then
    first="PART, no total: run $only_run${only_seed:+ seed $only_seed}; $first"
fi
echo "$first"
ids="count-stories.sh $(git -C "$ROOT" hash-object "$ROOT/scripts/count-stories.sh" | cut -c1-8)"
[ ! -f "$SIGNED" ] || ids="$ids, count-stories.signed $(git -C "$ROOT" hash-object "$SIGNED" | cut -c1-8)"
echo "ids: $ids"

changed=""
[ "$commit_before" = "$commit_after" ] || changed="the commit changed during the run ($commit_after)"
[ "$content_before" = "$content_after" ] || changed="${changed:+$changed; }the tree changed during the run"

inputs=()
for name in $files; do
    inputs+=("$RESULTS/$name.tsv")
done

awk -v release="$release" -v sign_to="${sign:+$work/newly-signed}" -v head_commit="$commit_before" -v start="$start" -v build="$build" -v changed="$changed" -v part="$only_run" -v seed="$only_seed" \
    -v log_file="$LOG" -v signed_there="$signed_there" -v dirty="${tree_before:+1}" -v kind_list="$KINDS" \
    -v floor="$FLOOR" -v prove_list="$PROVES" '
    function fatal(what) { fatals[++nfatal] = what }
    function broken(what) { breaks[++nbroken] = what }
    # The ceiling that counts: the one in the code, never above the signed one; none signed or none listed is 0.
    function in_force(r, name,    most) {
        most = ((r, name) in signed_ceiling) ? signed_ceiling[r, name] + 0 : 0
        if (!((r, name) in ceiling)) return 0
        return ceiling[r, name] + 0 < most ? ceiling[r, name] + 0 : most
    }
    # A limit the script finds broken: the test of that run must say the same, and nothing else.
    function limit(r, what) {
        broken(r ": " what)
        computed[r, what] = 1
    }
    BEGIN {
        nproves = split(prove_list, w, ",")
        for (i = 1; i <= nproves; i++) { split(w[i], p, ":"); by_check[p[1]] = p[2] }
        split(kind_list, kl, ":")
        nkinds = split(kl[2], w, ",")
        for (i = 1; i <= nkinds; i++) { kind_name[i] = w[i]; is_kind[kl[1], w[i]] = 1 }
        kind_run = kl[1]
    }
    FILENAME == ARGV[1] {
        split($0, w, ":"); order[++nruns] = w[1]; planned[w[1]] = w[2]; test_of[w[1]] = w[3]
        needs[w[1]] = split(w[4], p, ",")
        for (i = 1; i <= needs[w[1]]; i++) { is_fault[w[1], p[i]] = 1; fault_of[w[1], i] = p[i] }
        is_run[w[1]] = 1
        known_test[w[3]] = w[1]
        next
    }
    FILENAME == ARGV[2] { split($0, w, ":"); want[w[1]] = 1; next }
    FILENAME == ARGV[3] {
        if (!($1 in want)) fatal("an unknown run has written a result: " $1)
        written[$1] = 1
        next
    }
    FILENAME == ARGV[4] {
        if (!($1 in known_test)) { fatal("an unknown test ran: " $1); next }
        came[known_test[$1]] = $2
        next
    }
    FILENAME == ARGV[6] { judge[++njudge] = $0; next }
    FILENAME == ARGV[5] {
        split($0, s, "\t")
        if (s[1] == "signed") { signed_at = s[2]; signed_red = s[3] }
        else if (s[1] == "ceiling") {
            if (!(s[2] in is_run)) fatal("the signed count names a run that is not: " s[2])
            if (s[3] !~ /^[0-9]+$/) fatal("the signed count has a ceiling that is no number: " s[2] " " s[4])
            if ((s[2], s[4]) in signed_ceiling) fatal("the signed count has a ceiling twice: " s[2] " " s[4])
            signed_ceiling[s[2], s[4]] = s[3]
        }
        else if (s[1] == "released") {
            # What one signing released, kept for whoever reads the change.
            if (!(s[2] in is_run)) fatal("the signed count names a run that is not: " s[2])
            else if ((s[2], s[3] + 0) in kept_release) fatal("the signed count releases a seed twice: " s[2] " " s[3])
            kept_release[s[2], s[3] + 0] = s[4] "\t" s[5]
        }
        else if (s[1] == "red" || s[1] == "excused") {
            if (!(s[2] in is_run)) fatal("the signed count names a run that is not: " s[2])
            if (s[3] !~ /^[0-9]+$/ || s[3] + 0 >= planned[s[2]] + 0)
                fatal("the signed count has a seed out of range: " s[2] " " s[3])
            if (s[1] == "red") {
                if ((s[2], s[3] + 0) in was_red) fatal("the signed count has a seed twice: " s[2] " " s[3])
                was_red[s[2], s[3] + 0] = s[4]; signed_lines++
            } else {
                if ((s[2], s[3] + 0, s[4]) in was_excused)
                    fatal("the signed count has an excuse twice: " s[2] " " s[3] " " s[4])
                was_excused[s[2], s[3] + 0, s[4]] = 1; signed_count[s[4], s[2]]++; names[s[4]] = 1
            }
        }
        else if ($0 !~ /^#/) fatal("the signed count has a line that cannot be read: " $0)
        next
    }
    FNR == 1 { run = FILENAME; sub(/^.*\//, "", run); sub(/\.tsv$/, "", run); lines = 0 }
    {
        n = split($0, f, "\t")
        lines++
        if (ended[run]) { fatal(run ": lines after its end line"); next }
        if (lines == 1) { if ($0 != "count-stories\t1") fatal(run ": not a result of form 1"); next }
        if (f[1] == "run") { if (f[2] != run) fatal(run ": says it is run " f[2]) }
        else if (f[1] == "start") { if (f[2] != start) fatal(run ": not written for this start (" f[2] ")"); started[run] = 1 }
        else if (f[1] == "planned") {
            if (f[2] != planned[run]) fatal(run ": planned " f[2] " stories, not " planned[run])
            stated[run] = 1
        }
        else if ((f[1] == "story" && n == 2) || (f[1] == "crash" && n == 3)) {
            if (f[2] !~ /^[0-9]+$/ || f[2] + 0 >= planned[run] + 0) fatal(run ": a seed out of range: " f[2])
            else if ((run, f[2] + 0) in seen) fatal(run ": seed " f[2] " twice")
            else {
                seen[run, f[2] + 0] = 1
                if (f[1] == "crash") { crashed[run]++; fatal(run ": seed " f[2] " crashed: " f[3]) }
                else played[run]++
            }
        }
        else if (f[1] == "red" && n == 4) {
            if ((run, f[2] + 0) in now_red) fatal(run ": seed " f[2] " red twice")
            red[run]++; bycheck[run, f[3]]++; reds[++nred] = run " " f[4]
            now_red[run, f[2] + 0] = f[3]
        }
        else if (f[1] == "excused" && n == 3) {
            if (f[2] !~ /^[0-9]+$/ || (run, f[2] + 0, f[3]) in now_excused)
                fatal(run ": an excuse twice or of no seed: " f[2] " " f[3])
            excused[f[3], run]++; names[f[3]] = 1; excuses[++nexcused] = run " seed " f[2] ": " f[3]
            now_excused[run, f[2] + 0, f[3]] = 1
            if (!((run, f[2] + 0) in touched)) { touched[run, f[2] + 0] = 1; ntouched[run]++ }
            if (!((run, f[2] + 0, f[3]) in was_excused)) {
                newly_run[++nnewly] = run; newly_seed[nnewly] = f[2] + 0; newly[nnewly] = run " seed " f[2] ": " f[3]
            }
        }
        else if (f[1] == "ceiling" && n == 3) ceiling[run, f[2]] = f[3]
        else if (f[1] == "fault" && n == 2) { claimed[run, f[2]] = 1; nclaimed[run]++ }
        else if (f[1] == "kind" && n == 3) {
            if (!((run, f[2]) in is_kind)) fatal(run ": an unknown kind: " f[2])
            kinds[run] = kinds[run] "\n  " run " crossed " f[2] ": " f[3]; crossed[run, f[2]] = f[3]
        }
        else if (f[1] == "proof" && n == 4) {
            if (!((run, f[2]) in is_fault)) fatal(run ": an unknown fault: " f[2])
            else if (f[3] !~ /^[0-9]+$/ || f[3] + 0 >= planned[run] + 0) fatal(run ": a proof of no seed: " f[2])
            else if (f[4] !~ /^check [1-4]$/ || index(by_check[f[2]], substr(f[4], 7)) == 0)
                fatal(run ": " f[2] " is not shown by " (f[4] == "" ? "nothing" : f[4]))
            else {
                proof_seed[++nproofs] = run SUBSEP (f[3] + 0) SUBSEP f[2]
                if (!((run, f[2]) in proven)) { proven[run, f[2]] = 1; shown[run]++ }
            }
            kinds[run] = kinds[run] "\n  " run " shown red by " f[2] ": seed " f[3] ", " f[4]
        }
        else if (f[1] == "end" && n == 2 && f[2] == run) ended[run] = 1
        else fatal(run ": a line that cannot be read: " $0)
    }
    END {
        if (changed != "") fatal(changed)
        if (part == "" && !signed_there) fatal("there is no signed count")
        else if (signed_there && signed_at == "") fatal("the signed count does not say what it is of")
        else if (signed_there && signed_red + 0 != signed_lines + 0)
            fatal("the signed count says " signed_red + 0 " red and holds " signed_lines + 0)
        for (k in now_red) {
            split(k, p, SUBSEP)
            if (!((p[1], p[2] + 0) in seen)) fatal(p[1] ": a red seed that did not end: " p[2])
        }
        for (i = 1; i <= nproofs; i++) {
            split(proof_seed[i], p, SUBSEP)
            if (!((p[1], p[2] + 0) in seen)) fatal(p[1] ": " p[3] " is proven by a seed that did not end: " p[2])
            else if ((p[1], p[2] + 0) in now_red) fatal(p[1] ": " p[3] " is proven by a seed that is red: " p[2])
        }
        for (k in now_excused) {
            split(k, p, SUBSEP)
            if (!((p[1], p[2] + 0) in seen)) fatal(p[1] ": an excuse for a seed that did not end: " p[2])
        }
        for (i = 1; i <= nruns; i++) {
            r = order[i]
            if (!(r in want)) continue
            if (!(r in written)) { fatal(r ": no result (the run is missing)"); continue }
            if (!started[r] || !stated[r]) fatal(r ": no start or no planned line")
            if (!ended[r]) fatal(r ": no end line (cut off)")
            need = seed == "" ? planned[r] : 1
            all = played[r] + crashed[r]
            if (all != need) fatal(r ": " all + 0 " of " need " stories ended")
            bad = red[r] + nclaimed[r] > 0 || crashed[r] > 0
            if (!(r in came)) fatal(r ": surefire has no result for its test")
            else if (came[r] == "skipped") fatal(r ": its test was skipped")
            else if (came[r] == "error") fatal(r ": its test ended in an error")
            else if (came[r] == "failure" && !bad) fatal(r ": its test failed with nothing red to show for it")
            else if (came[r] == "pass" && bad) fatal(r ": its test passed with something red")
            if (came[r] == "failure") failures++
        }
        for (i = 1; i <= nruns; i++) {
            r = order[i]
            if (!(r in want)) continue
            if (r == "main" && seed == "" && ntouched[r] + 0 > int(planned[r] / 20))
                limit(r, "stories with any excuse: " ntouched[r] ", at most 5 in 100 (" int(planned[r] / 20) ")")
            for (name in names) {
                if (!excused[name, r]) continue
                if (!((r, name) in ceiling)) limit(r, "an excuse not listed: " name " (" excused[name, r] ")")
                else if (excused[name, r] > ceiling[r, name] + 0)
                    limit(r, "over its ceiling: " name " " excused[name, r] " > " ceiling[r, name])
            }
        }
        for (k in computed) {
            split(k, p, SUBSEP)
            if (!(k in claimed)) fatal(p[1] ": " p[2] ", and its test does not say so")
        }
        for (k in claimed) {
            split(k, p, SUBSEP)
            if (!(k in computed)) fatal(p[1] ": the test reports a limit the counts do not break: " p[2])
        }
        if (build != 0 && !failures) fatal("the build failed (" build "), see " log_file)
        if (build == 0 && failures) fatal("the build passed with failed tests, see " log_file)
        if (nfatal) {
            print "NO COUNT:"
            for (i = 1; i <= nfatal; i++) print "  " fatals[i]
            exit 2
        }
        check_releases()
        for (i = 1; i <= nruns; i++) {
            r = order[i]
            if (!(r in want)) continue
            if (r == kind_run && seed == "")
                for (j = 1; j <= nkinds; j++)
                    if (crossed[r, kind_name[j]] + 0 < floor + 0)
                        broken(r ": " kind_name[j] " crossed " crossed[r, kind_name[j]] + 0 " times, under " floor)
            if (bycheck[r, "too-late"]) broken(r ": " bycheck[r, "too-late"] " told too late")
            if (needs[r] > 0 && shown[r] + 0 < needs[r]) {
                missing = ""
                for (j = 1; j <= needs[r]; j++)
                    if (!((r, fault_of[r, j]) in proven)) missing = missing (missing == "" ? " " : ", ") fault_of[r, j]
                what = r ": proves nothing yet (" shown[r] + 0 " of " needs[r] " faults shown red; missing" missing ")"
                if (part == "") broken(what); else unproven = unproven "\n  " what
            }
            if (red[r]) broken(r ": " red[r] " red")
        }
        if (signed_at != "") {
            hold()
            unsigned_ceilings()
        }
        for (i = 1; i <= nruns; i++) {
            r = order[i]
            if ((r in want) && nheld_in[r]) broken(r ": " nheld_in[r] " held (excused, but not approved)")
        }
        for (i = 1; i <= njudge; i++) broken("the judge has changed since the signed commit: " judge[i])
        if (dirty != "") {
            if (part == "") broken("the tree is dirty")
            else unproven = unproven "\n  the tree is dirty"
        }

        print ""
        printf "%-8s %7s %7s %7s %5s %5s %7s %7s %7s %7s %8s %5s\n", "run", "planned", "played", "crashed", "red",
            "held", "check 1", "check 2", "check 3", "check 4", "too-late", "other"
        split("check 1;check 2;check 3;check 4;too-late;other", c, ";")
        for (i = 1; i <= nruns; i++) {
            r = order[i]
            if (!(r in want)) continue
            row(r, seed == "" ? planned[r] : 1, played[r], crashed[r], red[r] + nheld_in[r], nheld_in[r],
                bycheck[r, c[1]], bycheck[r, c[2]], bycheck[r, c[3]], bycheck[r, c[4]], bycheck[r, c[5]],
                bycheck[r, c[6]])
            T[1] += seed == "" ? planned[r] : 1; T[2] += played[r]; T[3] += crashed[r]; T[4] += red[r] + nheld_in[r]
            T[5] += nheld_in[r]
            for (j = 1; j <= 6; j++) T[5 + j] += bycheck[r, c[j]]
        }
        if (part == "") row("total", T[1], T[2], T[3], T[4], T[5], T[6], T[7], T[8], T[9], T[10], T[11])

        print ""
        for (i = 1; i <= nruns; i++) {
            r = order[i]
            if ((r in want) && r != "main") print r ": stories with any excuse: " ntouched[r] + 0 " of " played[r] + 0
        }
        excuse_table("excuses by reason", 0)
        excuse_table("limits we chose", 1)
        print ""
        for (i = 1; i <= nruns; i++) if (kinds[order[i]] != "") print substr(kinds[order[i]], 2)
        print "red seeds:"
        for (i = 1; i <= nred; i++) print "  " reds[i]
        print "held seeds:"
        for (i = 1; i <= nheld; i++) print "  " held_lines[i]
        print "excused seeds:"
        for (i = 1; i <= nexcused; i++) print "  " excuses[i]
        difference()
        releases()
        if (sign_to != "") sign()
        print ""
        if (nbroken) {
            print "NOT GREEN:"
            for (i = 1; i <= nbroken; i++) print "  " breaks[i]
            exit 1
        }
        if (unproven != "") print substr(unproven, 2)
        print (part == "" ? "GREEN" : "PART GREEN")
    }
    function ceilings_of(name,    j, out) {
        for (j = 1; j <= nruns; j++)
            if (order[j] in want) out = out (out == "" ? "" : " ") (((order[j], name) in ceiling) \
                ? (signed_at == "" ? ceiling[order[j], name] : in_force(order[j], name)) : "none")
        return out
    }
    function row(name, a, b, c1, d, held_too, e, f1, g, h, i1, j) {
        printf "%-8s %7d %7d %7d %5d %5d %7d %7d %7d %7d %8d %5d%s\n", name, a, b, c1, d, held_too, e, f1, g, h, i1, j, \
            (name == "total" && njudge) ? "  JUDGE CHANGED, NOT SIGNED" : ""
    }
    # The stories that are not red only by an excuse nobody has approved.
    function hold(    i, j, r, k, p, name, line, t) {
        for (k in now_excused) {
            split(k, p, SUBSEP)
            r = p[1]; name = p[3]
            if (!(r in want) || ((r, p[2] + 0) in now_red)) continue
            # While the signed file lists the story red, no excuse of it is approved.
            if ((k in was_excused) && !((r, p[2] + 0) in was_red)) continue
            if (!(k in was_excused)) unapproved[k] = 1
            if (!((r, p[2] + 0) in was_red) && excused[name, r] <= in_force(r, name)) continue
            if (!((r, p[2] + 0) in is_held)) nheld_in[r]++
            is_held[r, p[2] + 0] = 1
            line = r " seed " p[2] ": " name ((r, p[2] + 0) in was_red ? " (was red: " was_red[r, p[2] + 0] ")" : "")
            held_lines[++nheld] = line
        }
        for (i = 2; i <= nheld; i++)
            for (j = i; j > 1 && held_lines[j - 1] > held_lines[j]; j--) {
                t = held_lines[j]; held_lines[j] = held_lines[j - 1]; held_lines[j - 1] = t
            }
    }
    function unsigned_ceilings(    i, k, p, r, list, m, j, t) {
        m = 0
        for (k in ceiling) {
            split(k, p, SUBSEP)
            r = p[1]
            if (!(r in want)) continue
            if (!(k in signed_ceiling)) list[++m] = r ": a ceiling that is not signed: " p[2] " " ceiling[k]
            else if (ceiling[k] + 0 > signed_ceiling[k] + 0)
                list[++m] = r ": a ceiling above the signed one: " p[2] " " ceiling[k] " > " signed_ceiling[k]
            else if (ceiling[k] + 0 < signed_ceiling[k] + 0)
                list[++m] = r ": a ceiling below the signed one: " p[2] " " ceiling[k] " < " signed_ceiling[k]
        }
        for (k in signed_ceiling) {
            split(k, p, SUBSEP)
            if ((p[1] in want) && !(k in ceiling))
                list[++m] = p[1] ": a signed ceiling that the code has not: " p[2] " " signed_ceiling[k]
        }
        for (i = 2; i <= m; i++)
            for (j = i; j > 1 && list[j - 1] > list[j]; j--) { t = list[j]; list[j] = list[j - 1]; list[j - 1] = t }
        for (i = 1; i <= m; i++) broken(list[i])
    }
    # The signed file of this count. A held story stays red, and an excuse nobody approved of it is not written.
    function sign(    k, p, i, j, m, list, line, t, red_now, nred) {
        for (k in now_red) red_now[k] = now_red[k]
        for (k in is_held) red_now[k] = (k in was_red) ? was_red[k] : (k in old_check) ? old_check[k] : "held"
        for (k in red_now) { split(k, p, SUBSEP); list[++m] = "red\t" p[1] "\t" p[2] "\t" red_now[k]; nred++ }
        for (k in now_excused) {
            split(k, p, SUBSEP)
            if ((k in unapproved) && ((p[1], p[2] + 0) in is_held)) continue
            list[++m] = "excused\t" p[1] "\t" p[2] "\t" p[3]
        }
        for (i = 2; i <= m; i++)
            for (j = i; j > 1 && list[j - 1] > list[j]; j--) { t = list[j]; list[j] = list[j - 1]; list[j - 1] = t }
        print "# The last count the reviewer signed, by seed, and the ceilings of its excuses (section 16)." \
            " Written by count-stories.sh --sign." > sign_to
        print "signed\t" head_commit "\t" nred + 0 > sign_to
        for (k in ceiling) { split(k, p, SUBSEP); print "ceiling\t" p[1] "\t" ceiling[k] "\t" p[2] > sign_to }
        for (i = 1; i <= m; i++) print list[i] > sign_to
        # A release stays through later signings, and goes where the story is red again.
        for (k in released) kept_release[k] = old_check[k] "\t" head_commit
        m = 0
        for (k in kept_release)
            if (!(k in red_now)) { split(k, p, SUBSEP); line[++m] = p[1] "\t" p[2] "\t" kept_release[k] }
        for (i = 2; i <= m; i++)
            for (j = i; j > 1 && line[j - 1] > line[j]; j--) { t = line[j]; line[j] = line[j - 1]; line[j - 1] = t }
        for (i = 1; i <= m; i++) print "released\t" line[i] > sign_to
    }
    # What has been released by name, as the signed file has it.
    function releases(    k, p, f, m, line, i, j, t) {
        for (k in kept_release) {
            split(k, p, SUBSEP)
            split(kept_release[k], f, "\t")
            line[++m] = p[1] " seed " p[2] ": was red by " f[1] ", released at " substr(f[2], 1, 8)
        }
        for (i = 2; i <= m; i++)
            for (j = i; j > 1 && line[j - 1] > line[j]; j--) { t = line[j]; line[j] = line[j - 1]; line[j - 1] = t }
        print "released by name:"
        for (i = 1; i <= m; i++) print "  " line[i]
    }
    # Each story released by name must be one a release is for, or nothing is signed.
    function check_releases(    n, w, i, q, r, s, k, p, approved, why, refused) {
        n = split(release, w, " ")
        for (i = 1; i <= n; i++) {
            split(w[i], q, ":")
            r = q[1]; s = q[2] + 0
            approved = 0
            for (k in now_excused) {
                split(k, p, SUBSEP)
                if (p[1] == r && p[2] + 0 == s && (k in was_excused)) approved = 1
            }
            why = ((r, s) in released) ? "it is released twice" \
                : ((r, s) in now_red) ? "it is red now" \
                : !((r, s) in was_red) ? "it was not red in the signed count" \
                : !approved ? "it has no excuse that the signed count holds for it" : ""
            if (why != "") { refused = refused "\n  " w[i] ": " why; continue }
            released[r, s] = 1
        }
        # The old red goes, and only that: a name over its ceiling holds the story still.
        for (k in released) { old_check[k] = was_red[k]; delete was_red[k] }
        if (refused != "") {
            print "NOT SIGNED, a release is refused:" refused
            exit 2
        }
    }
    function difference(    k, p, green, fresh, other) {
        print ""
        if (signed_at == "") { print "no signed count to compare with"; return }
        print "against the signed count of " signed_at " (" signed_red " red):"
        for (k in was_red) {
            split(k, p, SUBSEP)
            if (!(p[1] in want) || (seed != "" && p[2] + 0 != seed + 0)) continue
            if (!(k in now_red)) { if (!(k in is_held)) green = green " " p[1] ":" p[2] }
            else if (now_red[k] != was_red[k]) other = other " " p[1] ":" p[2] " (" was_red[k] " -> " now_red[k] ")"
        }
        for (k in now_red) {
            split(k, p, SUBSEP)
            if (!(k in was_red)) fresh = fresh " " p[1] ":" p[2] " (" now_red[k] ")"
        }
        for (k in is_held) {
            split(k, p, SUBSEP)
            if (!(k in was_red)) fresh = fresh " " p[1] ":" p[2] " (held)"
        }
        print "  green" (njudge ? ", not signed" : "") ":" sorted(green)
        print "  newly red:" sorted(fresh)
        print "  another check:" sorted(other)
        print "  newly excused: " nnewly + 0
        for (k = 1; k <= nnewly; k++) {
            was = (newly_run[k], newly_seed[k]) in was_red ? " (was red: " was_red[newly_run[k], newly_seed[k]] ")" : ""
            print "    " newly[k] was
        }
        ngone = 0
        for (k in was_excused) {
            split(k, p, SUBSEP)
            if (!(p[1] in want) || (seed != "" && p[2] + 0 != seed + 0) || (k in now_excused)) continue
            gone[++ngone] = p[1] " seed " p[2] ": " p[3]
        }
        for (i = 2; i <= ngone; i++)
            for (j = i; j > 1 && gone[j - 1] > gone[j]; j--) { t = gone[j]; gone[j] = gone[j - 1]; gone[j - 1] = t }
        print "  no longer excused: " ngone
        for (i = 1; i <= ngone; i++) print "    " gone[i]
    }
    function sorted(words,    w, n, i, j, t, out) {
        n = split(words, w, " ")
        # "run:seed (check)" is one word again after its parenthesis is glued on.
        m = 0
        for (i = 1; i <= n; i++) if (w[i] ~ /:[0-9]+$/) item[++m] = w[i]; else item[m] = item[m] " " w[i]
        for (i = 2; i <= m; i++)
            for (j = i; j > 1 && item[j - 1] > item[j]; j--) { t = item[j]; item[j] = item[j - 1]; item[j - 1] = t }
        for (i = 1; i <= m; i++) out = out " " item[i] (i < m ? "," : "")
        return out
    }
    function excuse_table(title, limits,    name, m, i, j, r, list, line, tmp) {
        m = 0
        for (name in names) if ((index(name, "a limit we chose: ") == 1) == limits) list[++m] = name
        for (i = 2; i <= m; i++)
            for (j = i; j > 1 && list[j - 1] > list[j]; j--) { tmp = list[j]; list[j] = list[j - 1]; list[j - 1] = tmp }
        print ""
        printf "%s:", title
        for (i = 1; i <= nruns; i++) if (order[i] in want) printf " %s", order[i]
        print " (ceiling), then the signed count of each"
        for (i = 1; i <= m; i++) {
            line = ""
            for (j = 1; j <= nruns; j++)
                if (order[j] in want) line = line sprintf(" %5d", excused[list[i], order[j]])
            before = ""
            for (j = 1; j <= nruns; j++)
                if (order[j] in want) before = before " " signed_count[list[i], order[j]] + 0
            print " " line "  " list[i] " (" ceilings_of(list[i]) ")" \
                (signed_at == "" ? "" : " signed:" before)
        }
    }
' "$work/runs" "$work/wanted" "$work/found" "$work/tests" "$work/signed" "$work/judge" ${inputs[@]+"${inputs[@]}"}
status=$?
if [ -n "$sign" ] && [ "$status" -lt 2 ]; then
    cp "$work/newly-signed" "$SIGNED" || exit 2
    echo "signed file written: commit it alone"
fi
[ "$status" -le 2 ] || status=2
exit "$status"
