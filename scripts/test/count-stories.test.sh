#!/bin/bash
# Tests scripts/count-stories.sh against a throwaway repository whose mvnw writes made-up results: no Maven, no Java.

HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=/dev/null
. "$HERE/helpers.sh"

REPO=$(mktemp -d)
trap 'rm -rf "$REPO"' EXIT
git -C "$REPO" init -q
git -C "$REPO" config user.email t@example.com
git -C "$REPO" config user.name t
git -C "$REPO" config commit.gpgsign false
mkdir -p "$REPO/scripts" "$REPO/sonos-service"
cp "$HERE/../count-stories.sh" "$REPO/scripts/"
printf 'target/\n/scenario\n/args\n/target-env\n' > "$REPO/.gitignore"

# The made-up build. ./scenario says what goes wrong, one word per line, each "what" or "what:run".
cat > "$REPO/mvnw" <<'FAKE'
#!/bin/bash
start=0
filter=""
only=""
for a in "$@"; do
    case "$a" in
        -Dstories.start=*) start="${a#*=}" ;;
        -Dtest=*#*) filter="${a#*#}" ;;
        -Dstories.only=*) only="${a#*=}" ;;
    esac
done
printf '%s\n' "$*" > args
env | grep -E '^(MAVEN_|MVNW_|JAVA_TOOL|JDK_JAVA|_JAVA|GIT_)' | grep -v '^MAVEN_SKIP_RC=' > target-env
says() { grep -qx -- "$1" scenario; }
says build-fails && exit 1
dir=sonos-service/target/story-counts
xml=sonos-service/target/surefire-reports
mkdir -p "$dir" "$xml"
report="$xml/TEST-org.gregochr.home.sonos.command.RandomStoryTest.xml"
echo '<testsuite name="x">' > "$report"
failed=0
for spec in main:4000:noStoryBreaksTheThreeChecks: stale:400:noStoryOfAStaleCallBreaksTheFourChecks:stale-call-undone,landing-not-ours \
    release:4000:noStoryFullOfReleasesBreaksTheFourChecks:release-forgotten,release-undone,left-over-ignored \
    self:400:noStoryOfAStationThatStopsByItselfBreaksTheFourChecks:self-stop-undone \
    inside:400:noStoryOfLateStampsBreaksTheFourChecks:arrival-order,stale-leave,offline-dated-late,late-judged,not-asked-again,heir-leads-late
do
    IFS=: read -r run planned test proofs <<<"$spec"
    [ -z "$filter" ] || [ "$filter" = "$test" ] || continue
    says "missing:$run" && continue
    stamp="$start"
    says "old:$run" && stamp=1
    red=0
    {
        printf 'count-stories\t1\nrun\t%s\nstart\t%s\nplanned\t%s\n' "$run" "$stamp" "$planned"
        if says "short:$run"; then
            awk 'BEGIN { for (i = 0; i < 3; i++) printf "story\t%d\n", i }'
        elif [ -n "$only" ]; then
            printf 'story\t%s\n' "$only"
        else
            awk -v n="$planned" 'BEGIN { for (i = 0; i < n; i++) printf "story\t%d\n", i }' \
                | { if says "twice:$run"; then sed 's/^story\t7$/story\t6/'; else cat; fi; } \
                | { if says "crash:$run"; then sed 's/^story\t3$/crash\t3\tNullPointerException: room is null/'; else cat; fi; }
        fi
        if says "red:$run" || says "red-but-passes:$run" || says "red-proof:$run"; then
            printf 'red\t5\tcheck 2\tseed 5 at 9 room 1 (-): check 2: after a silence\n'
        fi
        if says "too-late:$run"; then printf 'red\t6\ttoo-late\tseed 6: 2 events told too late to be placed\n'; fi
        printf 'excused\t%s\ta debt that a shutdown could not deliver\n' "${only:-1}"
        printf 'excused\t%s\ta limit we chose: a station\n' "${only:-2}"
        printf 'ceiling\ta debt that a shutdown could not deliver\t4\nceiling\ta limit we chose: a station\t4\n'
        printf 'ceiling\ta plenty\t4000\n'
        if says "over:$run" || says "over-silent:$run"; then
            awk 'BEGIN { for (i = 10; i < 14; i++) printf "excused\t%d\ta debt that a shutdown could not deliver\n", i }'
        fi
        if says "over:$run"; then printf 'fault\tover its ceiling: a debt that a shutdown could not deliver 5 > 4\n'; fi
        if says "unlisted:$run" || says "unlisted-silent:$run"; then printf 'excused\t9\ta name of my own\n'; fi
        if says "unlisted:$run"; then printf 'fault\tan excuse not listed: a name of my own (1)\n'; fi
        if says "many:$run" || says "many-silent:$run"; then
            awk 'BEGIN { for (i = 100; i < 300; i++) printf "excused\t%d\ta plenty\n", i }'
        fi
        if says "many:$run"; then printf 'fault\tstories with any excuse: 202, at most 5 in 100 (200)\n'; fi
        # A new name takes story 5: at ceiling 0 as its test says, or with the ceiling raised in the test code.
        if says "take:$run" || says "take-raised:$run"; then printf 'excused\t5\ta new name\n'; fi
        if says "take:$run"; then printf 'ceiling\ta new name\t0\nfault\tover its ceiling: a new name 1 > 0\n'; fi
        if says "take-raised:$run"; then printf 'ceiling\ta new name\t5\n'; fi
        if says "grab:$run"; then printf 'excused\t5\ta debt that a shutdown could not deliver\n'; fi
        if says "grab-unlisted:$run"; then
            printf 'excused\t5\ta name of my own\nfault\tan excuse not listed: a name of my own (1)\n'
        fi
        if says "claims:$run"; then printf 'fault\tover its ceiling: a plenty 9 > 4\n'; fi
        if [ "$run" = inside ] && ! says "no-kinds:$run"; then
            for kind in Seen Offline SoundBegins Judged Joined Regrouped Check; do
                if [ "$kind" = Judged ] && says "floor:$run"; then printf 'kind\t%s\t3\n' "$kind"
                else printf 'kind\t%s\t20\n' "$kind"; fi
            done
        fi
        if says "odd-kind:$run"; then printf 'kind\tRumour\t99\n'; fi
        if ! says "unproven:$run"; then
            for fault in ${proofs//,/ }; do
                if says "same-proof:$run"; then fault=${proofs%%,*}; fi
                case "$fault" in landing* | release-forgotten | left* | stale-leave | offline* | not-asked* | heir*) by=4 ;;
                    *) by=2 ;; esac
                printf 'proof\t%s\t1\tcheck %s\n' "$fault" "$by"
            done
        fi
        if says "odd-proof:$run"; then printf 'proof\ta-fault-of-my-own\t1\tcheck 2\n'; fi
        if says "empty-proof:$run"; then printf 'proof\t%s\t\t\n' "${proofs%%,*}"; fi
        if says "wrong-proof:$run"; then printf 'proof\t%s\t1\tcheck 4\n' "${proofs%%,*}"; fi
        if says "crashed-proof:$run"; then printf 'proof\t%s\t1\tcrashed\n' "${proofs%%,*}"; fi
        if says "red-proof:$run"; then printf 'proof\t%s\t5\tcheck 2\n' "${proofs%%,*}"; fi
        if says "unplayed-excuse:$run"; then printf 'excused\t99999\ta limit we chose: a station\n'; fi
        if says "excused-twice:$run"; then printf 'excused\t2\ta limit we chose: a station\n'; fi
        if says "low-ceiling:$run"; then printf 'ceiling\ta limit we chose: a station\t0\n'; fi
        if says "red-twice:$run"; then printf 'red\t5\tcheck 2\tseed 5\nred\t5\tcheck 2\tseed 5\n'; fi
        if says "red-nowhere:$run"; then printf 'red\t99999\tcheck 2\tseed 99999\n'; fi
        if says "garbled:$run"; then printf 'story 12 half a li'; printf '\n'; fi
        says "cut:$run" || printf 'end\t%s\n' "$run"
    } > "$dir/$run.tsv"
    for f in take grab-unlisted red over unlisted many claims red-twice red-nowhere too-late crash red-proof; do
        if says "$f:$run"; then red=1; fi
    done
    says "fails-alone:$run" && red=1
    if says "skipped:$run"; then
        printf '  <testcase name="%s" classname="x" time="0">\n    <skipped/>\n  </testcase>\n' "$test" >> "$report"
    elif [ "$red" = 1 ]; then
        failed=1
        printf '  <testcase name="%s" classname="x" time="0">\n    <failure message="m">t</failure>\n  </testcase>\n' \
            "$test" >> "$report"
    else
        printf '  <testcase name="%s" classname="x" time="0"/>\n' "$test" >> "$report"
    fi
done
if says unknown-run; then cp "$dir/main.tsv" "$dir/other.tsv"; fi
if says tree-changes; then : > new-file.java; fi
if says commit-changes; then git commit -q --allow-empty -m during; fi
if says content-changes; then echo more >> untracked.java; fi
echo '</testsuite>' >> "$report"
exit "$failed"
FAKE
chmod +x "$REPO/mvnw"
: > "$REPO/scenario"
# The signed ceilings of the made-up runs: what their results say.
ceilings() {
    local run
    for run in main stale release self inside; do
        printf 'ceiling\t%s\t4\ta debt that a shutdown could not deliver\n' "$run"
        printf 'ceiling\t%s\t4\ta limit we chose: a station\n' "$run"
        printf 'ceiling\t%s\t4000\ta plenty\n' "$run"
    done
}
# One of the files that decide a verdict: what the script watches.
CHECKS="sonos-service/src/test/java/org/gregochr/home/sonos/command/Checks.java"
mkdir -p "$REPO/$(dirname "$CHECKS")"
echo 'class Checks {}' > "$REPO/$CHECKS"
git -C "$REPO" add -A
git -C "$REPO" commit -q -m base
# at_head : the commit a count signed now would be of.
at_head() { git -C "$REPO" rev-parse --short=8 HEAD; }
# commit_signed MESSAGE : commits the signed file alone.
commit_signed() {
    git -C "$REPO" add scripts/count-stories.signed
    git -C "$REPO" commit -q -m "$1"
}
{ printf 'signed\t%s\t0\n' "$(at_head)"; ceilings; } > "$REPO/scripts/count-stories.signed"
commit_signed first-signed

# count SCENARIO-WORDS... : runs the script; OUT and RC.
count() {
    printf '%s\n' "$@" > "$REPO/scenario"
    OUT=$(bash "$REPO/scripts/count-stories.sh" ${ARGS[@]+"${ARGS[@]}"} 2>&1)
    RC=$?
    rm -f "$REPO/new-file.java"
}

# refused DESCRIPTION NEEDLE SCENARIO-WORDS... : exit 2, the reason named, and no total.
refused() {
    local what="$1" needle="$2"
    shift 2
    count "$@"
    assert_eq "$what: exit 2" 2 "$RC"
    assert_contains "$what: says why" "$OUT" "$needle"
    assert_not_contains "$what: no total" "$OUT" "total  "
}

ARGS=()
count none
assert_eq "all green: exit 0" 0 "$RC"
assert_contains "all green: clean tree" "$OUT" "tree clean"
assert_contains "all green: a total of every run" "$OUT" "total       9200    9200       0     0"
assert_contains "all green: says so" "$OUT" "GREEN"
assert_contains "all green: the limits apart" "$OUT" "limits we chose:"
assert_contains "all green: an excused seed with its reason" "$OUT" "main seed 1: a debt that a shutdown could not deliver"

count red:main
assert_eq "a red story: exit 1" 1 "$RC"
assert_contains "a red story: counted" "$OUT" "main: 1 red"
assert_contains "a red story: with its line" "$OUT" "seed 5 at 9 room 1"
assert_contains "a red story: still a total" "$OUT" "total  "

count over:main
assert_eq "over a ceiling with no red story: exit 1" 1 "$RC"
assert_contains "over a ceiling: by name" "$OUT" "main: over its ceiling: a debt that a shutdown could not deliver 5 > 4"

count unlisted:main
assert_eq "a name not listed: exit 1" 1 "$RC"
assert_contains "not listed: by name" "$OUT" "main: an excuse not listed: a name of my own (1)"

count unlisted:stale
assert_eq "a name not listed in a targeted run: exit 1" 1 "$RC"
assert_contains "not listed there: by name" "$OUT" "stale: an excuse not listed: a name of my own (1)"

count over:self
assert_eq "over a ceiling in a targeted run: exit 1" 1 "$RC"
assert_contains "over there: by name" "$OUT" "self: over its ceiling: a debt that a shutdown could not deliver 5 > 4"

refused "a targeted run's broken ceiling that its test says nothing of" \
    "stale: over its ceiling: a debt that a shutdown could not deliver 5 > 4, and its test does not say so" \
    over-silent:stale
count low-ceiling:stale
assert_eq "one run's ceiling is its own: exit 2" 2 "$RC"
assert_not_contains "one run's ceiling is not main's" "$OUT" "main: over its ceiling"

count many:main
assert_eq "over 5 in 100: exit 1" 1 "$RC"
assert_contains "over 5 in 100: by name" "$OUT" "main: stories with any excuse: 202, at most 5 in 100 (200)"

refused "a broken ceiling the test says nothing of" \
    "main: over its ceiling: a debt that a shutdown could not deliver 5 > 4, and its test does not say so" over-silent:main
refused "an unlisted name the test says nothing of" "an excuse not listed: a name of my own (1), and its" \
    unlisted-silent:main
refused "5 in 100 the test says nothing of" "at most 5 in 100 (200), and its test does not say so" many-silent:main
refused "a limit the test claims and the counts do not break" "the test reports a limit the counts do not break" \
    claims:main

count floor:inside
assert_eq "a kind under its floor: exit 1" 1 "$RC"
assert_contains "under its floor: by name" "$OUT" "inside: Judged crossed 3 times, under 20"

count unproven:stale
assert_eq "a targeted run without its proof: exit 1" 1 "$RC"
assert_contains "without its proof: by name" "$OUT" "stale: proves nothing yet"

count same-proof:inside
assert_eq "one fault shown six times: exit 1" 1 "$RC"
assert_contains "one fault six times: counts once" "$OUT" "inside: proves nothing yet (1 of 6 faults shown red; missing"

count no-kinds:inside
assert_eq "no kind told at all: exit 1" 1 "$RC"
assert_contains "no kinds: each floor stands" "$OUT" "inside: Judged crossed 0 times, under 20"
assert_contains "no kinds: the speaker check's too" "$OUT" "inside: Check crossed 0 times, under 20"

refused "a fault that is not on the list" "inside: an unknown fault: a-fault-of-my-own" odd-proof:inside
refused "a kind that is not on the list" "inside: an unknown kind: Rumour" odd-kind:inside
refused "a red story twice" "main: seed 5 red twice" red-twice:main
refused "a red story that never ended" "main: a red seed that did not end: 99999" red-nowhere:main

count too-late:release
assert_eq "told too late: exit 1" 1 "$RC"
assert_contains "told too late: by name" "$OUT" "release: 1 told too late"

refused "a crash" "main: seed 3 crashed: NullPointerException: room is null" crash:main
refused "3 of 400 played" "stale: 3 of 400 stories ended" short:stale
refused "a run missing" "self: no result (the run is missing)" missing:self
refused "an old result" "release: not written for this start (1)" old:release
refused "a build that fails" "the build failed (1)" build-fails
refused "a seed twice and another never" "inside: seed 6 twice" twice:inside
refused "an unknown run" "an unknown run has written a result: other" unknown-run
refused "a cut-off result" "main: no end line (cut off)" cut:main
refused "a line that cannot be read" "main: a line that cannot be read" garbled:main
refused "a skipped test" "self: its test was skipped" skipped:self
refused "a failed test with nothing red" "stale: its test failed with nothing red to show for it" fails-alone:stale
refused "a passing test with a red story" "main: its test passed with something red" red-but-passes:main
refused "a tree changed during the run" "the tree changed during the run" tree-changes
refused "a commit made during the run" "the commit changed during the run" commit-changes
git -C "$REPO" reset -q --hard HEAD~1

# What Maven and git would take from outside does not get through.
export MAVEN_ARGS=-Dmaven.main.skip=true MAVEN_OPTS=-Xx JAVA_TOOL_OPTIONS=-Xy GIT_PAGER=cat
export MAVEN_DEBUG_OPTS=-Dmaven.main.skip=true MVNW_REPOURL=http://192.0.2.1 MAVEN_ANYTHING=1
count none
assert_eq "an outside environment: exit 0" 0 "$RC"
assert_eq "an outside environment: none of it reaches the build" "" "$(cat "$REPO/target-env")"
assert_contains "the build is told to compile" "$(cat "$REPO/args")" \
    "-Dmaven.main.skip=false -Dmaven.test.skip=false"
unset MAVEN_ARGS MAVEN_OPTS JAVA_TOOL_OPTIONS GIT_PAGER MAVEN_DEBUG_OPTS MVNW_REPOURL MAVEN_ANYTHING

# Sources that git is told not to look at, or to leave out.
git -C "$REPO" update-index --assume-unchanged mvnw
refused "a source assumed unchanged" "hidden from git status" none
git -C "$REPO" update-index --no-assume-unchanged mvnw
git -C "$REPO" update-index --skip-worktree mvnw
refused "a source skipped in the worktree" "hidden from git status" none
git -C "$REPO" update-index --no-skip-worktree mvnw
mkdir -p "$REPO/sonos-service/src"
echo 'Hidden.java' >> "$REPO/.git/info/exclude"
: > "$REPO/sonos-service/src/Hidden.java"
refused "an ignored source" "ignored files under src" none
rm "$REPO/sonos-service/src/Hidden.java"

# A list longer than a pipe holds, the hit at its start: it is refused all the same.
mkdir -p "$REPO/sonos-service/src/many"
seq -f "$REPO/sonos-service/src/many/A-rather-long-name-of-a-made-up-source-file-number-%g.java" 4000 | xargs touch
git -C "$REPO" add -A
git -C "$REPO" commit -q -m many
git -C "$REPO" update-index --assume-unchanged mvnw
refused "one file assumed unchanged among thousands" "hidden from git status" none
git -C "$REPO" update-index --no-assume-unchanged mvnw
git -C "$REPO" reset -q --hard HEAD~1
echo '*.ignored' >> "$REPO/.git/info/exclude"
mkdir -p "$REPO/sonos-service/src/many"
seq -f "$REPO/sonos-service/src/many/A-rather-long-name-of-a-made-up-source-file-number-%g.ignored" 4000 | xargs touch
refused "thousands of ignored sources" "ignored files under src" none
rm -rf "$REPO/sonos-service/src/many"

refused "an excuse for a seed that never played" "main: an excuse for a seed that did not end: 99999" \
    unplayed-excuse:main
refused "an excuse twice for one seed" "main: an excuse twice or of no seed: 2" excused-twice:main
refused "a proof that says nothing" "stale: a proof of no seed" empty-proof:stale
refused "a proof by the wrong check" "stale: stale-call-undone is not shown by check 4" wrong-proof:stale
refused "a crash as a proof" "stale: stale-call-undone is not shown by crashed" crashed-proof:stale
refused "a proof by a red seed" "stale: stale-call-undone is proven by a seed that is red: 5" red-proof:stale

cp "$REPO/.git/index" "$REPO.index"
printf 'x' > "$REPO/.git/index"
refused "git status that fails" "git status failed" none
mv "$REPO.index" "$REPO/.git/index"

: > "$REPO/untracked.java"
refused "a dirty tree whose content changes" "the tree changed during the run" content-changes
count none
assert_eq "a dirty full count: exit 1" 1 "$RC"
assert_contains "a dirty full count: says so" "$OUT" "the tree is dirty"
assert_not_contains "a dirty full count: not green" "$(printf '%s\n' "$OUT" | tail -n 1)" "GREEN"
rm -f "$REPO/untracked.java"

git -C "$REPO" rm -q scripts/count-stories.signed
git -C "$REPO" commit -q -m no-signed
refused "no signed count" "there is no signed count" none
ARGS=(--run stale)
count none
assert_eq "no signed count, one run: exit 0" 0 "$RC"
ARGS=()
git -C "$REPO" reset -q --hard HEAD~1
printf 'signed\t%s\t1\nred\tnobody\t5\tcheck 1\n' "$(at_head)" > "$REPO/scripts/count-stories.signed"
commit_signed unknown-signed
refused "a signed count of a run that is not" "the signed count names a run that is not: nobody" none
printf 'signed\t%s\t3\nred\tmain\t5\tcheck 1\nred\tmain\t6\tcheck 1\n' "$(at_head)" \
    > "$REPO/scripts/count-stories.signed"
commit_signed short-signed
refused "a signed count that is not the sum of its lines" "the signed count says 3 red and holds 2" none
printf 'signed\t%s\t2\nred\tmain\t5\tcheck 1\nred\tmain\t5\tcheck 2\n' "$(at_head)" \
    > "$REPO/scripts/count-stories.signed"
commit_signed twice-signed
refused "a signed count with a seed twice" "the signed count has a seed twice: main 5" none
printf 'signed\t%s\t1\nred\tstale\t400\tcheck 1\n' "$(at_head)" > "$REPO/scripts/count-stories.signed"
commit_signed far-signed
refused "a signed count with a seed out of range" "the signed count has a seed out of range: stale 400" none
git -C "$REPO" reset -q --hard HEAD~4

# Against a signed count, by seed: seed 5 was red of another check, seed 9 is green now, seed 6 is new.
SHA=$(at_head)
{
    printf '# a comment\nsigned\t%s\t3\n' "$SHA"
    ceilings
    printf 'red\tmain\t5\tcheck 1\nred\tmain\t9\tcheck 3\nred\tmain\t10\tcheck 4\n'
    printf 'excused\tmain\t1\ta debt that a shutdown could not deliver\n'
    printf 'excused\tmain\t7\ta debt that a shutdown could not deliver\n'
} > "$REPO/scripts/count-stories.signed"
commit_signed signed
ARGS=()
count red:main too-late:main over:main
assert_contains "signed: says which count" "$OUT" "against the signed count of $SHA (3 red):"
# Seed 10 has an excuse nobody signed, of a name over its ceiling: held, not green.
assert_contains "signed: turned green" "$OUT" "  green: main:9"
assert_contains "signed: newly red" "$OUT" \
    "  newly red: main:11 (held), main:12 (held), main:13 (held), main:6 (too-late)"
assert_contains "signed: another check" "$OUT" "  another check: main:5 (check 1 -> check 2)"
assert_contains "signed: newly excused counted" "$OUT" "  newly excused: 13"
assert_contains "signed: newly excused and was red" "$OUT" \
    "    main seed 10: a debt that a shutdown could not deliver (was red: check 4)"
assert_contains "signed: an excuse that went" "$OUT" "  no longer excused: 1"
assert_contains "signed: the excuse that went" "$OUT" "    main seed 7: a debt that a shutdown could not deliver"
assert_not_contains "signed: the signed excuse is not new" "$OUT" \
    "    main seed 1: a debt that a shutdown could not deliver"
assert_contains "signed: an excuse beside its signed count" "$OUT" \
    "a debt that a shutdown could not deliver (4 4 4 4 4) signed: 2 0 0 0 0"
assert_contains "signed: an approved excuse of a name over its ceiling is not held" "$OUT" \
    "  main seed 10: a debt that a shutdown could not deliver (was red: check 4)"
assert_not_contains "signed: the approved one is not held" "$OUT" \
    "  main seed 1: a debt that a shutdown could not deliver (was"
ARGS=(--run stale)
count none
assert_not_contains "signed, one run: nothing said of the others" "$OUT" "main:9"
printf 'nonsense\n' >> "$REPO/scripts/count-stories.signed"
commit_signed bad
ARGS=()
refused "a signed count that cannot be read" "the signed count has a line that cannot be read" none
git -C "$REPO" reset -q --hard HEAD~2

# An excuse nobody has approved lowers no count. Signed: story 5 of main is red, and nothing excuses it.
# signed_as LINE... : commits a signed count with those lines after its ceilings.
signed_as() {
    { printf 'signed\t%s\t1\nred\tmain\t5\tcheck 2\n' "$(at_head)"; ceilings; [ $# -eq 0 ] || printf '%b\n' "$@"; } \
        > "$REPO/scripts/count-stories.signed"
    commit_signed signed-one
}
# total_is DESCRIPTION RED HELD : the total's red and held.
total_is() {
    assert_contains "$1: total $2 red, $3 held" "$OUT" "$(printf 'total       9200    9200       0 %5d %5d' "$2" "$3")"
}
signed_as

count take:main
assert_eq "a new name at ceiling 0 takes a red story: exit 1" 1 "$RC"
total_is "a new name takes a red story" 1 1
assert_contains "a held story: by name and the check it was red by" "$OUT" \
    "  main seed 5: a new name (was red: check 2)"
assert_contains "a held story: said in words" "$OUT" "main: 1 held (excused, but not approved)"
assert_eq "a held story: not listed as green" "  green:" "$(printf '%s\n' "$OUT" | grep '^  green:')"

count take-raised:main
assert_eq "its ceiling raised in the test code: exit 1" 1 "$RC"
total_is "a raised ceiling" 1 1
assert_contains "a raised ceiling: named" "$OUT" "main: a ceiling that is not signed: a new name 5"

count grab:main
assert_eq "an approved name on a story it was not signed for: exit 1" 1 "$RC"
total_is "an approved name, another story" 1 1

count grab-unlisted:main
assert_eq "an unlisted name takes a red story: exit 1" 1 "$RC"
total_is "an unlisted name" 1 1

count none
assert_eq "a story really cured: exit 0" 0 "$RC"
total_is "a story really cured" 0 0
assert_contains "a cured story: green" "$OUT" "  green: main:5"

count red:main grab:main
assert_eq "red and excused: exit 1" 1 "$RC"
total_is "red and excused, counted once" 1 0

ARGS=(--run main)
count take:main
assert_eq "one run, a held story: exit 1" 1 "$RC"
assert_contains "one run: the held story" "$OUT" "main: 1 held (excused, but not approved)"
assert_not_contains "one run, held: no total" "$OUT" "total  "
ARGS=()
git -C "$REPO" reset -q --hard HEAD~1

# An approval counts only while the signed file does not list the story as red too.
signed_as 'excused\tmain\t5\ta debt that a shutdown could not deliver'
count grab:main
assert_eq "approved, and signed red as well: exit 1" 1 "$RC"
total_is "an approved excuse widened over a red" 1 1
git -C "$REPO" reset -q --hard HEAD~1
{ printf 'signed\t%s\t0\n' "$(at_head)"; ceilings; printf 'excused\tmain\t5\ta debt that a shutdown could not deliver\n'; } \
    > "$REPO/scripts/count-stories.signed"
commit_signed approved
count grab:main
assert_eq "an approved story and name: exit 0" 0 "$RC"
total_is "an approved excuse" 0 0
git -C "$REPO" reset -q --hard HEAD~1

# A signed ceiling below the one in the code is the one that counts.
{ printf 'signed\t%s\t0\n' "$(at_head)"; ceilings | sed 's/^\(ceiling\tmain\t\)4\t/\11\t/'; } \
    > "$REPO/scripts/count-stories.signed"
commit_signed lower-signed
count none
assert_eq "a signed ceiling below the code's: exit 1" 1 "$RC"
total_is "a signed ceiling below the code's, not over it" 0 0
assert_contains "a signed ceiling below the code's: named" "$OUT" \
    "main: a ceiling above the signed one: a debt that a shutdown could not deliver 4 > 1"
count over:main
total_is "over the signed ceiling, under the code's: its unsigned stories are held" 5 5
git -C "$REPO" reset -q --hard HEAD~1
printf 'signed\t%s\t0\nceiling\tmain\t1\ta\nceiling\tmain\t2\ta\n' "$(at_head)" > "$REPO/scripts/count-stories.signed"
commit_signed twice-ceiling
refused "a signed ceiling twice" "the signed count has a ceiling twice: main a" none
git -C "$REPO" reset -q --hard HEAD~1

# A ceiling that differs is named either way, and one the code no longer has.
{ printf 'signed\t%s\t0\n' "$(at_head)"; ceilings | sed 's/^\(ceiling\tmain\t\)4\t/\19\t/'
  printf 'ceiling\tmain\t7\ta name that has gone\n'; } > "$REPO/scripts/count-stories.signed"
commit_signed higher-signed
count none
assert_eq "a ceiling below the signed one: exit 1" 1 "$RC"
assert_contains "below the signed one: named" "$OUT" \
    "main: a ceiling below the signed one: a debt that a shutdown could not deliver 4 < 9"
assert_contains "gone from the code: named" "$OUT" \
    "main: a signed ceiling that the code has not: a name that has gone 7"
git -C "$REPO" reset -q --hard HEAD~1

# The signed commit, and what decides a verdict since.
{ printf 'signed\tdeadbeef\t0\n'; ceilings; } > "$REPO/scripts/count-stories.signed"
commit_signed no-such-commit
refused "a signed commit that does not exist" "the signed commit deadbeef is not one this head comes from" none
git -C "$REPO" reset -q --hard HEAD~1
aside=$(git -C "$REPO" commit-tree -m aside "HEAD^{tree}" | cut -c1-8)
{ printf 'signed\t%s\t0\n' "$aside"; ceilings; } > "$REPO/scripts/count-stories.signed"
commit_signed not-an-ancestor
refused "a signed commit that is no ancestor" "the signed commit $aside is not one this head comes from" none
git -C "$REPO" reset -q --hard HEAD~1
count none
assert_not_contains "nothing changed since: no word of the judge" "$OUT" "JUDGE CHANGED"
assert_contains "the ids are printed" "$OUT" "ids: count-stories.sh "
echo 'class Checks { int weaker; }' > "$REPO/$CHECKS"
git -C "$REPO" commit -q -am weaker-check
count none
assert_eq "a check changed since the signed commit: exit 1" 1 "$RC"
assert_contains "a changed judge: the total says so" \
    "$(printf '%s\n' "$OUT" | grep '^total')" "JUDGE CHANGED, NOT SIGNED"
assert_contains "a changed judge: by name" "$OUT" "the judge has changed since the signed commit: $CHECKS"
assert_contains "a changed judge: green is not signed" "$OUT" "  green, not signed:"
git -C "$REPO" reset -q --hard HEAD~1
printf '# added later\n' >> "$REPO/scripts/count-stories.signed"
commit_signed edited-again
count none
assert_contains "the signed file written twice since: named" "$OUT" \
    "the judge has changed since the signed commit: scripts/count-stories.signed"
git -C "$REPO" reset -q --hard HEAD~1

# Only the script writes the signed file: a held story stays red, and its excuse is not written.
signed_as
ARGS=(--sign)
count take:main grab:stale
assert_eq "signing a count with a held story: exit 1" 1 "$RC"
assert_contains "signing: said" "$OUT" "signed file written: commit it alone"
WRITTEN=$(cat "$REPO/scripts/count-stories.signed")
assert_contains "signed: the held story stays red with its check" "$WRITTEN" "$(printf 'red\tmain\t5\tcheck 2')"
assert_not_contains "signed: its excuse is not written" "$WRITTEN" "$(printf 'excused\tmain\t5\t')"
assert_contains "signed: an excuse of a story that was not red is" "$WRITTEN" \
    "$(printf 'excused\tstale\t5\ta debt that a shutdown could not deliver')"
assert_contains "signed: of this commit, one red" "$WRITTEN" "$(printf 'signed\t%s\t1' "$(git -C "$REPO" rev-parse HEAD)")"
assert_contains "signed: the ceilings of the run" "$WRITTEN" "$(printf 'ceiling\tmain\t0\ta new name')"
commit_signed signed-by-script
ARGS=()
count take:main grab:stale
total_is "counted again against what was signed" 1 1
assert_not_contains "counted again: the judge unchanged" "$OUT" "JUDGE CHANGED"
git -C "$REPO" reset -q --hard HEAD~2
# A real cure of a story signed red and excused is released by name, and by nothing else.
BOTH='excused\tmain\t5\ta debt that a shutdown could not deliver'
signed_as "$BOTH"
ARGS=(--sign)
count grab:main
assert_contains "without a release the cure is written red again" \
    "$(cat "$REPO/scripts/count-stories.signed")" "$(printf 'red\tmain\t5\tcheck 2')"
git -C "$REPO" reset -q --hard HEAD
ARGS=(--sign --release main:5)
count grab:main
assert_eq "signing with a release: exit 0" 0 "$RC"
WRITTEN=$(cat "$REPO/scripts/count-stories.signed")
assert_not_contains "released: no red line" "$WRITTEN" "$(printf 'red\tmain\t5')"
assert_contains "released: its excuse stays" "$WRITTEN" \
    "$(printf 'excused\tmain\t5\ta debt that a shutdown could not deliver')"
assert_contains "released: run, seed, old check and commit" "$WRITTEN" \
    "$(printf 'released\tmain\t5\tcheck 2\t%s' "$(git -C "$REPO" rev-parse HEAD)")"
assert_contains "released: signed with no red, by the full hash" "$WRITTEN" \
    "$(printf 'signed\t%s\t0' "$(git -C "$REPO" rev-parse HEAD)")"
commit_signed released
ARGS=()
count grab:main
assert_eq "counted after the release: exit 0" 0 "$RC"
total_is "a released cure" 0 0
assert_contains "every count lists the release" "$OUT" "  main seed 5: was red by check 2, released at "
ARGS=(--sign)
count grab:main
assert_contains "a release stays through a later signing" \
    "$(cat "$REPO/scripts/count-stories.signed")" "$(printf 'released\tmain\t5\tcheck 2')"
git -C "$REPO" reset -q --hard HEAD
count red:main
assert_not_contains "a release goes where the story is red again" \
    "$(cat "$REPO/scripts/count-stories.signed")" "$(printf 'released\t')"
git -C "$REPO" reset -q --hard HEAD~2
signed_as "$BOTH"
# not_released DESCRIPTION NEEDLE RELEASE SCENARIO-WORDS...
not_released() {
    local what="$1" needle="$2"
    ARGS=(--sign --release "$3")
    shift 3
    count "$@"
    assert_eq "$what: exit 2" 2 "$RC"
    assert_contains "$what: says why" "$OUT" "$needle"
    assert_eq "$what: nothing written" "" "$(git -C "$REPO" status --porcelain scripts)"
}
not_released "releasing a red story" "main:5: it is red now" main:5 red:main
not_released "releasing a story not signed red" "main:1: it was not red in the signed count" main:1 grab:main
not_released "releasing a story with no approved excuse" \
    "main:5: it has no excuse that the signed count holds for it" main:5 take:main
# A release takes the old red only: a name nobody approved, over its ceiling, holds the story still.
ARGS=(--sign --release main:5)
count grab:main take:main
assert_eq "released, but an unapproved name over its ceiling: exit 1" 1 "$RC"
assert_contains "released but held: written red" \
    "$(cat "$REPO/scripts/count-stories.signed")" "$(printf 'red\tmain\t5\tcheck 2')"
assert_not_contains "released but held: no release line" \
    "$(cat "$REPO/scripts/count-stories.signed")" "$(printf 'released\t')"
git -C "$REPO" reset -q --hard HEAD
ARGS=(--release main:5)
count grab:main
assert_eq "a plain count takes no release: exit 2" 2 "$RC"
assert_contains "a plain count takes no release: usage" "$OUT" "usage:"
ARGS=(--sign --release main:5 --release main:5)
count grab:main
assert_contains "one story, one release" "$OUT" "main:5: it is released twice"
ARGS=(--sign --release five)
count grab:main
assert_eq "a release that names no story: exit 2" 2 "$RC"
git -C "$REPO" reset -q --hard HEAD~1
# The signed commit is a hash: HEAD and a branch name move with what they should measure.
branch=$(git -C "$REPO" symbolic-ref --short HEAD)
for name in HEAD "$branch"; do
    { printf 'signed\t%s\t0\n' "$name"; ceilings; } > "$REPO/scripts/count-stories.signed"
    commit_signed "signed-as-$name"
    ARGS=()
    refused "a signed commit named $name" "names no commit by its hash: $name" none
    git -C "$REPO" reset -q --hard HEAD~1
done
# The evening, the poms and the build's settings decide a verdict too.
for judge in sonos-service/src/test/java/org/gregochr/home/sonos/evening/Evening.java pom.xml \
        sonos-service/pom.xml .mvn/maven.config; do
    mkdir -p "$REPO/$(dirname "$judge")"
    echo 'changed' >> "$REPO/$judge"
    git -C "$REPO" add -f "$judge"
    git -C "$REPO" commit -q -m judge
    ARGS=()
    count none
    assert_contains "$judge decides a verdict" "$OUT" "the judge has changed since the signed commit: $judge"
    git -C "$REPO" reset -q --hard HEAD~1
done
ARGS=(--sign --run main)
count none
assert_eq "signing one run: exit 2" 2 "$RC"
ARGS=(--sign)
: > "$REPO/untracked.java"
refused "signing a dirty tree" "a dirty tree is not signed" none
rm -f "$REPO/untracked.java"
ARGS=()

: > "$REPO/untracked.java"
count none
assert_contains "an untracked file: the first line says dirty" "$(printf '%s\n' "$OUT" | head -n 1)" "tree DIRTY (1 paths)"
rm -f "$REPO/untracked.java"

ARGS=(--run stale)
count none
assert_eq "one run, green: exit 0" 0 "$RC"
assert_contains "one run: says PART GREEN" "$(printf '%s\n' "$OUT" | tail -n 1)" "PART GREEN"
assert_contains "one run: its share of excused stories" "$OUT" "stale: stories with any excuse: 2 of 400"
count unproven:stale
assert_eq "one run without its proofs: exit 0" 0 "$RC"
assert_contains "one run: names the missing proofs" "$OUT" \
    "proves nothing yet (0 of 2 faults shown red; missing stale-call-undone, landing-not-ours)"
assert_contains "one run: says PART" "$(printf '%s\n' "$OUT" | head -n 1)" "PART, no total: run stale"
assert_not_contains "one run: no total" "$OUT" "total  "
assert_contains "one run: asks only for that test" "$(cat "$REPO/args")" \
    "RandomStoryTest#noStoryOfAStaleCallBreaksTheFourChecks"

ARGS=(--run main --seed 577)
count none
assert_eq "one seed: exit 0" 0 "$RC"
assert_contains "one seed: says which" "$(printf '%s\n' "$OUT" | head -n 1)" "run main seed 577"
assert_contains "one seed: handed on" "$(cat "$REPO/args")" "-Dstories.only=577"

ARGS=(--seed 577)
count none
assert_eq "a seed without a run: exit 2" 2 "$RC"

ARGS=(--run nothing)
count none
assert_eq "no such run: exit 2" 2 "$RC"

ARGS=(-Dstories.seeds=3)
count none
assert_eq "a Maven argument from outside: exit 2" 2 "$RC"

finish_tests
