#!/bin/bash
# Puts each fault of section 11/13 in (faults.py), runs its run, compares with the honest run, and reverts.
# Run from the repo root on a clean tree, after a full count at the same commit (it compares with that count's results).
# The patch is tied to the code of ab8b019c: faults.py stops if a line it edits has changed.
set -u
[ -z "$(git status --porcelain)" ] || { echo "DIRTY"; exit 1; }
work=$(mktemp -d)
cp sonos-service/target/story-counts/*.tsv "$work"/ || { echo "count first: bash scripts/count-stories.sh"; exit 1; }
python3 -I docs/pr-220/faults.py || { git checkout -q -- sonos-service/src; exit 1; }
for spec in stale-call-undone:stale:noStoryOfAStaleCallBreaksTheFourChecks:2 \
  landing-not-ours:stale:noStoryOfAStaleCallBreaksTheFourChecks:4 \
  release-forgotten:release:noStoryFullOfReleasesBreaksTheFourChecks:4 \
  release-undone:release:noStoryFullOfReleasesBreaksTheFourChecks:2 \
  left-over-ignored:release:noStoryFullOfReleasesBreaksTheFourChecks:4 \
  self-stop-undone:self:noStoryOfAStationThatStopsByItselfBreaksTheFourChecks:2 \
  arrival-order:inside:noStoryOfLateStampsBreaksTheFourChecks:2 \
  stale-leave:inside:noStoryOfLateStampsBreaksTheFourChecks:4 \
  offline-dated-late:inside:noStoryOfLateStampsBreaksTheFourChecks:4 \
  late-judged:inside:noStoryOfLateStampsBreaksTheFourChecks:2 \
  not-asked-again:inside:noStoryOfLateStampsBreaksTheFourChecks:4 \
  heir-leads-late:inside:noStoryOfLateStampsBreaksTheFourChecks:4; do
  IFS=: read -r name run method check <<< "$spec"
  rm -f "sonos-service/target/story-counts/$run.tsv"
  ./mvnw -B -q -pl sonos-service -am test-compile surefire:test -Djacoco.skip -Dcheckstyle.skip -Dspotbugs.skip \
    -Dsurefire.failIfNoSpecifiedTests=false "-Dtest=RandomStoryTest#$method" "-Dflt=$name" > "$work/$name.log" 2>&1
  python3 -I - "$work/$run.tsv" "sonos-service/target/story-counts/$run.tsv" "$name" "$check" <<'PY'
import sys
def red(path):
    try:
        return {line.split('\t')[1]: line.split('\t')[2] for line in open(path) if line.startswith('red\t')}
    except OSError:
        return None
old, new = red(sys.argv[1]), red(sys.argv[2])
if new is None:
    print(sys.argv[3], 'NO RESULT')
    sys.exit()
added = {seed: check for seed, check in new.items() if seed not in old}
right = sorted((s for s, c in added.items() if c == 'check ' + sys.argv[4]), key=int)
print('%s: newly red %d, by check %s: %d %s' % (sys.argv[3], len(added), sys.argv[4], len(right), right[:5]))
PY
done
git checkout -q -- sonos-service/src
rm -rf "$work"
