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
printf 'target/\n/scenario\n/args\n' > "$REPO/.gitignore"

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
says() { grep -qx -- "$1" scenario; }
says build-fails && exit 1
dir=sonos-service/target/story-counts
xml=sonos-service/target/surefire-reports
mkdir -p "$dir" "$xml"
report="$xml/TEST-org.gregochr.home.sonos.command.RandomStoryTest.xml"
echo '<testsuite name="x">' > "$report"
failed=0
for spec in main:4000:noStoryBreaksTheThreeChecks:0 stale:400:noStoryOfAStaleCallBreaksTheFourChecks:1 \
    release:4000:noStoryFullOfReleasesBreaksTheFourChecks:1 \
    self:400:noStoryOfAStationThatStopsByItselfBreaksTheFourChecks:1 inside:400:noStoryOfLateStampsBreaksTheFourChecks:6; do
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
        if says "red:$run" || says "red-but-passes:$run"; then
            printf 'red\t5\tcheck 2\tseed 5 at 9 room 1 (-): check 2: after a silence\n'
        fi
        if says "too-late:$run"; then printf 'red\t6\ttoo-late\tseed 6: 2 events told too late to be placed\n'; fi
        printf 'excused\t1\ta debt that a shutdown could not deliver\nexcused\t2\ta limit we chose: a station\n'
        printf 'ceiling\ta debt that a shutdown could not deliver\t4\n'
        if says "over:$run"; then printf 'fault\tover its ceiling: x 9 > 4\n'; fi
        if says "floor:$run"; then printf 'floor\tJudged\t20\nkind\tJudged\t3\n'; fi
        if ! says "unproven:$run"; then
            awk -v n="$proofs" 'BEGIN { for (i = 0; i < n; i++) printf "proof\tfault-%d\tseed %d\n", i, i }'
        fi
        if says "garbled:$run"; then printf 'story 12 half a li'; printf '\n'; fi
        says "cut:$run" || printf 'end\t%s\n' "$run"
    } > "$dir/$run.tsv"
    for f in red over too-late crash; do
        if says "$f:$run"; then red=1; fi
    done
    says "floor:$run" && red=0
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
echo '</testsuite>' >> "$report"
exit "$failed"
FAKE
chmod +x "$REPO/mvnw"
: > "$REPO/scenario"
git -C "$REPO" add -A
git -C "$REPO" commit -q -m base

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
assert_contains "over a ceiling: by name" "$OUT" "over its ceiling: x"

count floor:inside
assert_eq "a kind under its floor: exit 1" 1 "$RC"
assert_contains "under its floor: by name" "$OUT" "inside: Judged crossed 3 times, under 20"

count unproven:stale
assert_eq "a targeted run without its proof: exit 1" 1 "$RC"
assert_contains "without its proof: by name" "$OUT" "stale: proves nothing yet"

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

# Against a signed count, by seed: seed 5 was red of another check, seed 9 is green now, seed 6 is new.
{
    printf '# a comment\nsigned\tabc123\t2\n'
    printf 'red\tmain\t5\tcheck 1\nred\tmain\t9\tcheck 3\n'
    printf 'excused\tmain\t1\ta debt that a shutdown could not deliver\n'
} > "$REPO/scripts/count-stories.signed"
git -C "$REPO" add -A
git -C "$REPO" commit -q -m signed
ARGS=()
count red:main too-late:main
assert_contains "signed: says which count" "$OUT" "against the signed count of abc123 (2 red):"
assert_contains "signed: turned green" "$OUT" "  green: main:9"
assert_contains "signed: newly red" "$OUT" "  newly red: main:6 (too-late)"
assert_contains "signed: another check" "$OUT" "  another check: main:5 (check 1 -> check 2)"
assert_contains "signed: newly excused counted" "$OUT" "  newly excused: 9"
assert_not_contains "signed: the signed excuse is not new" "$OUT" \
    "    main seed 1: a debt that a shutdown could not deliver"
assert_contains "signed: an excuse beside its signed count" "$OUT" \
    "a debt that a shutdown could not deliver (4) signed: 1 0 0 0 0"
ARGS=(--run stale)
count none
assert_not_contains "signed, one run: nothing said of the others" "$OUT" "main:9"
printf 'nonsense\n' >> "$REPO/scripts/count-stories.signed"
git -C "$REPO" add -A
git -C "$REPO" commit -q -m bad
ARGS=()
refused "a signed count that cannot be read" "the signed count has a line that cannot be read" none
git -C "$REPO" reset -q --hard HEAD~2

: > "$REPO/untracked.java"
count none
assert_contains "an untracked file: the first line says dirty" "$(printf '%s\n' "$OUT" | head -n 1)" "tree DIRTY (1 paths)"
rm -f "$REPO/untracked.java"

ARGS=(--run stale)
count none
assert_eq "one run, green: exit 0" 0 "$RC"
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
